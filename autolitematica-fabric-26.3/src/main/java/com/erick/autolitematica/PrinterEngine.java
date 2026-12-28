package com.erick.autolitematica;

import fi.dy.masa.litematica.world.SchematicWorldHandler;
import fi.dy.masa.litematica.world.WorldSchematic;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.util.Mth;
import net.minecraft.util.Util;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.Half;
import net.minecraft.world.level.block.state.properties.SlabType;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Motor de auto-colocación con modo capa por capa, limpieza de rojos y estados incorrectos.
 */
public final class PrinterEngine {

    private static final double MAX_REACH = 4.5;
    private static final int LAYER_SCAN_RADIUS_XZ = 16;
    private static final long PLACE_DELAY_MS = 180L;
    private static final long SWAP_DELAY_MS = 220L;
    private static final long ROTATE_DELAY_MS = 120L;
    private static final long POSITION_COOLDOWN_MS = 450L;
    private static final long SOUND_COOLDOWN_MS = 3000L;
    private static final long LAYER_CHECK_INTERVAL_MS = 1000L;

    private final Map<BlockPos, Long> recentPlacements = new HashMap<>();
    private Item lastAlertedItem = null;
    private long lastSoundMs = 0L;
    private long nextActionAllowedMs = 0L;
    private long nextLayerCheckMs = 0L;
    private BlockPos currentBreakTarget = null;

    public void stopBreaking(Minecraft mc) {
        if (currentBreakTarget != null && mc.gameMode != null) {
            mc.gameMode.stopDestroyBlock();
        }
        currentBreakTarget = null;
    }

    /**
     * Detecta la capa Y más baja con bloques pendientes cerca del jugador al activar el modo capa por capa.
     */
    public int detectStartingLayer(Minecraft mc) {
        LocalPlayer player = mc.player;
        ClientLevel world = mc.level;
        if (player == null || world == null) {
            return 0;
        }

        WorldSchematic schematicWorld = SchematicWorldHandler.getSchematicWorld();
        if (schematicWorld == null) {
            return player.blockPosition().getY();
        }

        BlockPos origin = player.blockPosition();
        Integer lowestY = null;

        for (int dx = -LAYER_SCAN_RADIUS_XZ; dx <= LAYER_SCAN_RADIUS_XZ; dx++) {
            for (int dy = -8; dy <= 8; dy++) {
                for (int dz = -LAYER_SCAN_RADIUS_XZ; dz <= LAYER_SCAN_RADIUS_XZ; dz++) {
                    BlockPos pos = origin.offset(dx, dy, dz);
                    BlockState desired = schematicWorld.getBlockState(pos);
                    if (desired.isAir()) {
                        continue;
                    }
                    BlockState current = world.getBlockState(pos);
                    boolean pending = current.canBeReplaced()
                        || isWrongBlock(current, desired)
                        || isWrongState(current, desired);

                    if (pending && (lowestY == null || pos.getY() < lowestY)) {
                        lowestY = pos.getY();
                    }
                }
            }
        }

        return lowestY != null ? lowestY : origin.getY();
    }

    public void tick(
        Minecraft mc,
        BuildOrder order,
        boolean breakWrongBlockEnabled,
        boolean breakWrongStateEnabled,
        boolean layerModeEnabled,
        int targetLayerY
    ) {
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

        // 1. Limpieza de bloques rojos y/o estados incorrectos según las opciones activas
        if (breakWrongBlockEnabled || breakWrongStateEnabled) {
            BlockPos wrongPos = findNearestWrongBlock(
                world, schematicWorld, eyePos, playerBlockPos, radius,
                breakWrongBlockEnabled, breakWrongStateEnabled,
                layerModeEnabled, targetLayerY
            );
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

        if (now < nextActionAllowedMs) {
            return;
        }

        List<Candidate> candidates = new ArrayList<>();
        Item missingCandidate = null;

        for (int dx = -radius; dx <= radius; dx++) {
            for (int dy = -radius; dy <= radius; dy++) {
                for (int dz = -radius; dz <= radius; dz++) {
                    BlockPos pos = playerBlockPos.offset(dx, dy, dz);

                    if (layerModeEnabled && pos.getY() != targetLayerY) {
                        continue;
                    }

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
                    candidates.add(new Candidate(pos, desiredState, requiredItem, support, distSq));
                }
            }
        }

        if (candidates.isEmpty()) {
            if (missingCandidate != null) {
                notifyMissing(player, missingCandidate, now);
            } else if (layerModeEnabled && now >= nextLayerCheckMs) {
                nextLayerCheckMs = now + LAYER_CHECK_INTERVAL_MS;
                boolean currentDone = !hasPendingInLayer(
                    world, schematicWorld, playerBlockPos, targetLayerY,
                    breakWrongBlockEnabled, breakWrongStateEnabled
                );
                boolean nextHasWork = hasPendingInLayer(
                    world, schematicWorld, playerBlockPos, targetLayerY + 1,
                    breakWrongBlockEnabled, breakWrongStateEnabled
                );
                if (currentDone && nextHasWork) {
                    AutoLitematicaClient.advanceLayer(mc);
                }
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

        if (!player.getMainHandItem().is(candidate.item)) {
            if (InventoryHelper.selectOrFetchItem(mc, candidate.item)) {
                nextActionAllowedMs = now + SWAP_DELAY_MS;
            } else {
                notifyMissing(player, candidate.item, now);
            }
            return;
        }

        if (candidate.desiredState.hasProperty(BlockStateProperties.HORIZONTAL_FACING)) {
            Direction requiredFacing = candidate.desiredState.getValue(BlockStateProperties.HORIZONTAL_FACING);
            float targetYaw = directionToYaw(requiredFacing);
            if (Math.abs(Mth.wrapDegrees(player.getYRot() - targetYaw)) > 20.0F) {
                player.setYRot(targetYaw);
                nextActionAllowedMs = now + ROTATE_DELAY_MS;
                return;
            }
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

    private boolean hasPendingInLayer(
        ClientLevel world,
        WorldSchematic schematicWorld,
        BlockPos origin,
        int layerY,
        boolean breakWrongBlockEnabled,
        boolean breakWrongStateEnabled
    ) {
        for (int dx = -LAYER_SCAN_RADIUS_XZ; dx <= LAYER_SCAN_RADIUS_XZ; dx++) {
            for (int dz = -LAYER_SCAN_RADIUS_XZ; dz <= LAYER_SCAN_RADIUS_XZ; dz++) {
                BlockPos pos = new BlockPos(origin.getX() + dx, layerY, origin.getZ() + dz);
                BlockState desired = schematicWorld.getBlockState(pos);
                if (desired.isAir()) {
                    continue;
                }
                BlockState current = world.getBlockState(pos);
                if (current.canBeReplaced()) {
                    return true;
                }
                if (breakWrongBlockEnabled && isWrongBlock(current, desired)) {
                    return true;
                }
                if (breakWrongStateEnabled && isWrongState(current, desired)) {
                    return true;
                }
            }
        }
        return false;
    }

    private float directionToYaw(Direction dir) {
        return switch (dir) {
            case SOUTH -> 0.0F;
            case WEST -> 90.0F;
            case NORTH -> 180.0F;
            case EAST -> -90.0F;
            default -> 0.0F;
        };
    }

    public static boolean isWrongBlock(BlockState current, BlockState desired) {
        return current.getBlock() != desired.getBlock();
    }

    public static boolean isWrongState(BlockState current, BlockState desired) {
        if (current.getBlock() != desired.getBlock()) {
            return false;
        }
        if (desired.hasProperty(BlockStateProperties.HORIZONTAL_FACING)
            && current.hasProperty(BlockStateProperties.HORIZONTAL_FACING)
            && current.getValue(BlockStateProperties.HORIZONTAL_FACING)
                != desired.getValue(BlockStateProperties.HORIZONTAL_FACING)) {
            return true;
        }
        if (desired.hasProperty(BlockStateProperties.FACING)
            && current.hasProperty(BlockStateProperties.FACING)
            && current.getValue(BlockStateProperties.FACING)
                != desired.getValue(BlockStateProperties.FACING)) {
            return true;
        }
        if (desired.hasProperty(BlockStateProperties.HALF)
            && current.hasProperty(BlockStateProperties.HALF)
            && current.getValue(BlockStateProperties.HALF)
                != desired.getValue(BlockStateProperties.HALF)) {
            return true;
        }
        if (desired.hasProperty(BlockStateProperties.SLAB_TYPE)
            && current.hasProperty(BlockStateProperties.SLAB_TYPE)
            && current.getValue(BlockStateProperties.SLAB_TYPE)
                != desired.getValue(BlockStateProperties.SLAB_TYPE)) {
            return true;
        }
        if (desired.hasProperty(BlockStateProperties.HANGING)
            && current.hasProperty(BlockStateProperties.HANGING)
            && current.getValue(BlockStateProperties.HANGING)
                != desired.getValue(BlockStateProperties.HANGING)) {
            return true;
        }
        if (desired.hasProperty(BlockStateProperties.AXIS)
            && current.hasProperty(BlockStateProperties.AXIS)
            && current.getValue(BlockStateProperties.AXIS)
                != desired.getValue(BlockStateProperties.AXIS)) {
            return true;
        }
        return false;
    }

    private BlockPos findNearestWrongBlock(
        ClientLevel world,
        WorldSchematic schematicWorld,
        Vec3 eyePos,
        BlockPos playerBlockPos,
        int radius,
        boolean breakWrongBlockEnabled,
        boolean breakWrongStateEnabled,
        boolean layerModeEnabled,
        int targetLayerY
    ) {
        BlockPos bestPos = null;
        double bestDistSq = Double.MAX_VALUE;

        for (int dx = -radius; dx <= radius; dx++) {
            for (int dy = -radius; dy <= radius; dy++) {
                for (int dz = -radius; dz <= radius; dz++) {
                    BlockPos pos = playerBlockPos.offset(dx, dy, dz);
                    if (layerModeEnabled && pos.getY() != targetLayerY) {
                        continue;
                    }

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

                    boolean matchWrongBlock = breakWrongBlockEnabled && isWrongBlock(currentState, desiredState);
                    boolean matchWrongState = breakWrongStateEnabled && isWrongState(currentState, desiredState);

                    if ((matchWrongBlock || matchWrongState)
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

        Half half = desiredState.hasProperty(BlockStateProperties.HALF)
            ? desiredState.getValue(BlockStateProperties.HALF)
            : null;

        boolean needsTop = (slabType == SlabType.TOP) || (half == Half.TOP);
        boolean needsBottom = (slabType == SlabType.BOTTOM) || (half == Half.BOTTOM);

        Direction[] priority = needsTop
            ? new Direction[]{
                Direction.UP,
                Direction.NORTH, Direction.SOUTH, Direction.EAST, Direction.WEST,
                Direction.DOWN
            }
            : new Direction[]{
                Direction.DOWN,
                Direction.NORTH, Direction.SOUTH, Direction.EAST, Direction.WEST,
                Direction.UP
            };

        for (Direction offsetDir : priority) {
            BlockPos neighbor = targetPos.relative(offsetDir);
            BlockState neighborState = world.getBlockState(neighbor);
            if (!neighborState.isAir() && !neighborState.canBeReplaced()) {
                Direction clickSide = offsetDir.getOpposite();

                if (needsTop && clickSide == Direction.UP) {
                    continue;
                }
                if (needsBottom && clickSide == Direction.DOWN) {
                    continue;
                }

                double yOffset = clickSide.getStepY() * 0.5;
                if (clickSide.getAxis().isHorizontal()) {
                    if (needsTop) {
                        yOffset = 0.25;
                    } else if (needsBottom) {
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

    private record Candidate(BlockPos pos, BlockState desiredState, Item item, SupportFace support, double distSq) {}
}
