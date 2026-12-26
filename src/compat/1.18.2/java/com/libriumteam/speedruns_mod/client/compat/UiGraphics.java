package com.libriumteam.speedruns_mod.client.compat;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiComponent;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.renderer.GameRenderer;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.FormattedCharSequence;
import net.minecraft.world.item.ItemStack;

/** Minecraft 1.18.2 PoseStack/GuiComponent adapter; shared screens keep their rendering logic. */
public final class UiGraphics {
    private static final ResourceLocation GUI_ICONS = new ResourceLocation("minecraft", "textures/gui/icons.png");
    private final PoseStack poseStack;

    public UiGraphics(PoseStack poseStack) { this.poseStack = poseStack; }

    public void centeredText(Font font, Component text, int x, int y, int color) {
        GuiComponent.drawCenteredString(poseStack, font, text, x, y, color);
    }

    public void centeredText(Font font, String text, int x, int y, int color) {
        GuiComponent.drawCenteredString(poseStack, font, text, x, y, color);
    }

    public void centeredText(Font font, FormattedCharSequence text, int x, int y, int color) {
        GuiComponent.drawCenteredString(poseStack, font, text, x, y, color);
    }

    public void text(Font font, Component text, int x, int y, int color) {
        text(font, text, x, y, color, true);
    }

    public void text(Font font, Component text, int x, int y, int color, boolean shadow) {
        if (shadow) font.drawShadow(poseStack, text, x, y, color);
        else font.draw(poseStack, text, x, y, color);
    }

    public void text(Font font, String text, int x, int y, int color) {
        text(font, text, x, y, color, true);
    }

    public void text(Font font, String text, int x, int y, int color, boolean shadow) {
        if (shadow) font.drawShadow(poseStack, text, x, y, color);
        else font.draw(poseStack, text, x, y, color);
    }

    public void text(Font font, FormattedCharSequence text, int x, int y, int color) {
        text(font, text, x, y, color, true);
    }

    public void text(Font font, FormattedCharSequence text, int x, int y, int color, boolean shadow) {
        if (shadow) font.drawShadow(poseStack, text, x, y, color);
        else font.draw(poseStack, text, x, y, color);
    }

    public void fill(int x1, int y1, int x2, int y2, int color) {
        GuiComponent.fill(poseStack, x1, y1, x2, y2, color);
    }

    public void item(ItemStack stack, int x, int y) {
        Minecraft.getInstance().getItemRenderer().renderAndDecorateItem(stack, x, y);
    }

    public void setTooltipForNextFrame(Font font, Component text, int x, int y) {
        Screen screen = Minecraft.getInstance().screen;
        if (screen != null) screen.renderTooltip(poseStack, text, x, y);
    }

    @SuppressWarnings({"rawtypes", "unchecked"})
    public void setComponentTooltipForNextFrame(Font font, java.util.List<?> lines, int x, int y) {
        Screen screen = Minecraft.getInstance().screen;
        if (screen != null) screen.renderComponentTooltip(poseStack, (java.util.List) lines, x, y);
    }

    public int guiWidth() { return Minecraft.getInstance().getWindow().getGuiScaledWidth(); }

    public void drawTexture(CompatId texture, int x, int y, int width, int height) {
        bindTexture(texture.unwrap());
        GuiComponent.blit(poseStack, x, y, 0, 0.0F, 0.0F, width, height, width, height);
    }

    public void drawSprite(CompatId sprite, int x, int y, int width, int height) {
        // Minecraft 1.18.2 has no GUI sprite atlas; server-list status icons live in icons.png.
        if ("minecraft".equals(sprite.namespace()) && sprite.path().startsWith("server_list/")) {
            int row = switch (sprite.path().substring("server_list/".length())) {
                case "ping_1", "pinging_1" -> 0;
                case "ping_2" -> 1;
                case "ping_3" -> 2;
                case "ping_4" -> 3;
                case "ping_5" -> 4;
                default -> 5;
            };
            bindTexture(GUI_ICONS);
            GuiComponent.blit(poseStack, x, y, 0, 0.0F, row * 8.0F, width, height, 256, 256);
        }
    }

    public void drawPlayerFace(ResourceLocation skin, int x, int y, int size) {
        bindTexture(skin);
        GuiComponent.blit(poseStack, x, y, size, size, 8.0F, 8.0F, 8, 8, 64, 64);
        GuiComponent.blit(poseStack, x, y, size, size, 40.0F, 8.0F, 8, 8, 64, 64);
    }

    private static void bindTexture(ResourceLocation texture) {
        RenderSystem.setShader(GameRenderer::getPositionTexShader);
        RenderSystem.setShaderColor(1.0F, 1.0F, 1.0F, 1.0F);
        RenderSystem.setShaderTexture(0, texture);
        RenderSystem.enableBlend();
        RenderSystem.defaultBlendFunc();
    }
}
