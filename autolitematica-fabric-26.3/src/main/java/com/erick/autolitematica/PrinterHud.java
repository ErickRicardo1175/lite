package com.erick.autolitematica;

import net.fabricmc.fabric.api.client.rendering.v1.hud.HudElementRegistry;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.resources.Identifier;
import net.minecraft.util.Util;

/**
 * Renderiza avisos discretos en pantalla (HUD) sin escribir nada en el chat.
 */
public final class PrinterHud {

    private static final Identifier HUD_ID = Identifier.fromNamespaceAndPath("autolitematica", "status_hud");

    private static volatile String missingMaterialName = null;
    private static volatile long missingUntilMs = 0L;

    private PrinterHud() {}

    public static void register() {
        HudElementRegistry.addLast(HUD_ID, PrinterHud::render);
    }

    public static void showMissingMaterial(String blockDisplayName) {
        missingMaterialName = blockDisplayName;
        missingUntilMs = Util.getMillis() + 3500L;
    }

    public static void clearMissingMaterial() {
        missingMaterialName = null;
        missingUntilMs = 0L;
    }

    private static void render(GuiGraphicsExtractor graphics, DeltaTracker deltaTracker) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null) {
            return;
        }

        boolean enabled = AutoLitematicaClient.isEnabled();
        long now = Util.getMillis();
        boolean showMissing = missingMaterialName != null && now < missingUntilMs;

        if (!enabled && !showMissing) {
            return;
        }

        Font font = mc.font;
        int screenWidth = graphics.guiWidth();

        if (enabled) {
            String capaText = AutoLitematicaClient.isLayerModeEnabled()
                ? " | Capa Y: " + AutoLitematicaClient.getTargetLayerY()
                : "";
            String rojosText = AutoLitematicaClient.isBreakWrongEnabled() ? " | Rojos: ON" : "";
            String estadosText = AutoLitematicaClient.isBreakWrongStateEnabled() ? " | Estados: ON" : "";
            String moverText = AutoLitematicaClient.isAutoMoveEnabled() ? " | Auto-Mover: ON" : "";

            String statusText = "AutoLitematica: ON  [" + AutoLitematicaClient.getBuildOrder().getLabel() + "]"
                + capaText + rojosText + estadosText + moverText;

            int textWidth = font.width(statusText);
            int padX = 8;
            int boxW = textWidth + padX * 2;
            int boxH = 16;
            int x = (screenWidth - boxW) / 2;
            int y = 8;

            graphics.fill(x, y, x + boxW, y + boxH, 0xAA101418);
            graphics.fill(x, y, x + boxW, y + 1, 0xFF38D39F);
            graphics.text(font, statusText, x + padX, y + 4, 0xFFE6FFF5, true);
        }

        if (showMissing) {
            String alertText = "Falta material: " + missingMaterialName;
            int textWidth = font.width(alertText);
            int padX = 10;
            int boxW = textWidth + padX * 2;
            int boxH = 18;
            int x = (screenWidth - boxW) / 2;
            int y = enabled ? 28 : 8;

            graphics.fill(x, y, x + boxW, y + boxH, 0xCC2B0E0E);
            graphics.fill(x, y, x + boxW, y + 1, 0xFFFF5555);
            graphics.fill(x, y + boxH - 1, x + boxW, y + boxH, 0xFFFF5555);
            graphics.text(font, alertText, x + padX, y + 5, 0xFFFFD6D6, true);
        }
    }
}
