package com.libriumteam.speedruns_mod.client.compat;

import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.PlayerFaceRenderer;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.FormattedCharSequence;
import net.minecraft.world.item.ItemStack;

/** Minecraft 1.20.1 GuiGraphics adapter; shared screens keep their rendering logic. */
public final class UiGraphics {
    private static final ResourceLocation GUI_ICONS = new ResourceLocation("minecraft", "textures/gui/icons.png");
    private final GuiGraphics delegate;

    public UiGraphics(GuiGraphics delegate) { this.delegate = delegate; }

    public void centeredText(Font font, Component text, int x, int y, int color) {
        delegate.drawCenteredString(font, text, x, y, color);
    }

    public void centeredText(Font font, String text, int x, int y, int color) {
        delegate.drawCenteredString(font, text, x, y, color);
    }

    public void centeredText(Font font, FormattedCharSequence text, int x, int y, int color) {
        delegate.drawCenteredString(font, text, x, y, color);
    }

    public void text(Font font, Component text, int x, int y, int color) {
        delegate.drawString(font, text, x, y, color);
    }

    public void text(Font font, Component text, int x, int y, int color, boolean shadow) {
        delegate.drawString(font, text, x, y, color, shadow);
    }

    public void text(Font font, String text, int x, int y, int color) {
        delegate.drawString(font, text, x, y, color);
    }

    public void text(Font font, String text, int x, int y, int color, boolean shadow) {
        delegate.drawString(font, text, x, y, color, shadow);
    }

    public void text(Font font, FormattedCharSequence text, int x, int y, int color) {
        delegate.drawString(font, text, x, y, color);
    }

    public void text(Font font, FormattedCharSequence text, int x, int y, int color, boolean shadow) {
        delegate.drawString(font, text, x, y, color, shadow);
    }

    public void fill(int x1, int y1, int x2, int y2, int color) {
        delegate.fill(x1, y1, x2, y2, color);
    }

    public void item(ItemStack stack, int x, int y) {
        delegate.renderItem(stack, x, y);
    }

    public void setTooltipForNextFrame(Font font, Component text, int x, int y) {
        delegate.renderTooltip(font, text, x, y);
    }

    @SuppressWarnings({"rawtypes", "unchecked"})
    public void setComponentTooltipForNextFrame(Font font, java.util.List<?> lines, int x, int y) {
        delegate.renderComponentTooltip(font, (java.util.List) lines, x, y);
    }

    public int guiWidth() { return delegate.guiWidth(); }

    public void drawTexture(CompatId texture, int x, int y, int width, int height) {
        delegate.blit(texture.unwrap(), x, y, 0, 0.0F, 0.0F, width, height, width, height);
    }

    public void drawSprite(CompatId sprite, int x, int y, int width, int height) {
        // Minecraft 1.20.1 has no GUI sprite atlas; server-list status icons live in icons.png.
        if ("minecraft".equals(sprite.namespace()) && sprite.path().startsWith("server_list/")) {
            int row = switch (sprite.path().substring("server_list/".length())) {
                case "ping_1", "pinging_1" -> 0;
                case "ping_2" -> 1;
                case "ping_3" -> 2;
                case "ping_4" -> 3;
                case "ping_5" -> 4;
                default -> 5;
            };
            delegate.blit(GUI_ICONS, x, y, 0.0F, row * 8.0F, width, height, 256, 256);
        }
    }

    public void drawPlayerFace(ResourceLocation skin, int x, int y, int size) {
        PlayerFaceRenderer.draw(delegate, skin, x, y, size);
    }
}
