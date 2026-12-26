package com.libriumteam.speedruns_mod.client.transport;

import com.libriumteam.speedruns_mod.RealtimeWebSocketTransport;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.WebSocket;
import java.net.http.WebSocketHandshakeException;
import java.time.Duration;
import java.util.concurrent.CompletionStage;

/** Java 11+ JDK WebSocket implementation of the shared realtime bridge. */
public final class JdkWebSocketTransport implements RealtimeWebSocketTransport {
    private final HttpClient http = HttpClient.newBuilder()
            .version(HttpClient.Version.HTTP_1_1)
            .connectTimeout(Duration.ofSeconds(10))
            .build();

    @Override
    public void connect(URI uri, String bearerToken, int connectTimeoutMillis, Listener listener) {
        if (Thread.currentThread().isInterrupted()) {
            listener.onError(new IOException("WebSocket connect interrupted"));
            return;
        }
        WebSocket.Builder builder = http.newWebSocketBuilder()
                .connectTimeout(Duration.ofMillis(Math.max(1, connectTimeoutMillis)));
        if (bearerToken != null) builder.header("Authorization", "Bearer " + bearerToken);
        builder.buildAsync(uri, new Adapter(listener)).whenComplete((socket, failure) -> {
            if (failure != null) listener.onError(handshakeFailure(failure));
        });
    }

    private static Throwable handshakeFailure(Throwable failure) {
        Throwable cause = failure;
        while (cause != null && !(cause instanceof WebSocketHandshakeException) && cause.getCause() != null) {
            cause = cause.getCause();
        }
        if (cause instanceof WebSocketHandshakeException handshake) {
            int status = handshake.getResponse() == null ? 0 : handshake.getResponse().statusCode();
            return new RealtimeWebSocketTransport.HandshakeException(status, "WebSocket handshake rejected: HTTP " + status);
        }
        return failure;
    }

    private static final class Adapter implements WebSocket.Listener {
        private final Listener listener;
        private final StringBuilder fragments = new StringBuilder();
        private SocketImpl socket;
        private boolean opened;

        private Adapter(Listener listener) { this.listener = listener; }

        @Override public void onOpen(WebSocket webSocket) {
            socket = new SocketImpl(webSocket, listener);
            opened = true;
            listener.onOpen(socket);
            webSocket.request(1);
        }

        @Override public CompletionStage<?> onText(WebSocket webSocket, CharSequence data, boolean last) {
            fragments.append(data);
            if (last) {
                String message = fragments.toString();
                fragments.setLength(0);
                listener.onText(message);
            }
            webSocket.request(1);
            return null;
        }

        @Override public CompletionStage<?> onBinary(WebSocket webSocket, java.nio.ByteBuffer data, boolean last) {
            if (socket != null) listener.onBinary(socket);
            else webSocket.sendClose(1003, "text only");
            return null;
        }

        @Override public CompletionStage<?> onClose(WebSocket webSocket, int statusCode, String reason) {
            if (opened) listener.onClose(statusCode, reason);
            return null;
        }

        @Override public void onError(WebSocket webSocket, Throwable error) {
            if (opened) listener.onError(error);
        }
    }

    private static final class SocketImpl implements RealtimeWebSocketTransport.Socket {
        private final WebSocket webSocket;
        private final Listener listener;

        private SocketImpl(WebSocket webSocket, Listener listener) {
            this.webSocket = webSocket;
            this.listener = listener;
        }

        @Override public void sendText(String payload) {
            try {
                webSocket.sendText(payload, true).whenComplete((ignored, failure) -> {
                    if (failure != null) listener.onError(failure);
                });
            } catch (RuntimeException failure) {
                listener.onError(failure);
            }
        }

        @Override public void sendClose(int statusCode, String reason) {
            try {
                webSocket.sendClose(statusCode, reason == null ? "" : reason);
            } catch (RuntimeException ignored) { }
        }

        @Override public void abort() {
            try { webSocket.abort(); } catch (RuntimeException ignored) { }
        }

        @Override public boolean isOutputOpen() {
            return !webSocket.isOutputClosed();
        }
    }
}
