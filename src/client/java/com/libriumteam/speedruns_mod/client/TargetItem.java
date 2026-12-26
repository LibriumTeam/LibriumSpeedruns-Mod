package com.libriumteam.speedruns_mod.client;

import com.libriumteam.speedruns_mod.TargetIdentity;
import com.libriumteam.speedruns_mod.client.compat.CompatId;
import com.libriumteam.speedruns_mod.client.compat.CompatText;
import com.libriumteam.speedruns_mod.client.compat.ItemCompat;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

/** Resolve item names through Minecraft's own language and resource packs. */
public final class TargetItem {
    private TargetItem() { }

    /** Two-arg compatibility overload: empty catalog version never applies legacy aliases. */
    public static Item resolve(String id) {
        return resolve(id, "");
    }

    public static Item resolve(String id, String catalogVersion) {
        CompatId identifier = CompatId.tryParse(TargetIdentity.clientItemId(id, catalogVersion));
        return identifier == null ? Items.AIR : ItemCompat.resolveItem(identifier);
    }

    /** Two-arg compatibility overload: empty catalog version never applies legacy aliases. */
    public static Component name(String id, String fallback) {
        return name(id, fallback, "");
    }

    public static Component name(String id, String fallback, String catalogVersion) {
        Item item = resolve(id, catalogVersion);
        if (item == Items.AIR) return CompatText.literal(fallback.isBlank() ? id : fallback);
        if (!ItemCompat.areComponentsBound(item)) return CompatText.translatable(item.getDescriptionId());
        return new ItemStack(item).getHoverName();
    }
}
