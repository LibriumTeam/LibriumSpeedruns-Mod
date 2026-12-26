package com.libriumteam.speedruns_mod.client.compat;

import com.libriumteam.speedruns_mod.RealtimeWebSocketTransport;
import com.neovisionaries.ws.client.OpeningHandshakeException;
import com.neovisionaries.ws.client.WebSocket;
import com.neovisionaries.ws.client.WebSocketAdapter;
import com.neovisionaries.ws.client.WebSocketException;
import com.neovisionaries.ws.client.WebSocketFactory;
import com.neovisionaries.ws.client.WebSocketFrame;
import java.io.IOException;
import java.net.URI;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Java 8 WebSocket bridge backed by nv-websocket-client 2.14.
 *
 * <p>Uses the platform default trust store and hostname verification (never disabled), sends the
 * bearer token as an upgrade header, and preserves explicit handshake HTTP status (for example
 * 404 -> MANUAL_SYNC) plus close codes needed by the shared realtime state machine.</p>
 */
public final class NvWebSocketTransport implements RealtimeWebSocketTransport {
    @Override
    public void connect(URI uri, String bearerToken, int connectTimeoutMillis, Listener listener) {
        Thread thread = new Thread(() -> connectBlocking(uri, bearerToken, connectTimeoutMillis, listener),
                "librium-realtime-connect");
        thread.setDaemon(true);
        thread.start();
    }

    private static void connectBlocking(URI uri, String bearerToken, int connectTimeoutMillis, Listener listener) {
        int handshakeTimeoutMillis = Math.max(1, connectTimeoutMillis);
        WebSocketFactory factory = new WebSocketFactory()
                .setConnectionTimeout(handshakeTimeoutMillis)
                // nv applies the socket read timeout to the opening handshake too; bound the
                // silent peer wait by the same timeout and clear it after a successful upgrade.
                .setSocketTimeout(handshakeTimeoutMillis)
                .setVerifyHostname(true);
        // Deliberately keep the default SSLSocketFactory/SSLContext: standard system trust and
        // hostname verification remain enabled.
        final AtomicBoolean terminal = new AtomicBoolean();
        final SocketImpl[] socketRef = new SocketImpl[1];
        try {
            WebSocket webSocket = factory.createSocket(uri);
            if (bearerToken != null) webSocket.addHeader("Authorization", "Bearer " + bearerToken);
            webSocket.addListener(new WebSocketAdapter() {
                @Override public void onConnected(WebSocket websocket, Map<String, List<String>> headers) {
                    if (terminal.get()) return;
                    try {
                        java.net.Socket raw = websocket.getSocket();
                        if (raw != null) raw.setSoTimeout(0);
                    } catch (java.io.IOException ignored) {
                        // The accepted socket is already connected; keep standard blocking reads.
                    }
                    socketRef[0] = new SocketImpl(websocket, listener);
                    listener.onOpen(socketRef[0]);
                }

                @Override public void onTextMessage(WebSocket websocket, String text) {
                    if (!terminal.get()) listener.onText(text);
                }

                @Override public void onBinaryMessage(WebSocket websocket, byte[] binary) {
                    if (!terminal.get() && socketRef[0] != null) listener.onBinary(socketRef[0]);
                }

                @Override public void onDisconnected(WebSocket websocket, WebSocketFrame serverCloseFrame,
                                                     WebSocketFrame clientCloseFrame, boolean closedByServer) {
                    if (terminal.get()) return;
                    if (socketRef[0] == null) {
                        if (terminal.compareAndSet(false, true)) {
                            listener.onError(new IOException("WebSocket closed before opening"));
                        }
                        return;
                    }
                    int code = 1006;
                    String reason = "";
                    WebSocketFrame frame = serverCloseFrame != null ? serverCloseFrame : clientCloseFrame;
                    if (frame != null) {
                        int closeCode = frame.getCloseCode();
                        if (closeCode > 0) code = closeCode;
                        if (frame.getCloseReason() != null) reason = frame.getCloseReason();
                    }
                    if (terminal.compareAndSet(false, true)) listener.onClose(code, reason);
                }

                @Override public void onConnectError(WebSocket websocket, WebSocketException cause) {
                    if (terminal.compareAndSet(false, true)) listener.onError(mapError(cause));
                }

                @Override public void onError(WebSocket websocket, WebSocketException cause) {
                    if (terminal.compareAndSet(false, true)) listener.onError(mapError(cause));
                }

                @Override public void onSendError(WebSocket websocket, WebSocketException cause, WebSocketFrame frame) {
                    if (terminal.compareAndSet(false, true)) listener.onError(mapError(cause));
                }

                @Override public void onUnexpectedError(WebSocket websocket, WebSocketException cause) {
                    if (terminal.compareAndSet(false, true)) listener.onError(mapError(cause));
                }
            });
            webSocket.connect();
        } catch (OpeningHandshakeException handshake) {
            if (terminal.compareAndSet(false, true)) listener.onError(mapHandshake(handshake));
        } catch (Throwable failure) {
            if (terminal.compareAndSet(false, true)) listener.onError(failure);
        }
    }

    private static Throwable mapError(Throwable failure) {
        if (failure instanceof OpeningHandshakeException handshake) return mapHandshake(handshake);
        return failure;
    }

    private static RealtimeWebSocketTransport.HandshakeException mapHandshake(OpeningHandshakeException handshake) {
        int status = handshake.getStatusLine() == null ? 0 : handshake.getStatusLine().getStatusCode();
        return new RealtimeWebSocketTransport.HandshakeException(status,
                "WebSocket handshake rejected: HTTP " + status);
    }

    private static final class SocketImpl implements RealtimeWebSocketTransport.Socket {
        private final WebSocket webSocket;
        private final Listener listener;

        private SocketImpl(WebSocket webSocket, Listener listener) {
            this.webSocket = webSocket;
            this.listener = listener;
        }

        @Override public void sendText(String payload) {
            if (!isOutputOpen()) return;
            try {
                synchronized (this) {
                    webSocket.sendText(payload);
                }
            } catch (RuntimeException failure) {
                listener.onError(failure);
            }
        }

        @Override public void sendClose(int statusCode, String reason) {
            try {
                if (webSocket.isOpen()) webSocket.sendClose(statusCode, reason == null ? "" : reason);
            } catch (RuntimeException ignored) { }
        }

        @Override public void abort() {
            try {
                java.net.Socket raw = webSocket.getSocket();
                if (raw != null) raw.close();
            } catch (Exception ignored) { }
            try { webSocket.disconnect(); } catch (RuntimeException ignored) { }
        }

        @Override public boolean isOutputOpen() {
            return webSocket.isOpen();
        }
    }
}
