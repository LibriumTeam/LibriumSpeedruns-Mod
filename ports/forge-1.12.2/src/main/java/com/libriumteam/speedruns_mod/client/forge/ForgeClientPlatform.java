package com.libriumteam.speedruns_mod.client.forge;

import com.libriumteam.speedruns_mod.LibriumPlatform;
import com.libriumteam.speedruns_mod.LibriumVersion;
import com.libriumteam.speedruns_mod.RealtimeUiPolicy;
import com.libriumteam.speedruns_mod.RealtimeWebSocketTransport;
import com.libriumteam.speedruns_mod.client.LibriumRealtime;
import com.libriumteam.speedruns_mod.client.compat.NvWebSocketTransport;
import java.awt.Desktop;
import java.net.URI;
import java.nio.file.Path;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiMainMenu;
import net.minecraft.client.gui.GuiScreen;
import net.minecraft.init.SoundEvents;
import net.minecraftforge.common.ForgeVersion;
import net.minecraftforge.fml.common.Loader;

/** Forge 1.12.2 client adapter for the shared service/realtime platform seam. */
public final class ForgeClientPlatform implements LibriumPlatform.Adapter {
    private final Path configDir;

    public ForgeClientPlatform(Path configDir) {
        this.configDir = configDir;
    }

    @Override public Path configDir() {
        return configDir;
    }

    @Override public void executeOnClientThread(Runnable task) {
        Minecraft client = Minecraft.getMinecraft();
        if (client == null) return;
        if (client.isCallingFromMinecraftThread()) {
            task.run();
        } else {
            client.addScheduledTask(task);
        }
    }

    @Override public void openUri(URI uri) throws Exception {
        if (Desktop.isDesktopSupported() && Desktop.getDesktop().isSupported(Desktop.Action.BROWSE)) {
            Desktop.getDesktop().browse(uri);
            return;
        }
        throw new IllegalStateException("Desktop browsing is unavailable");
    }

    @Override public void onAuthenticated() {
        LibriumRealtime.INSTANCE.onAuthenticated();
    }

    @Override public void onLoggedOut() {
        LibriumRealtime.INSTANCE.onLoggedOut();
    }

    @Override public String modVersion(String id) {
        if ("minecraft".equals(id)) return Loader.MC_VERSION;
        if ("forge".equals(id)) return ForgeVersion.getVersion();
        if ("speedruns-mod".equals(id)) return LibriumVersion.VERSION;
        return "unknown";
    }

    @Override public RealtimeWebSocketTransport createRealtimeTransport() {
        return new NvWebSocketTransport();
    }

    @Override public RealtimeUiPolicy.ScreenContext realtimeScreenContext() {
        Minecraft client = Minecraft.getMinecraft();
        GuiScreen screen = client == null ? null : client.currentScreen;
        if (screen == null) return RealtimeUiPolicy.ScreenContext.GAMEPLAY;
        if (screen instanceof GuiMainMenu) return RealtimeUiPolicy.ScreenContext.TITLE;
        if (screen instanceof ForgeRunScreen) return RealtimeUiPolicy.ScreenContext.RUN_SCREEN;
        if (screen instanceof ForgeLibriumScreen) return RealtimeUiPolicy.ScreenContext.LIBRIUM_MENU;
        return RealtimeUiPolicy.ScreenContext.OTHER;
    }

    @Override public void openRealtimeRunCard() {
        Minecraft client = Minecraft.getMinecraft();
        if (client == null) return;
        GuiScreen parent = client.currentScreen;
        if (!(parent instanceof ForgeRunScreen)) client.displayGuiScreen(new ForgeRunScreen(parent));
    }

    @Override public void notifyRealtimeAssignment(String text) {
        Minecraft client = Minecraft.getMinecraft();
        if (client != null && client.player != null) {
            client.player.playSound(SoundEvents.BLOCK_NOTE_PLING, 0.65F, 1.0F);
        }
    }

    @Override public String clientItemId(String targetId, String catalogVersion) {
        // Minecraft 1.12.2 uses the pre-flattening item registry directly: minecraft:grass is the
        // real local item id, so the shared modern-client legacy alias must not be applied here.
        return targetId == null ? "" : targetId;
    }
}
