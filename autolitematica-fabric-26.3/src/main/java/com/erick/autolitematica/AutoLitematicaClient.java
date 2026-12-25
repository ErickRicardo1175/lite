package com.erick.autolitematica;

import com.mojang.blaze3d.platform.InputConstants;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.keymapping.v1.KeyMappingHelper;
import net.minecraft.client.KeyMapping;
import net.minecraft.resources.Identifier;
import net.minecraft.sounds.SoundEvents;

public class AutoLitematicaClient implements ClientModInitializer {

    private static final KeyMapping.Category CATEGORY =
        KeyMapping.Category.register(Identifier.fromNamespaceAndPath("autolitematica", "main"));

    private static KeyMapping toggleKey;
    private static KeyMapping cycleOrderKey;
    private static KeyMapping toggleBreakWrongKey;

    private static boolean enabled = false;
    private static boolean breakWrongEnabled = false;
    private static BuildOrder buildOrder = BuildOrder.BOTTOM_UP;

    private final PrinterEngine printerEngine = new PrinterEngine();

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

        PrinterHud.register();

        ClientTickEvents.END_CLIENT_TICK.register(mc -> {
            while (toggleKey.consumeClick()) {
                enabled = !enabled;
                if (!enabled) {
                    PrinterHud.clearMissingMaterial();
                    printerEngine.stopBreaking(mc);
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
                if (!breakWrongEnabled) {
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

            if (enabled) {
                printerEngine.tick(mc, buildOrder, breakWrongEnabled);
            }
        });
    }

    public static boolean isEnabled() {
        return enabled;
    }

    public static boolean isBreakWrongEnabled() {
        return breakWrongEnabled;
    }

    public static BuildOrder getBuildOrder() {
        return buildOrder;
    }
}
