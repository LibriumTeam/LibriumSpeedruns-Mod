package com.libriumteam.speedruns_mod.client.compat;

import java.util.function.Consumer;
import net.fabricmc.fabric.api.client.rendering.v1.hud.HudElementRegistry;
import net.fabricmc.fabric.api.client.screen.v1.ScreenEvents;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.resources.Identifier;

/** Minecraft 26.4.1 / Fabric API 0.170.1 event signature adapter. */
public final class ClientEventsCompat {
    private ClientEventsCompat() { }

    public static void onScreenInit(ScreenEvents.AfterInit listener) {
        ScreenEvents.AFTER_INIT.register(listener);
    }

    @FunctionalInterface
    public interface AfterExtract {
        void afterExtract(Screen screen, UiGraphics graphics, int mouseX, int mouseY, float delta);
    }

    public static void onAfterExtract(Screen screen, AfterExtract listener) {
        ScreenEvents.afterExtract(screen).register((ignored, graphics) ->
                listener.afterExtract(ignored, new UiGraphics(graphics), graphics.mouseX(), graphics.mouseY(), graphics.partialTicks()));
    }

    public static void addHudBefore(Identifier before, Identifier id, Consumer<UiGraphics> renderer) {
        HudElementRegistry.attachElementBefore(before, id, graphics -> renderer.accept(new UiGraphics(graphics)));
    }
}
