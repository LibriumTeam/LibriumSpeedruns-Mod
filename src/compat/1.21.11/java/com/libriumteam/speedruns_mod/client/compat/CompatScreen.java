package com.libriumteam.speedruns_mod.client.compat;

import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

/** Minecraft 1.21.11 screen render signature adapter. */
public abstract class CompatScreen extends Screen {
    protected CompatScreen(Component title) { super(title); }

    @Override public void render(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        super.render(graphics, mouseX, mouseY, partialTick);
        renderScreen(new UiGraphics(graphics), mouseX, mouseY, partialTick);
    }

    protected abstract void renderScreen(UiGraphics g, int mx, int my, float delta);
}
