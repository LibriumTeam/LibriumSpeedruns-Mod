package com.libriumteam.speedruns_mod.client.compat;

import java.util.function.Consumer;
import net.fabricmc.fabric.api.client.rendering.v1.hud.HudElementRegistry;
import net.fabricmc.fabric.api.client.rendering.v1.hud.VanillaHudElements;
import net.fabricmc.fabric.api.client.screen.v1.ScreenEvents;
import net.fabricmc.fabric.api.event.Event;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.resources.Identifier;

/** Minecraft 1.21.11 / Fabric API 0.141.6 event signature adapter. */
public final class ClientEventsCompat {
    private static final Identifier LATE_SCREEN_INIT_PHASE = Identifier.fromNamespaceAndPath("speedruns-mod", "late-screen-init");

    static {
        ScreenEvents.AFTER_INIT.addPhaseOrdering(Event.DEFAULT_PHASE, LATE_SCREEN_INIT_PHASE);
    }

    private ClientEventsCompat() { }

    public static void onScreenInit(ScreenEvents.AfterInit listener) {
        ScreenEvents.AFTER_INIT.register(LATE_SCREEN_INIT_PHASE, listener);
    }

    @FunctionalInterface
    public interface AfterExtract {
        void afterExtract(Screen screen, UiGraphics graphics, int mouseX, int mouseY, float delta);
    }

    public static void onAfterExtract(Screen screen, AfterExtract listener) {
        ScreenEvents.afterRender(screen).register((ignored, graphics, mouseX, mouseY, delta) ->
                listener.afterExtract(ignored, new UiGraphics(graphics), mouseX, mouseY, delta));
    }

    public static void registerRunHud(CompatId id, Consumer<UiGraphics> renderer) {
        HudElementRegistry.attachElementBefore(VanillaHudElements.CHAT, id.unwrap(), (graphics, tracker) -> renderer.accept(new UiGraphics(graphics)));
    }
}
