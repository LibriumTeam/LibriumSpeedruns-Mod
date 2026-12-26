package com.libriumteam.speedruns_mod.client.compat;

import java.util.function.Consumer;
import net.fabricmc.fabric.api.client.rendering.v1.hud.HudElementRegistry;
import net.fabricmc.fabric.api.client.rendering.v1.hud.VanillaHudElements;
import net.fabricmc.fabric.api.client.screen.v1.ScreenEvents;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.Screen;

/** Minecraft 26.3 / Fabric API 0.166.0 event signature adapter. */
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
        ScreenEvents.afterExtract(screen).register((ignored, graphics, mouseX, mouseY, delta) ->
                listener.afterExtract(ignored, new UiGraphics(graphics), mouseX, mouseY, delta));
    }

    public static void registerRunHud(CompatId id, Consumer<UiGraphics> renderer) {
        HudElementRegistry.attachElementBefore(VanillaHudElements.CHAT, id.unwrap(), (graphics, tracker) -> renderer.accept(new UiGraphics(graphics)));
    }
}
