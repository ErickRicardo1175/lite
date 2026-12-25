package com.erick.autolitematica;

import fi.dy.masa.litematica.data.DataManager;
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
import net.minecraft.world.item.Item;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;

/**
 * Motor de auto-colocación optimizado para servidores SMP sin anticheat estricto.
 * Lee el esquema cargado en Litematica 0.29.1, prioriza el orden elegido y coloca
 * bloques válidos contra caras de apoyo reales dentro del alcance del jugador.
 */
public final class PrinterEngine {

    private static final double MAX_REACH = 4.5;
    private static final int MAX_PLACEMENTS_PER_TICK = 2;
    private static final long POSITION_COOLDOWN_MS = 250L;
    private static final long SOUND_COOLDOWN_MS = 3000L;

    private final Map<BlockPos, Long> recentPlacements = new HashMap<>();
    private Item lastAlertedItem = null;
    private long lastSoundMs = 0L;

    public void tick(Minecraft mc, BuildOrder order) {
        LocalPlayer player = mc.player;
        ClientLevel world = mc.level;
        if (player == null || world == null || mc.gameMode == null || mc.screen != null) {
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

        List<Candidate> candidates = new ArrayList<>();
        Item missingCandidate = null;

        for (int dx = -radius; dx <= radius; dx++) {
            for (int dy = -radius; dy <= radius; dy++) {
                for (int dz = -radius; dz <= radius; dz++) {
                    BlockPos pos = playerBlockPos.offset(dx, dy, dz);

                    // Respetar el alcance real del jugador
                    if (eyePos.distanceToSqr(Vec3.atCenterOf(pos)) > MAX_REACH * MAX_REACH) {
                        continue;
                    }

                    // Respetar el filtro de capas activo de Litematica
                    if (!DataManager.getRenderLayerRange().isPositionWithinRange(pos)) {
                        continue;
                    }

                    // Evitar repetir la misma posición mientras el servidor confirma el paquete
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

                    // Evitar colocarse un bloque sólido encima del propio cuerpo del jugador
                    if (!desiredState.getCollisionShape(world, pos).isEmpty()
                        && player.getBoundingBox().intersects(
                            pos.getX(), pos.getY(), pos.getZ(),
                            pos.getX() + 1.0, pos.getY() + 1.0, pos.getZ() + 1.0
                        )) {
                        continue;
                    }

                    // Buscar un bloque vecino real sobre el que apoyarse (100% compatible con vanilla)
                    SupportFace support = findSupportFace(world, pos);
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

        // Ordenar candidatos según el modo seleccionado
        Comparator<Candidate> comparator = switch (order) {
            case BOTTOM_UP -> Comparator.comparingInt((Candidate c) -> c.pos.getY())
                .thenComparingDouble(c -> c.distSq);
            case TOP_DOWN -> Comparator.comparingInt((Candidate c) -> -c.pos.getY())
                .thenComparingDouble(c -> c.distSq);
            case NEAREST -> Comparator.comparingDouble(c -> c.distSq);
        };
        candidates.sort(comparator);

        int placed = 0;
        for (Candidate candidate : candidates) {
            if (placed >= MAX_PLACEMENTS_PER_TICK) {
                break;
            }

            if (!InventoryHelper.selectOrFetchItem(mc, candidate.item)) {
                notifyMissing(player, candidate.item, now);
                continue;
            }

            BlockHitResult hitResult = new BlockHitResult(
                candidate.support.hitVec,
                candidate.support.clickSide,
                candidate.support.neighborPos,
                false
            );

            InteractionResult result = mc.gameMode.useItemOn(player, InteractionHand.MAIN_HAND, hitResult);
            if (result.consumesAction()) {
                player.swing(InteractionHand.MAIN_HAND);
                recentPlacements.put(candidate.pos.immutable(), now + POSITION_COOLDOWN_MS);
                PrinterHud.clearMissingMaterial();
                lastAlertedItem = null;
                placed++;
            }
        }
    }

    private void notifyMissing(LocalPlayer player, Item missingItem, long now) {
        String name = missingItem.getName().getString();
        PrinterHud.showMissingMaterial(name);

        if (missingItem != lastAlertedItem || (now - lastSoundMs) >= SOUND_COOLDOWN_MS) {
            player.playSound(SoundEvents.NOTE_BLOCK_BASS.value(), 0.55F, 0.75F);
            lastAlertedItem = missingItem;
            lastSoundMs = now;
        }
    }

    private SupportFace findSupportFace(ClientLevel world, BlockPos targetPos) {
        // Priorizar apoyar desde abajo (Direction.DOWN) para construir suelo/pilares de forma natural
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
                Vec3 hitVec = Vec3.atCenterOf(neighbor).add(
                    clickSide.getStepX() * 0.5,
                    clickSide.getStepY() * 0.5,
                    clickSide.getStepZ() * 0.5
                );
                return new SupportFace(neighbor, clickSide, hitVec);
            }
        }
        return null;
    }

    private void cleanupCooldowns(long now) {
        Iterator<Map.Entry<BlockPos, Long>> it = recentPlacements.entrySet().iterator();
        while (it.hasNext()) {
            if (it.next().getValue() <= now) {
                it.remove();
            }
        }
    }

    private record SupportFace(BlockPos neighborPos, Direction clickSide, Vec3 hitVec) {}

    private record Candidate(BlockPos pos, Item item, SupportFace support, double distSq) {}
}
