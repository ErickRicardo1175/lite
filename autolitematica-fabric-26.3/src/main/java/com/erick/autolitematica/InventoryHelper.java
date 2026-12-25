package com.erick.autolitematica;

import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.inventory.ContainerInput;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;

import java.lang.reflect.Method;

/**
 * Busca el bloque necesario en la hotbar o en el inventario principal
 * y lo mueve automáticamente a la mano sin depender de mods en el servidor.
 */
public final class InventoryHelper {

    private static Method swapClickMethod = null;
    private static boolean swapMethodSearched = false;

    private InventoryHelper() {}

    public static boolean selectOrFetchItem(Minecraft mc, Item targetItem) {
        LocalPlayer player = mc.player;
        if (player == null || mc.gameMode == null) {
            return false;
        }

        Inventory inv = player.getInventory();

        // 1. Ya está en la mano principal
        if (player.getMainHandItem().is(targetItem)) {
            return true;
        }

        // 2. Buscar en la hotbar (slots 0..8)
        for (int hotbarSlot = 0; hotbarSlot < 9; hotbarSlot++) {
            ItemStack stack = inv.getItem(hotbarSlot);
            if (!stack.isEmpty() && stack.is(targetItem)) {
                inv.setSelectedSlot(hotbarSlot);
                return true;
            }
        }

        // 3. Buscar en el inventario principal (slots 9..35) y moverlo al slot actual de la hotbar
        int targetHotbarSlot = inv.getSelectedSlot();
        for (int invSlot = 9; invSlot < 36; invSlot++) {
            ItemStack stack = inv.getItem(invSlot);
            if (!stack.isEmpty() && stack.is(targetItem)) {
                return swapInventorySlot(mc, player, invSlot, targetHotbarSlot);
            }
        }

        return false;
    }

    private static boolean swapInventorySlot(Minecraft mc, LocalPlayer player, int invSlot, int hotbarSlot) {
        if (!swapMethodSearched) {
            swapMethodSearched = true;
            for (Method m : mc.gameMode.getClass().getMethods()) {
                Class<?>[] params = m.getParameterTypes();
                if (params.length == 5
                    && params[0] == int.class
                    && params[1] == int.class
                    && params[2] == int.class
                    && params[3] == ContainerInput.class
                    && params[4].isAssignableFrom(LocalPlayer.class)) {
                    swapClickMethod = m;
                    break;
                }
            }
        }

        if (swapClickMethod == null) {
            return false;
        }

        try {
            swapClickMethod.invoke(
                mc.gameMode,
                player.inventoryMenu.containerId,
                invSlot,
                hotbarSlot,
                ContainerInput.SWAP,
                player
            );
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    public static boolean hasItem(LocalPlayer player, Item targetItem) {
        Inventory inv = player.getInventory();
        for (int i = 0; i < 36; i++) {
            ItemStack stack = inv.getItem(i);
            if (!stack.isEmpty() && stack.is(targetItem)) {
                return true;
            }
        }
        return false;
    }
}
