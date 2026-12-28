package com.erick.autolitematica;

import fi.dy.masa.litematica.world.SchematicWorldHandler;
import fi.dy.masa.litematica.world.WorldSchematic;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.util.Mth;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;

/**
 * Mueve automáticamente al jugador hacia el siguiente bloque pendiente del esquema
 * usando los controles estándar del cliente (100% compatible con servidores vanilla).
 */
public final class AutoMover {

    private static final int SEARCH_RADIUS_XZ = 16;
    private static final int SEARCH_RADIUS_Y = 6;
    private static final double STOP_DISTANCE_SQ = 3.8 * 3.8;

    private boolean controllingKeys = false;

    public void stop(Minecraft mc) {
        if (controllingKeys && mc.options != null) {
            mc.options.keyUp.setDown(false);
            mc.options.keyJump.setDown(false);
            mc.options.keyShift.setDown(false);
            controllingKeys = false;
        }
    }

    public void tick(
        Minecraft mc,
        boolean breakWrongBlockEnabled,
        boolean breakWrongStateEnabled,
        boolean layerModeEnabled,
        int targetLayerY
    ) {
        LocalPlayer player = mc.player;
        ClientLevel world = mc.level;
        if (player == null || world == null || mc.options == null) {
            stop(mc);
            return;
        }

        WorldSchematic schematicWorld = SchematicWorldHandler.getSchematicWorld();
        if (schematicWorld == null) {
            stop(mc);
            return;
        }

        BlockPos target = findNextTarget(
            player, world, schematicWorld,
            breakWrongBlockEnabled, breakWrongStateEnabled,
            layerModeEnabled, targetLayerY
        );
        if (target == null) {
            stop(mc);
            return;
        }

        Vec3 playerPos = player.position();
        Vec3 targetCenter = Vec3.atCenterOf(target);
        double dx = targetCenter.x - playerPos.x;
        double dz = targetCenter.z - playerPos.z;
        double distSq = player.getEyePosition().distanceToSqr(targetCenter);

        if (distSq <= STOP_DISTANCE_SQ) {
            stop(mc);
            return;
        }

        float desiredYaw = (float) (Math.toDegrees(Math.atan2(dz, dx)) - 90.0);
        float deltaYaw = Mth.wrapDegrees(desiredYaw - player.getYRot());
        float maxTurn = 12.0F;
        player.setYRot(player.getYRot() + Mth.clamp(deltaYaw, -maxTurn, maxTurn));

        boolean aligned = Math.abs(deltaYaw) < 35.0F;
        mc.options.keyUp.setDown(aligned);

        double rad = Math.toRadians(player.getYRot());
        double lookX = -Math.sin(rad);
        double lookZ = Math.cos(rad);

        BlockPos frontFeet = BlockPos.containing(playerPos.x + lookX * 0.85, playerPos.y, playerPos.z + lookZ * 0.85);
        BlockPos frontHead = frontFeet.above();
        BlockPos frontBelow = frontFeet.below();

        boolean blockedAhead = !world.getBlockState(frontFeet).getCollisionShape(world, frontFeet).isEmpty();
        boolean spaceAbove = world.getBlockState(frontHead).getCollisionShape(world, frontHead).isEmpty();
        boolean shouldJump = aligned && blockedAhead && spaceAbove && player.onGround();
        mc.options.keyJump.setDown(shouldJump);

        boolean dropAhead = world.getBlockState(frontBelow).getCollisionShape(world, frontBelow).isEmpty()
            && world.getBlockState(frontBelow.below()).getCollisionShape(world, frontBelow.below()).isEmpty();
        mc.options.keyShift.setDown(aligned && dropAhead && !shouldJump);

        controllingKeys = true;
    }

    private BlockPos findNextTarget(
        LocalPlayer player,
        ClientLevel world,
        WorldSchematic schematicWorld,
        boolean breakWrongBlockEnabled,
        boolean breakWrongStateEnabled,
        boolean layerModeEnabled,
        int targetLayerY
    ) {
        BlockPos origin = player.blockPosition();
        Vec3 eyePos = player.getEyePosition();

        BlockPos bestPos = null;
        double bestDistSq = Double.MAX_VALUE;

        for (int dx = -SEARCH_RADIUS_XZ; dx <= SEARCH_RADIUS_XZ; dx++) {
            for (int dy = -SEARCH_RADIUS_Y; dy <= SEARCH_RADIUS_Y; dy++) {
                for (int dz = -SEARCH_RADIUS_XZ; dz <= SEARCH_RADIUS_XZ; dz++) {
                    BlockPos pos = origin.offset(dx, dy, dz);
                    if (layerModeEnabled && pos.getY() != targetLayerY) {
                        continue;
                    }

                    BlockState desired = schematicWorld.getBlockState(pos);
                    if (desired.isAir()) {
                        continue;
                    }

                    BlockState current = world.getBlockState(pos);
                    boolean needsPlace = current.canBeReplaced();
                    boolean needsBreakWrong = breakWrongBlockEnabled
                        && !current.isAir()
                        && !current.canBeReplaced()
                        && PrinterEngine.isWrongBlock(current, desired);
                    boolean needsBreakState = breakWrongStateEnabled
                        && !current.isAir()
                        && !current.canBeReplaced()
                        && PrinterEngine.isWrongState(current, desired);

                    if (!needsPlace && !needsBreakWrong && !needsBreakState) {
                        continue;
                    }

                    if (needsPlace) {
                        Item item = desired.getBlock().asItem();
                        if (item == Items.AIR || !InventoryHelper.hasItem(player, item)) {
                            continue;
                        }
                    }

                    double distSq = eyePos.distanceToSqr(Vec3.atCenterOf(pos));
                    if (distSq < bestDistSq) {
                        bestDistSq = distSq;
                        bestPos = pos;
                    }
                }
            }
        }

        return bestPos;
    }
}
