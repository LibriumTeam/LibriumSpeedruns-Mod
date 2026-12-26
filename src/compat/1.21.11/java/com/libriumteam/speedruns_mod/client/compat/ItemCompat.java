package com.libriumteam.speedruns_mod.client.compat;

import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

/** Minecraft 1.21.11 item holder binding adapter. */
public final class ItemCompat {
    private ItemCompat() { }

    public static boolean areComponentsBound(Item item) {
        return item.builtInRegistryHolder().isBound();
    }

    public static Item resolveItem(CompatId id) {
        return BuiltInRegistries.ITEM.getOptional(id.unwrap()).orElse(Items.AIR);
    }

    public static String id(Item item) { return BuiltInRegistries.ITEM.getKey(item).toString(); }

    public static void drawUnboundPreview(UiGraphics graphics, Item item, int x, int y) {
        ItemStack preview = new ItemStack(item);
        preview.set(DataComponents.ITEM_MODEL, BuiltInRegistries.ITEM.getKey(item));
        graphics.item(preview, x, y);
    }
}
