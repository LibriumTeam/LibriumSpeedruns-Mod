package com.libriumteam.speedruns_mod.client.compat;

import net.minecraft.resources.Identifier;

/** Minecraft 1.21.11 GUI pipeline adapter. */
public final class GuiCompat {
    private GuiCompat() { }

    public static void drawTexture(UiGraphics graphics, Identifier texture, int x, int y, int width, int height) {
        graphics.drawTexture(texture, x, y, width, height);
    }

    public static void drawSprite(UiGraphics graphics, Identifier sprite, int x, int y, int width, int height) {
        graphics.drawSprite(sprite, x, y, width, height);
    }
}
