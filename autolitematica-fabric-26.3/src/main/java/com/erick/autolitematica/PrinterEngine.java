package com.erick.autolitematica;

import fi.dy.masa.litematica.world.SchematicWorldHandler;
import fi.dy.masa.litematica.world.WorldSchematic;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.util.Util;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.SlabType;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Motor de auto-colocación y limpieza de bloques incorrectos (rojos)
 * con pausas de sincronización para servidores SMP.
 */
public final class PrinterEngine {

    private static final double MAX_REACH = 4.5;
    private static final long PLACE_DELAY_MS = 180L;       // Velocidad controlada (~5 bloques/seg)
    private static final long SWAP_DELAY_MS = 220L;        // Pausa tras cambiar de bloque en la mano
    private static final long POSITION_COOLDOWN_MS = 450L; // Evita doble clic en la misma posición
    private static final long SOUND_COOLDOWN_MS = 3000L;

    private final Map<BlockPos, Long> recentPlacements = new HashMap<>();
    private Item lastAlertedItem = null;
    private long lastSoundMs = 0L;
    private long nextActionAllowedMs = 0L;
    private BlockPos currentBreakTarget = null;

    public void stopBreaking(Minecraft mc) {
        if (currentBreakTarget != null && mc.gameMode != null) {
            mc.gameMode.stopDestroyBlock();
        }
        currentBreakTarget = null;
    }

    public void tick(Minecraft mc, BuildOrder order, boolean breakWrongEnabled) {
        LocalPlayer player = mc.player;
        ClientLevel world = mc.level;
        if (player == null || world == null || mc.gameMode == null) {
            return;
        }

        WorldSchematic schematicWorld = SchematicWorldHandler.getSchematicWorld();
        if (schematicWorld == null) {
            return;
        }

        long now = Util.getMillis();
        cleanupCooldowns(now);

        Vec3 eyePos = player.getEyePosition();
        BlockPos playerBlockPos = player.blockPosition();
        int radius = (int) Math.ceil(MAX_REACH);

        // 1. Si está activo "Quitar Rojos", prioriza romper los bloques incorrectos dentro del alcance
        if (breakWrongEnabled) {
            BlockPos wrongPos = findNearestWrongBlock(world, schematicWorld, eyePos, playerBlockPos, radius);
            if (wrongPos != null) {
                BlockState wrongState = world.getBlockState(wrongPos);
                if (selectBestTool(player, wrongState)) {
                    nextActionAllowedMs = now + SWAP_DELAY_MS;
                    return;
                }
                if (now < nextActionAllowedMs) {
                    return;
                }
                currentBreakTarget = wrongPos;
                mc.gameMode.continueDestroyBlock(wrongPos, Direction.UP);
                return;
            } else if (currentBreakTarget != null) {
                stopBreaking(mc);
            }
        }

        // Esperar pausa de velocidad o de sincronización tras cambio de ítem
        if (now < nextActionAllowedMs) {
            return;
        }

        List<Candidate> candidates = new ArrayList<>();
        Item missingCandidate = null;

        for (int dx = -radius; dx <= radius; dx++) {
            for (int dy = -radius; dy <= radius; dy++) {
                for (int dz = -radius; dz <= radius; dz++) {
                    BlockPos pos = playerBlockPos.offset(dx, dy, dz);

                    if (eyePos.distanceToSqr(Vec3.atCenterOf(pos)) > MAX_REACH * MAX_REACH) {
                        continue;
                    }

                    if (recentPlacements.containsKey(pos)) {
                        continue;
                    }

                    BlockState desiredState = schematicWorld.getBlockState(pos);
                    if (desiredState.isAir()) {
                        continue;
                    }

                    BlockState currentState = world.getBlockState(pos);
                    if (!currentState.canBeReplaced()) {
                        continue;
                    }

                    if (!desiredState.getCollisionShape(world, pos).isEmpty()
                        && player.getBoundingBox().intersects(
                            pos.getX(), pos.getY(), pos.getZ(),
                            pos.getX() + 1.0, pos.getY() + 1.0, pos.getZ() + 1.0
                        )) {
                        continue;
                    }

                    SupportFace support = findSupportFace(world, pos, desiredState);
                    if (support == null) {
                        continue;
                    }

                    Item requiredItem = desiredState.getBlock().asItem();
                    if (requiredItem == Items.AIR) {
                        continue;
                    }

                    if (!InventoryHelper.hasItem(player, requiredItem)) {
                        if (missingCandidate == null) {
                            missingCandidate = requiredItem;
                        }
                        continue;
                    }

                    double distSq = eyePos.distanceToSqr(Vec3.atCenterOf(pos));
                    candidates.add(new Candidate(pos, requiredItem, support, distSq));
                }
            }
        }

        if (candidates.isEmpty()) {
            if (missingCandidate != null) {
                notifyMissing(player, missingCandidate, now);
            }
            return;
        }

        Comparator<Candidate> comparator = switch (order) {
            case BOTTOM_UP -> Comparator.comparingInt((Candidate c) -> c.pos.getY())
                .thenComparingDouble(c -> c.distSq);
            case TOP_DOWN -> Comparator.comparingInt((Candidate c) -> -c.pos.getY())
                .thenComparingDouble(c -> c.distSq);
            case NEAREST -> Comparator.comparingDouble(c -> c.distSq);
        };
        candidates.sort(comparator);

        Candidate candidate = candidates.getFirst();

        // Si el bloque requerido NO está en la mano aún, lo seleccionamos y esperamos SWAP_DELAY_MS
        if (!player.getMainHandItem().is(candidate.item)) {
            if (InventoryHelper.selectOrFetchItem(mc, candidate.item)) {
                nextActionAllowedMs = now + SWAP_DELAY_MS;
            } else {
                notifyMissing(player, candidate.item, now);
            }
            return;
        }

        BlockHitResult hitResult = new BlockHitResult(
            candidate.support.hitVec,
            candidate.support.clickSide,
            candidate.support.neighborPos,
            false
        );

        InteractionResult result = mc.gameMode.useItemOn(player, InteractionHand.MAIN_HAND, hitResult);
        if (result.consumesAction()) {
            recentPlacements.put(candidate.pos.immutable(), now + POSITION_COOLDOWN_MS);
            nextActionAllowedMs = now + PLACE_DELAY_MS;
            PrinterHud.clearMissingMaterial();
            lastAlertedItem = null;
        }
    }

    private BlockPos findNearestWrongBlock(
        ClientLevel world,
        WorldSchematic schematicWorld,
        Vec3 eyePos,
        BlockPos playerBlockPos,
        int radius
    ) {
        BlockPos bestPos = null;
        double bestDistSq = Double.MAX_VALUE;

        for (int dx = -radius; dx <= radius; dx++) {
            for (int dy = -radius; dy <= radius; dy++) {
                for (int dz = -radius; dz <= radius; dz++) {
                    BlockPos pos = playerBlockPos.offset(dx, dy, dz);
                    double distSq = eyePos.distanceToSqr(Vec3.atCenterOf(pos));
                    if (distSq > MAX_REACH * MAX_REACH) {
                        continue;
                    }

                    BlockState desiredState = schematicWorld.getBlockState(pos);
                    if (desiredState.isAir()) {
                        continue;
                    }

                    BlockState currentState = world.getBlockState(pos);
                    if (currentState.isAir() || currentState.canBeReplaced()) {
                        continue;
                    }

                    // Bloque marcado en rojo: el bloque en el mundo no es el mismo tipo que el esquema
                    if (currentState.getBlock() != desiredState.getBlock()
                        && currentState.getDestroySpeed(world, pos) >= 0.0F) {
                        if (distSq < bestDistSq) {
                            bestDistSq = distSq;
                            bestPos = pos;
                        }
                    }
                }
            }
        }
        return bestPos;
    }

    /**
     * Selecciona la mejor herramienta de la hotbar para romper el bloque incorrecto.
     * @return true si cambió de slot (requiere pausa de sincronización).
     */
    private boolean selectBestTool(LocalPlayer player, BlockState state) {
        Inventory inv = player.getInventory();
        int currentSlot = inv.getSelectedSlot();
        int bestSlot = currentSlot;
        float bestSpeed = player.getMainHandItem().getDestroySpeed(state);

        for (int slot = 0; slot < 9; slot++) {
            ItemStack stack = inv.getItem(slot);
            if (stack.isEmpty()) {
                continue;
            }
            float speed = stack.getDestroySpeed(state);
            if (speed > bestSpeed) {
                bestSpeed = speed;
                bestSlot = slot;
            }
        }

        if (bestSlot != currentSlot) {
            inv.setSelectedSlot(bestSlot);
            return true;
        }
        return false;
    }

    private void notifyMissing(LocalPlayer player, Item missingItem, long now) {
        String name = missingItem.getName(new ItemStack(missingItem)).getString();
        PrinterHud.showMissingMaterial(name);

        if (missingItem != lastAlertedItem || (now - lastSoundMs) >= SOUND_COOLDOWN_MS) {
            player.playSound(SoundEvents.NOTE_BLOCK_BASS.value(), 0.55F, 0.75F);
            lastAlertedItem = missingItem;
            lastSoundMs = now;
        }
    }

    private SupportFace findSupportFace(ClientLevel world, BlockPos targetPos, BlockState desiredState) {
        if (desiredState.hasProperty(BlockStateProperties.HANGING)
            && desiredState.getValue(BlockStateProperties.HANGING)) {
            BlockPos above = targetPos.above();
            BlockState aboveState = world.getBlockState(above);
            if (!aboveState.isAir() && !aboveState.canBeReplaced()) {
                Vec3 hitVec = Vec3.atCenterOf(above).add(0.0, -0.5, 0.0);
                return new SupportFace(above, Direction.DOWN, hitVec);
            }
            return null;
        }

        SlabType slabType = desiredState.hasProperty(BlockStateProperties.SLAB_TYPE)
            ? desiredState.getValue(BlockStateProperties.SLAB_TYPE)
            : null;

        Direction[] priority = {
            Direction.DOWN,
            Direction.NORTH, Direction.SOUTH, Direction.EAST, Direction.WEST,
            Direction.UP
        };

        for (Direction offsetDir : priority) {
            BlockPos neighbor = targetPos.relative(offsetDir);
            BlockState neighborState = world.getBlockState(neighbor);
            if (!neighborState.isAir() && !neighborState.canBeReplaced()) {
                Direction clickSide = offsetDir.getOpposite();

                if (slabType == SlabType.TOP && clickSide == Direction.UP) {
                    continue;
                }
                if (slabType == SlabType.BOTTOM && clickSide == Direction.DOWN) {
                    continue;
                }

                double yOffset = clickSide.getStepY() * 0.5;
                if (clickSide.getAxis().isHorizontal()) {
                    if (slabType == SlabType.TOP) {
                        yOffset = 0.25;
                    } else if (slabType == SlabType.BOTTOM) {
                        yOffset = -0.25;
                    }
                }

                Vec3 hitVec = Vec3.atCenterOf(neighbor).add(
                    clickSide.getStepX() * 0.5,
                    yOffset,
                    clickSide.getStepZ() * 0.5
                );
                return new SupportFace(neighbor, clickSide, hitVec);
            }
        }
        return null;
    }

    private void cleanupCooldowns(long now) {
        recentPlacements.entrySet().removeIf(entry -> entry.getValue() <= now);
    }

    private record SupportFace(BlockPos neighborPos, Direction clickSide, Vec3 hitVec) {}

    private record Candidate(BlockPos pos, Item item, SupportFace support, double distSq) {}
}
