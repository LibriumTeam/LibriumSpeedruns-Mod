package com.libriumteam.speedruns_mod.client;

import com.libriumteam.speedruns_mod.LibriumPlatform;
import com.libriumteam.speedruns_mod.RealtimeUiPolicy;
import com.libriumteam.speedruns_mod.RealtimeWebSocketTransport;
import com.libriumteam.speedruns_mod.client.compat.ClientCompat;
import com.libriumteam.speedruns_mod.client.compat.RealtimeTransportCompat;
import java.net.URI;
import java.nio.file.Path;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.TitleScreen;

/** Fabric Loader/Minecraft adapter for the shared client platform seam. */
public final class FabricClientPlatform implements LibriumPlatform.Adapter {
    @Override public Path configDir() {
        return FabricLoader.getInstance().getConfigDir();
    }

    @Override public void executeOnClientThread(Runnable task) {
        Minecraft.getInstance().execute(task);
    }

    @Override public void openUri(URI uri) throws Exception {
        ClientCompat.openUri(uri);
    }

    @Override public void onAuthenticated() {
        LibriumRealtime.INSTANCE.onAuthenticated();
    }

    @Override public void onLoggedOut() {
        LibriumRealtime.INSTANCE.onLoggedOut();
    }

    @Override public String modVersion(String id) {
        return FabricLoader.getInstance().getModContainer(id)
                .map(container -> container.getMetadata().getVersion().getFriendlyString())
                .orElse("unknown");
    }

    @Override public RealtimeWebSocketTransport createRealtimeTransport() {
        return RealtimeTransportCompat.create();
    }

    @Override public RealtimeUiPolicy.ScreenContext realtimeScreenContext() {
        Screen screen = ClientCompat.screen(Minecraft.getInstance());
        if (screen == null) return RealtimeUiPolicy.ScreenContext.GAMEPLAY;
        if (screen instanceof TitleScreen) return RealtimeUiPolicy.ScreenContext.TITLE;
        if (screen instanceof RunScreen) return RealtimeUiPolicy.ScreenContext.RUN_SCREEN;
        if (screen instanceof LibriumScreen) return RealtimeUiPolicy.ScreenContext.LIBRIUM_MENU;
        return RealtimeUiPolicy.ScreenContext.OTHER;
    }

    @Override public void openRealtimeRunCard() {
        Minecraft client = Minecraft.getInstance();
        Screen parent = ClientCompat.screen(client);
        if (!(parent instanceof RunScreen)) ClientCompat.setScreen(client, new RunScreen(parent));
    }

    @Override public void notifyRealtimeAssignment(String text) {
        Minecraft client = Minecraft.getInstance();
        UiSound.play(client.getSoundManager(), ClientCompat.noticeSound(), 0.65F);
    }
}
