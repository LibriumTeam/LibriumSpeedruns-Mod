package com.libriumteam.speedruns_mod.client.compat;

import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

/** Minecraft 26.3 screen render-state signature adapter. */
public abstract class CompatScreen extends Screen {
    protected CompatScreen(Component title) { super(title); }

    @Override public void extractRenderState(GuiGraphicsExtractor g, int mx, int my, float delta) {
        super.extractRenderState(g, mx, my, delta);
        renderScreen(new UiGraphics(g), mx, my, delta);
    }

    protected abstract void renderScreen(UiGraphics g, int mx, int my, float delta);
}
