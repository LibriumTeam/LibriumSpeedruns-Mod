package com.libriumteam.speedruns_mod.client.compat;

import net.minecraft.core.Holder;
import net.minecraft.core.component.DataComponentMap;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;

/** Minecraft 26.4.1 item holder component binding adapter. */
public final class ItemCompat {
    private ItemCompat() { }

    public static boolean areComponentsBound(Item item) {
        return item.builtInRegistryHolder().areComponentsBound();
    }

    public static ItemStack previewStack(Item item) {
        return new ItemStack(Holder.direct(item, DataComponentMap.EMPTY));
    }
}
