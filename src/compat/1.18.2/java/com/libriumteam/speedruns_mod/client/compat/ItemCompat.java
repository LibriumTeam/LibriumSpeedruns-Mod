package com.libriumteam.speedruns_mod.client.compat;

import net.minecraft.core.Registry;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;

/** Minecraft 1.18.2 item registry adapter (pre-BuiltInRegistries, always bound items). */
public final class ItemCompat {
    private ItemCompat() { }

    public static boolean areComponentsBound(Item item) {
        return true;
    }

    public static Item resolveItem(CompatId id) {
        return Registry.ITEM.get(id.unwrap());
    }

    public static String id(Item item) {
        return Registry.ITEM.getKey(item).toString();
    }

    public static void drawUnboundPreview(UiGraphics graphics, Item item, int x, int y) {
        graphics.item(new ItemStack(item), x, y);
    }
}
