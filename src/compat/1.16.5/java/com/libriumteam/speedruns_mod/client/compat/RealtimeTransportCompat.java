package com.libriumteam.speedruns_mod.client.compat;

import com.libriumteam.speedruns_mod.RealtimeWebSocketTransport;

/** Minecraft 1.16.5 / Java 8 nv-websocket-client transport adapter. */
public final class RealtimeTransportCompat {
    private RealtimeTransportCompat() { }

    public static RealtimeWebSocketTransport create() {
        return new NvWebSocketTransport();
    }
}
