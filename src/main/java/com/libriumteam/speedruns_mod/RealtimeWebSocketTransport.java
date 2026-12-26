package com.libriumteam.speedruns_mod;

import java.io.IOException;
import java.net.URI;

/**
 * Version-neutral WebSocket transport seam used by {@code LibriumRealtime}.
 *
 * <p>The bridge owns only socket lifecycle and message framing. Realtime states, bearer
 * credentials, reconnect backoff, event deduplication and command acknowledgements stay in the
 * shared client state machine.</p>
 */
public interface RealtimeWebSocketTransport {
    void connect(URI uri, String bearerToken, int connectTimeoutMillis, Listener listener);

    interface Listener {
        void onOpen(Socket socket);
        void onText(String message);
        void onBinary(Socket socket);
        void onClose(int statusCode, String reason);
        void onError(Throwable error);
    }

    interface Socket {
        void sendText(String payload);
        void sendClose(int statusCode, String reason);
        void abort();
        boolean isOutputOpen();
    }

    /** Opening handshake rejected with an explicit HTTP response status. */
    final class HandshakeException extends IOException {
        private final int statusCode;

        public HandshakeException(int statusCode, String message) {
            super(message);
            this.statusCode = statusCode;
        }

        public int statusCode() { return statusCode; }
    }
}
