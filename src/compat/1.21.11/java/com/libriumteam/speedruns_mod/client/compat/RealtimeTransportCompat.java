package com.libriumteam.speedruns_mod.client.compat;

import com.libriumteam.speedruns_mod.RealtimeWebSocketTransport;
import com.libriumteam.speedruns_mod.client.transport.JdkWebSocketTransport;

/** Minecraft 1.21.11 JDK WebSocket transport adapter. */
public final class RealtimeTransportCompat {
    private RealtimeTransportCompat() { }

    public static RealtimeWebSocketTransport create() {
        return new JdkWebSocketTransport();
    }
}
