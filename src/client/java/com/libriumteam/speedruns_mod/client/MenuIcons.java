package com.libriumteam.speedruns_mod.client;

import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.resources.Identifier;

/** Menu icons are textures so they can be drawn before item components are bound. */
final class MenuIcons {
    static final Identifier BLAZE_POWDER = texture("item/blaze_powder");
    static final Identifier TRIPWIRE_HOOK = texture("block/tripwire_hook");
    static final Identifier COMPASS = texture("item/compass_16");
    static final Identifier PAPER = texture("item/paper");
    static final Identifier LIME_DYE = texture("item/lime_dye");
    static final Identifier BARRIER = texture("item/barrier");

    private MenuIcons() {}

    private static Identifier texture(String path) {
        return Identifier.withDefaultNamespace("textures/" + path + ".png");
    }

    static void draw(GuiGraphicsExtractor graphics, Identifier texture, int x, int y) {
        graphics.blit(RenderPipelines.GUI_TEXTURED, texture, x, y, 0, 0, 16, 16, 16, 16);
    }
}
