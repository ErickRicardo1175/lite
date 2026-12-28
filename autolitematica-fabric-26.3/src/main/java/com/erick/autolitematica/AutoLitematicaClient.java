package com.erick.autolitematica;

import com.mojang.blaze3d.platform.InputConstants;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.keymapping.v1.KeyMappingHelper;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.resources.Identifier;
import net.minecraft.sounds.SoundEvents;

public class AutoLitematicaClient implements ClientModInitializer {

    private static final KeyMapping.Category CATEGORY =
        KeyMapping.Category.register(Identifier.fromNamespaceAndPath("autolitematica", "main"));

    private static KeyMapping toggleKey;
    private static KeyMapping cycleOrderKey;
    private static KeyMapping toggleBreakWrongKey;
    private static KeyMapping toggleBreakWrongStateKey;
    private static KeyMapping toggleAutoMoveKey;
    private static KeyMapping toggleLayerModeKey;
    private static KeyMapping layerUpKey;
    private static KeyMapping layerDownKey;

    private static boolean enabled = false;
    private static boolean breakWrongEnabled = false;
    private static boolean breakWrongStateEnabled = false;
    private static boolean autoMoveEnabled = false;
    private static boolean layerModeEnabled = false;
    private static int targetLayerY = 0;
    private static BuildOrder buildOrder = BuildOrder.BOTTOM_UP;

    private final PrinterEngine printerEngine = new PrinterEngine();
    private final AutoMover autoMover = new AutoMover();

    @Override
    public void onInitializeClient() {
        toggleKey = KeyMappingHelper.registerKeyMapping(new KeyMapping(
            "key.autolitematica.toggle",
            InputConstants.Type.KEYBOARD,
            InputConstants.KEY_P,
            CATEGORY
        ));

        cycleOrderKey = KeyMappingHelper.registerKeyMapping(new KeyMapping(
            "key.autolitematica.cycle_order",
            InputConstants.Type.KEYBOARD,
            InputConstants.KEY_K,
            CATEGORY
        ));

        toggleBreakWrongKey = KeyMappingHelper.registerKeyMapping(new KeyMapping(
            "key.autolitematica.toggle_break_wrong",
            InputConstants.Type.KEYBOARD,
            InputConstants.KEY_R,
            CATEGORY
        ));

        toggleBreakWrongStateKey = KeyMappingHelper.registerKeyMapping(new KeyMapping(
            "key.autolitematica.toggle_break_wrong_state",
            InputConstants.Type.KEYBOARD,
            InputConstants.KEY_G,
            CATEGORY
        ));

        toggleAutoMoveKey = KeyMappingHelper.registerKeyMapping(new KeyMapping(
            "key.autolitematica.toggle_auto_move",
            InputConstants.Type.KEYBOARD,
            InputConstants.KEY_M,
            CATEGORY
        ));

        toggleLayerModeKey = KeyMappingHelper.registerKeyMapping(new KeyMapping(
            "key.autolitematica.toggle_layer_mode",
            InputConstants.Type.KEYBOARD,
            InputConstants.KEY_L,
            CATEGORY
        ));

        layerUpKey = KeyMappingHelper.registerKeyMapping(new KeyMapping(
            "key.autolitematica.layer_up",
            InputConstants.Type.KEYBOARD,
            InputConstants.KEY_U,
            CATEGORY
        ));

        layerDownKey = KeyMappingHelper.registerKeyMapping(new KeyMapping(
            "key.autolitematica.layer_down",
            InputConstants.Type.KEYBOARD,
            InputConstants.KEY_J,
            CATEGORY
        ));

        PrinterHud.register();

        ClientTickEvents.END_CLIENT_TICK.register(mc -> {
            while (toggleKey.consumeClick()) {
                enabled = !enabled;
                if (!enabled) {
                    PrinterHud.clearMissingMaterial();
                    printerEngine.stopBreaking(mc);
                    autoMover.stop(mc);
                }
                if (mc.player != null) {
                    mc.player.playSound(
                        SoundEvents.UI_BUTTON_CLICK.value(),
                        0.45F,
                        enabled ? 1.2F : 0.8F
                    );
                }
            }

            while (cycleOrderKey.consumeClick()) {
                buildOrder = buildOrder.next();
                if (mc.player != null) {
                    mc.player.playSound(SoundEvents.UI_BUTTON_CLICK.value(), 0.45F, 1.0F);
                }
            }

            while (toggleBreakWrongKey.consumeClick()) {
                breakWrongEnabled = !breakWrongEnabled;
                if (!breakWrongEnabled && !breakWrongStateEnabled) {
                    printerEngine.stopBreaking(mc);
                }
                if (mc.player != null) {
                    mc.player.playSound(
                        SoundEvents.UI_BUTTON_CLICK.value(),
                        0.45F,
                        breakWrongEnabled ? 1.3F : 0.7F
                    );
                }
            }

            while (toggleBreakWrongStateKey.consumeClick()) {
                breakWrongStateEnabled = !breakWrongStateEnabled;
                if (!breakWrongEnabled && !breakWrongStateEnabled) {
                    printerEngine.stopBreaking(mc);
                }
                if (mc.player != null) {
                    mc.player.playSound(
                        SoundEvents.UI_BUTTON_CLICK.value(),
                        0.45F,
                        breakWrongStateEnabled ? 1.35F : 0.65F
                    );
                }
            }

            while (toggleAutoMoveKey.consumeClick()) {
                autoMoveEnabled = !autoMoveEnabled;
                if (!autoMoveEnabled) {
                    autoMover.stop(mc);
                }
                if (mc.player != null) {
                    mc.player.playSound(
                        SoundEvents.UI_BUTTON_CLICK.value(),
                        0.45F,
                        autoMoveEnabled ? 1.4F : 0.6F
                    );
                }
            }

            while (toggleLayerModeKey.consumeClick()) {
                layerModeEnabled = !layerModeEnabled;
                if (layerModeEnabled) {
                    targetLayerY = printerEngine.detectStartingLayer(mc);
                }
                if (mc.player != null) {
                    mc.player.playSound(
                        SoundEvents.UI_BUTTON_CLICK.value(),
                        0.45F,
                        layerModeEnabled ? 1.45F : 0.65F
                    );
                }
            }

            while (layerUpKey.consumeClick()) {
                if (layerModeEnabled) {
                    targetLayerY++;
                    if (mc.player != null) {
                        mc.player.playSound(SoundEvents.UI_BUTTON_CLICK.value(), 0.4F, 1.3F);
                    }
                }
            }

            while (layerDownKey.consumeClick()) {
                if (layerModeEnabled) {
                    targetLayerY--;
                    if (mc.player != null) {
                        mc.player.playSound(SoundEvents.UI_BUTTON_CLICK.value(), 0.4F, 0.85F);
                    }
                }
            }

            if (enabled) {
                printerEngine.tick(
                    mc,
                    buildOrder,
                    breakWrongEnabled,
                    breakWrongStateEnabled,
                    layerModeEnabled,
                    targetLayerY
                );
                if (autoMoveEnabled) {
                    autoMover.tick(
                        mc,
                        breakWrongEnabled,
                        breakWrongStateEnabled,
                        layerModeEnabled,
                        targetLayerY
                    );
                } else {
                    autoMover.stop(mc);
                }
            } else {
                autoMover.stop(mc);
            }
        });
    }

    public static void advanceLayer(Minecraft mc) {
        targetLayerY++;
        if (mc.player != null) {
            mc.player.playSound(SoundEvents.UI_BUTTON_CLICK.value(), 0.5F, 1.5F);
        }
    }

    public static boolean isEnabled() {
        return enabled;
    }

    public static boolean isBreakWrongEnabled() {
        return breakWrongEnabled;
    }

    public static boolean isBreakWrongStateEnabled() {
        return breakWrongStateEnabled;
    }

    public static boolean isAutoMoveEnabled() {
        return autoMoveEnabled;
    }

    public static boolean isLayerModeEnabled() {
        return layerModeEnabled;
    }

    public static int getTargetLayerY() {
        return targetLayerY;
    }

    public static BuildOrder getBuildOrder() {
        return buildOrder;
    }
}
