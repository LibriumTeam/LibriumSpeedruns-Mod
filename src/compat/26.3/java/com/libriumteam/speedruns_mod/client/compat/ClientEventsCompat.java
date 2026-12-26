package com.libriumteam.speedruns_mod.client.compat;

import java.util.function.Consumer;
import net.fabricmc.fabric.api.client.rendering.v1.hud.HudElementRegistry;
import net.fabricmc.fabric.api.client.screen.v1.ScreenEvents;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.resources.Identifier;

/** Minecraft 26.3 / Fabric API 0.166.0 event signature adapter. */
public final class ClientEventsCompat {
    private ClientEventsCompat() { }

    @FunctionalInterface
    public interface AfterExtract {
        void afterExtract(Screen screen, GuiGraphicsExtractor graphics, int mouseX, int mouseY, float delta);
    }

    public static void onAfterExtract(Screen screen, AfterExtract listener) {
        ScreenEvents.afterExtract(screen).register((ignored, graphics, mouseX, mouseY, delta) ->
                listener.afterExtract(ignored, graphics, mouseX, mouseY, delta));
    }

    public static void addHudBefore(Identifier before, Identifier id, Consumer<GuiGraphicsExtractor> renderer) {
        HudElementRegistry.attachElementBefore(before, id, (graphics, tracker) -> renderer.accept(graphics));
    }
}
