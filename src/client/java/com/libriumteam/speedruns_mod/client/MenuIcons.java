package com.libriumteam.speedruns_mod.client;

import com.libriumteam.speedruns_mod.client.compat.CompatId;
import com.libriumteam.speedruns_mod.client.compat.GuiCompat;
import com.libriumteam.speedruns_mod.client.compat.UiGraphics;

/** Menu icons are textures so they can be drawn before item components are bound. */
final class MenuIcons {
    static final CompatId BLAZE_POWDER = texture("item/blaze_powder");
    static final CompatId TRIPWIRE_HOOK = texture("block/tripwire_hook");
    static final CompatId COMPASS = texture("item/compass_16");
    static final CompatId PAPER = texture("item/paper");
    static final CompatId LIME_DYE = texture("item/lime_dye");
    static final CompatId BARRIER = texture("item/barrier");

    private MenuIcons() {}

    private static CompatId texture(String path) {
        return CompatId.withDefaultNamespace("textures/" + path + ".png");
    }

    static void draw(UiGraphics graphics, CompatId texture, int x, int y) {
        GuiCompat.drawTexture(graphics, texture, x, y, 16, 16);
    }
}
