package com.libriumteam.speedruns_mod.client.compat;

import net.minecraft.core.Registry;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;

/** Minecraft 1.16.5 item registry adapter (pre-BuiltInRegistries). */
public final class ItemCompat {
    private ItemCompat() { }

    public static boolean areComponentsBound(Item item) {
        return true;
    }

    public static Item resolveItem(CompatId id) {
        Item item = Registry.ITEM.get(id.unwrap());
        return item == null ? net.minecraft.world.item.Items.AIR : item;
    }

    public static String id(Item item) {
        return Registry.ITEM.getKey(item).toString();
    }

    public static void drawUnboundPreview(UiGraphics graphics, Item item, int x, int y) {
        graphics.item(new ItemStack(item), x, y);
    }
}
