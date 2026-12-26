package com.libriumteam.speedruns_mod.client.compat;

import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;

/** Minecraft 1.21.11 item holder binding adapter. */
public final class ItemCompat {
    private ItemCompat() { }

    public static boolean areComponentsBound(Item item) {
        return item.builtInRegistryHolder().isBound();
    }

    public static ItemStack previewStack(Item item) {
        return new ItemStack(item);
    }
}
