package com.libriumteam.speedruns_mod.client.compat;

import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.GuiPipeline;
import net.minecraft.resources.Identifier;

/** Minecraft 26.4.1 GUI pipeline adapter. */
public final class GuiCompat {
    private GuiCompat() { }

    public static void drawTexture(GuiGraphicsExtractor graphics, Identifier texture, int x, int y, int width, int height) {
        graphics.blit(GuiPipeline.TEXTURED, texture, x, y, 0, 0, width, height, width, height);
    }

    public static void drawSprite(GuiGraphicsExtractor graphics, Identifier sprite, int x, int y, int width, int height) {
        graphics.blitSprite(GuiPipeline.TEXTURED, sprite, x, y, width, height);
    }
}
