package com.libriumteam.speedruns_mod.client.forge;

import net.minecraft.block.Block;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.GlStateManager;
import net.minecraft.client.renderer.RenderHelper;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.init.Items;
import net.minecraft.item.Item;
import net.minecraft.item.ItemBlock;
import net.minecraft.item.ItemStack;
import net.minecraft.util.ResourceLocation;

/**
 * Minecraft 1.12.2 target presentation and matching.
 *
 * <p>The backend targetId stays raw in the shared run model and finish JSON. Forge 1.12.2 uses
 * the legacy registry names directly ({@code minecraft:grass}, not the modern grass_block alias).</p>
 */
public final class ForgeTargetItem {
    public static final class Target {
        public final String rawId;
        public final String itemId;
        public final int metadata;
        public final Item item;
        public final ItemStack stack;
        public final String displayName;

        private Target(String rawId, String itemId, int metadata, Item item, ItemStack stack, String displayName) {
            this.rawId = rawId;
            this.itemId = itemId;
            this.metadata = metadata;
            this.item = item;
            this.stack = stack;
            this.displayName = displayName;
        }

        public boolean resolved() { return item != null && stack != null && !stack.isEmpty(); }
    }

    private ForgeTargetItem() { }

    public static Target resolve(String rawTargetId, String fallbackName) {
        String raw = rawTargetId == null ? "" : rawTargetId.trim();
        String itemId = raw;
        int metadata = 0;
        int firstColon = raw.indexOf(':');
        int lastColon = raw.lastIndexOf(':');
        if (firstColon > 0 && lastColon > firstColon) {
            try {
                metadata = Integer.parseInt(raw.substring(lastColon + 1));
                itemId = raw.substring(0, lastColon);
            } catch (NumberFormatException ignored) {
                metadata = 0;
                itemId = raw;
            }
        }
        if (metadata < 0) metadata = 0;
        Item item = resolveItem(itemId);
        ItemStack stack = item == null ? null : new ItemStack(item, 1, metadata);
        String displayName;
        if (stack != null && !stack.isEmpty()) {
            displayName = stack.getDisplayName();
        } else if (fallbackName != null && !fallbackName.trim().isEmpty()) {
            displayName = fallbackName;
        } else {
            displayName = raw.isEmpty() ? "minecraft:air" : raw;
        }
        return new Target(raw, itemId, metadata, item, stack, displayName);
    }

    private static Item resolveItem(String itemId) {
        if (itemId == null || itemId.isEmpty()) return null;
        try {
            ResourceLocation key = new ResourceLocation(itemId);
            Item item = Item.REGISTRY.getObject(key);
            if (item != null && item != Items.AIR) return item;
        } catch (RuntimeException ignored) { }
        try {
            Block block = Block.getBlockFromName(itemId);
            if (block != null) {
                Item item = Item.getItemFromBlock(block);
                if (item != null && item != Items.AIR) return item;
            }
        } catch (RuntimeException ignored) { }
        return null;
    }

    /**
     * Subtype items and block items compare legacy metadata variants (stone:3 never matches stone:0).
     * Tools and other non-subtype items use metadata as durability damage, so the same assigned item
     * still matches at any wear level.
     */
    public static boolean isMetadataSensitive(Item item) {
        return item != null && (item.getHasSubtypes() || item instanceof ItemBlock);
    }

    public static boolean matches(ItemStack stack, Target target) {
        if (stack == null || stack.isEmpty() || target == null || !target.resolved()) return false;
        if (stack.getItem() != target.item) return false;
        return !isMetadataSensitive(target.item) || stack.getMetadata() == target.metadata;
    }

    /** Strict item + subtype metadata match so e.g. stone:3 (diorite) never counts as plain minecraft:stone. */
    public static boolean matches(ItemStack stack, String rawTargetId) {
        if (stack == null || stack.isEmpty()) return false;
        return matches(stack, resolve(rawTargetId, ""));
    }

    public static int countInventory(EntityPlayer player, String rawTargetId) {
        if (player == null || player.inventory == null) return 0;
        Target target = resolve(rawTargetId, "");
        if (!target.resolved()) return 0;
        return countInventory(player, target);
    }

    /** Resolves the target item once per inventory scan instead of once per slot. */
    public static int countInventory(EntityPlayer player, Target target) {
        if (player == null || player.inventory == null || target == null || !target.resolved()) return 0;
        int total = 0;
        for (int slot = 0; slot < player.inventory.getSizeInventory(); slot++) {
            ItemStack stack = player.inventory.getStackInSlot(slot);
            if (matches(stack, target)) total += stack.getCount();
        }
        return total;
    }

    public static void drawIcon(Minecraft client, Target target, int x, int y) {
        if (client == null || !target.resolved()) return;
        RenderHelper.enableGUIStandardItemLighting();
        try {
            GlStateManager.color(1.0F, 1.0F, 1.0F, 1.0F);
            client.getRenderItem().renderItemAndEffectIntoGUI(target.stack, x, y);
        } finally {
            RenderHelper.disableStandardItemLighting();
        }
    }

    public static String displayName(String rawTargetId, String fallbackName) {
        return resolve(rawTargetId, fallbackName).displayName;
    }

    public static String rawTargetId(String targetId) {
        return targetId == null ? "" : targetId;
    }
}
