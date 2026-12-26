package com.libriumteam.speedruns_mod.client.compat;

import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.PlayerFaceExtractor;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.util.FormattedCharSequence;
import net.minecraft.world.entity.player.PlayerSkin;
import net.minecraft.world.item.ItemStack;

/** Minecraft 26.3 GuiGraphicsExtractor adapter; shared screens keep their rendering logic. */
public final class UiGraphics {
    private final GuiGraphicsExtractor delegate;

    public UiGraphics(GuiGraphicsExtractor delegate) { this.delegate = delegate; }

    public void centeredText(Font font, Component text, int x, int y, int color) {
        delegate.centeredText(font, text, x, y, color);
    }

    public void centeredText(Font font, String text, int x, int y, int color) {
        delegate.centeredText(font, text, x, y, color);
    }

    public void centeredText(Font font, FormattedCharSequence text, int x, int y, int color) {
        delegate.centeredText(font, text, x, y, color);
    }

    public void text(Font font, Component text, int x, int y, int color) {
        delegate.text(font, text, x, y, color);
    }

    public void text(Font font, Component text, int x, int y, int color, boolean shadow) {
        delegate.text(font, text, x, y, color, shadow);
    }

    public void text(Font font, String text, int x, int y, int color) {
        delegate.text(font, text, x, y, color);
    }

    public void text(Font font, String text, int x, int y, int color, boolean shadow) {
        delegate.text(font, text, x, y, color, shadow);
    }

    public void text(Font font, FormattedCharSequence text, int x, int y, int color) {
        delegate.text(font, text, x, y, color);
    }

    public void text(Font font, FormattedCharSequence text, int x, int y, int color, boolean shadow) {
        delegate.text(font, text, x, y, color, shadow);
    }

    public void fill(int x1, int y1, int x2, int y2, int color) {
        delegate.fill(x1, y1, x2, y2, color);
    }

    public void item(ItemStack stack, int x, int y) {
        delegate.item(stack, x, y);
    }

    public void setTooltipForNextFrame(Component text, int x, int y) {
        delegate.setTooltipForNextFrame(text, x, y);
    }

    public void setTooltipForNextFrame(Font font, Component text, int x, int y) {
        delegate.setTooltipForNextFrame(text, x, y);
    }

    @SuppressWarnings({"rawtypes", "unchecked"})
    public void setComponentTooltipForNextFrame(Font font, java.util.List<?> lines, int x, int y) {
        delegate.setComponentTooltipForNextFrame(font, (java.util.List) lines, x, y);
    }

    public int guiWidth() { return delegate.guiWidth(); }

    public void drawTexture(CompatId texture, int x, int y, int width, int height) {
        delegate.blit(RenderPipelines.GUI_TEXTURED, texture.unwrap(), x, y, 0, 0, width, height, width, height);
    }

    public void drawSprite(CompatId sprite, int x, int y, int width, int height) {
        delegate.blitSprite(RenderPipelines.GUI_TEXTURED, sprite.unwrap(), x, y, width, height);
    }

    public void drawPlayerFace(PlayerSkin skin, int x, int y, int size) {
        PlayerFaceExtractor.extractRenderState(delegate, skin, x, y, size);
    }
}
