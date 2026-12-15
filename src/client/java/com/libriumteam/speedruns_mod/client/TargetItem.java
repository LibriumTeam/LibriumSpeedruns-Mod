package com.libriumteam.speedruns_mod.client;

import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

/** Resolve item names through Minecraft's own language and resource packs. */
public final class TargetItem {
    private TargetItem() {}
    public static Item resolve(String id) {
        Identifier identifier=Identifier.tryParse(id);
        return identifier==null?Items.AIR:BuiltInRegistries.ITEM.getOptional(identifier).orElse(Items.AIR);
    }
    public static Component name(String id,String fallback) {
        Item item=resolve(id);
        if (item == Items.AIR) return Component.literal(fallback.isBlank() ? id : fallback);
        if (!item.builtInRegistryHolder().areComponentsBound()) return Component.translatable(item.getDescriptionId());
        return new ItemStack(item).getHoverName();
    }
}
