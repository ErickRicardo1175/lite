package com.erick.autolitematica;

import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.inventory.ContainerInput;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;

/**
 * Busca el bloque necesario en la hotbar o en el inventario principal
 * y lo mueve automáticamente a la mano sin depender de mods en el servidor.
 */
public final class InventoryHelper {

    private InventoryHelper() {}

    /**
     * Asegura que el jugador tenga el ítem requerido en la mano principal.
     * @return true si el ítem quedó listo en la mano, false si no hay en el inventario.
     */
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
                // En el contenedor del jugador, los índices 9..35 coinciden directamente con inventoryMenu
                mc.gameMode.handleInventoryMouseClick(
                    player.inventoryMenu.containerId,
                    invSlot,
                    targetHotbarSlot,
                    ContainerInput.SWAP,
                    player
                );
                return true;
            }
        }

        return false;
    }

    /**
     * Comprueba si el jugador posee al menos 1 unidad del ítem en cualquier espacio del inventario.
     */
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
