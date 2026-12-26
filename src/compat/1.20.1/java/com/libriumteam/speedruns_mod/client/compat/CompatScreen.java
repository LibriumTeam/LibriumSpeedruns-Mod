package com.libriumteam.speedruns_mod.client.compat;

import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

/**
 * Minecraft 1.20.1 screen render adapter.
 * Screen.render only draws renderables in 1.20.1, so explicitly draw the stock background first
 * (opaque dirt menu background or the in-world gradient) before widgets and custom content.
 */
public abstract class CompatScreen extends Screen {
    protected CompatScreen(Component title) { super(title); }

    @Override public void render(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        renderBackground(graphics);
        super.render(graphics, mouseX, mouseY, partialTick);
        renderScreen(new UiGraphics(graphics), mouseX, mouseY, partialTick);
    }

    protected abstract void renderScreen(UiGraphics g, int mx, int my, float delta);
}
