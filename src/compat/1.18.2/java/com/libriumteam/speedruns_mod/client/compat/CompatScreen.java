package com.libriumteam.speedruns_mod.client.compat;

import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

/**
 * Minecraft 1.18.2 screen render adapter.
 * Screen.render only draws renderables in 1.18.2, so explicitly draw the stock background first
 * (opaque dirt menu background or the in-world gradient) before widgets and custom content.
 */
public abstract class CompatScreen extends Screen {
    protected CompatScreen(Component title) { super(title); }

    @Override public void render(PoseStack poseStack, int mouseX, int mouseY, float partialTick) {
        renderBackground(poseStack);
        super.render(poseStack, mouseX, mouseY, partialTick);
        renderScreen(new UiGraphics(poseStack), mouseX, mouseY, partialTick);
    }

    protected abstract void renderScreen(UiGraphics g, int mx, int my, float delta);
}
