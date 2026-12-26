package com.libriumteam.speedruns_mod;

import java.net.URI;
import java.nio.file.Path;

/**
 * Narrow seam between the shared client service and the loader/Minecraft version.
 * It owns only environment access and OS/world side effects; authorization, run state,
 * REST/WebSocket contracts and persistence stay in the shared service owners.
 */
public final class LibriumPlatform {
    public interface Adapter {
        Path configDir();
        void executeOnClientThread(Runnable task);
        void openUri(URI uri) throws Exception;
        void onAuthenticated();
        void onLoggedOut();
        String modVersion(String id);
        RealtimeWebSocketTransport createRealtimeTransport();
        RealtimeUiPolicy.ScreenContext realtimeScreenContext();
        void openRealtimeRunCard();
        void notifyRealtimeAssignment(String text);
        default String minecraftVersion() { return modVersion("minecraft"); }
        default String clientItemId(String targetId, String catalogVersion) {
            return TargetIdentity.clientItemId(targetId, catalogVersion);
        }
    }

    private static volatile Adapter installed;

    private LibriumPlatform() { }

    public static void install(Adapter adapter) {
        if (adapter == null) throw new IllegalArgumentException("adapter");
        installed = adapter;
    }

    public static Adapter require() {
        Adapter adapter = installed;
        if (adapter == null) throw new IllegalStateException("Librium client platform is not installed");
        return adapter;
    }
}
