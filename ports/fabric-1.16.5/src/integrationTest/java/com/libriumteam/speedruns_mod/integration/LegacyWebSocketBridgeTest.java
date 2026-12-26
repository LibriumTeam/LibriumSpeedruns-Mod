package com.libriumteam.speedruns_mod.integration;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.libriumteam.speedruns_mod.RealtimeWebSocketTransport;
import com.libriumteam.speedruns_mod.client.compat.NvWebSocketTransport;
import io.netty.bootstrap.ServerBootstrap;
import io.netty.channel.Channel;
import io.netty.channel.ChannelHandlerContext;
import io.netty.channel.ChannelInitializer;
import io.netty.channel.EventLoopGroup;
import io.netty.channel.SimpleChannelInboundHandler;
import io.netty.channel.nio.NioEventLoopGroup;
import io.netty.channel.socket.SocketChannel;
import io.netty.channel.socket.nio.NioServerSocketChannel;
import io.netty.handler.codec.http.HttpObjectAggregator;
import io.netty.handler.codec.http.HttpServerCodec;
import io.netty.handler.codec.http.websocketx.TextWebSocketFrame;
import io.netty.handler.codec.http.websocketx.WebSocketFrame;
import io.netty.handler.codec.http.websocketx.WebSocketServerProtocolHandler;
import java.io.InputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/** Java 8 directed checks for the nv-websocket-client realtime bridge handshake and idle behavior. */
class LegacyWebSocketBridgeTest {
    @Test @Tag("WS-BRIDGE")
    @DisplayName("WS-BRIDGE silent upgrade peer times out once within the configured connect timeout")
    void silentUpgradePeerTimesOutOnce() throws Exception {
        ServerSocket listener = new ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"));
        CountDownLatch requestSeen = new CountDownLatch(1);
        CountDownLatch releasePeer = new CountDownLatch(1);
        AtomicReference<String> requestHeaders = new AtomicReference<>("");
        AtomicReference<Throwable> peerFailure = new AtomicReference<>();
        Thread peer = new Thread(() -> {
            try (Socket client = listener.accept()) {
                InputStream input = client.getInputStream();
                StringBuilder headers = new StringBuilder();
                int value;
                while ((value = input.read()) != -1) {
                    headers.append((char) value);
                    int length = headers.length();
                    if (length >= 4 && "\r\n\r\n".equals(headers.substring(length - 4))) break;
                }
                requestHeaders.set(headers.toString());
                requestSeen.countDown();
                releasePeer.await(5, TimeUnit.SECONDS);
            } catch (Exception failure) {
                peerFailure.set(failure);
            }
        }, "silent-upgrade-peer");
        peer.setDaemon(true);
        peer.start();

        int timeoutMillis = 250;
        CountDownLatch errorLatch = new CountDownLatch(1);
        AtomicInteger errors = new AtomicInteger();
        AtomicInteger opens = new AtomicInteger();
        AtomicInteger closes = new AtomicInteger();
        AtomicReference<Throwable> error = new AtomicReference<>();
        long started = System.nanoTime();
        try {
            new NvWebSocketTransport().connect(URI.create("ws://127.0.0.1:" + listener.getLocalPort() + "/realtime"),
                    "bridge-test-token", timeoutMillis, new RealtimeWebSocketTransport.Listener() {
                        @Override public void onOpen(RealtimeWebSocketTransport.Socket socket) { opens.incrementAndGet(); }
                        @Override public void onText(String message) { }
                        @Override public void onBinary(RealtimeWebSocketTransport.Socket socket) { }
                        @Override public void onClose(int statusCode, String reason) { closes.incrementAndGet(); }
                        @Override public void onError(Throwable failure) {
                            errors.incrementAndGet();
                            error.set(failure);
                            errorLatch.countDown();
                        }
                    });
            assertTrue(requestSeen.await(3, TimeUnit.SECONDS), "local peer did not receive the upgrade request");
            assertTrue(requestHeaders.get().toLowerCase(java.util.Locale.ROOT).contains("authorization: bearer bridge-test-token"),
                    "bearer header was not sent during the upgrade");
            assertTrue(errorLatch.await(2, TimeUnit.SECONDS), "silent peer did not trigger a bounded handshake error");
            long elapsedMillis = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started);
            assertNotNull(error.get());
            assertTrue(elapsedMillis >= timeoutMillis / 2 && elapsedMillis < 2_000,
                    "handshake timeout was not bounded by the configured timeout: " + elapsedMillis + " ms");
            Thread.sleep(350);
            assertEquals(1, errors.get(), "silent handshake must report exactly one error");
            assertEquals(0, opens.get(), "silent peer must not open a connection");
            assertEquals(0, closes.get(), "silent peer must not emit a close before open");
            assertEquals(null, peerFailure.get(), "local peer failed: " + peerFailure.get());
        } finally {
            releasePeer.countDown();
            try { listener.close(); } catch (Exception ignored) { }
            peer.join(2_000);
        }
    }

    @Test @Tag("WS-BRIDGE")
    @DisplayName("WS-BRIDGE successful upgrade clears the read timeout so long idle keeps the connection")
    void idleConnectionSurvivesHandshakeTimeout() throws Exception {
        EventLoopGroup boss = new NioEventLoopGroup(1, (java.util.concurrent.ThreadFactory) runnable -> daemon(runnable, "ws-bridge-boss"));
        EventLoopGroup workers = new NioEventLoopGroup(1, (java.util.concurrent.ThreadFactory) runnable -> daemon(runnable, "ws-bridge-worker"));
        Channel serverChannel = null;
        RealtimeWebSocketTransport.Socket clientSocket = null;
        try {
            serverChannel = new ServerBootstrap()
                    .group(boss, workers)
                    .channel(NioServerSocketChannel.class)
                    .childHandler(new ChannelInitializer<SocketChannel>() {
                        @Override protected void initChannel(SocketChannel channel) {
                            channel.pipeline()
                                    .addLast(new HttpServerCodec())
                                    .addLast(new HttpObjectAggregator(65_536))
                                    .addLast(new WebSocketServerProtocolHandler("/realtime", null, false, 65_536))
                                    .addLast(new SimpleChannelInboundHandler<WebSocketFrame>() {
                                        @Override protected void channelRead0(ChannelHandlerContext context, WebSocketFrame frame) {
                                            if (frame instanceof TextWebSocketFrame text) {
                                                context.writeAndFlush(new TextWebSocketFrame("ack:" + text.text()));
                                            }
                                        }
                                    });
                        }
                    })
                    .bind(new InetSocketAddress("127.0.0.1", 0)).sync().channel();
            int port = ((InetSocketAddress) serverChannel.localAddress()).getPort();

            CountDownLatch openLatch = new CountDownLatch(1);
            CountDownLatch textLatch = new CountDownLatch(1);
            AtomicReference<String> reply = new AtomicReference<>("");
            AtomicInteger errors = new AtomicInteger();
            AtomicInteger closes = new AtomicInteger();
            AtomicReference<Throwable> error = new AtomicReference<>();
            AtomicReference<RealtimeWebSocketTransport.Socket> socketRef = new AtomicReference<>();
            new NvWebSocketTransport().connect(URI.create("ws://127.0.0.1:" + port + "/realtime"),
                    "bridge-test-token", 250, new RealtimeWebSocketTransport.Listener() {
                        @Override public void onOpen(RealtimeWebSocketTransport.Socket socket) {
                            socketRef.set(socket);
                            openLatch.countDown();
                        }
                        @Override public void onText(String message) {
                            reply.set(message);
                            textLatch.countDown();
                        }
                        @Override public void onBinary(RealtimeWebSocketTransport.Socket socket) { }
                        @Override public void onClose(int statusCode, String reason) { closes.incrementAndGet(); }
                        @Override public void onError(Throwable failure) {
                            errors.incrementAndGet();
                            error.set(failure);
                        }
                    });
            assertTrue(openLatch.await(3, TimeUnit.SECONDS), "WebSocket upgrade did not open");
            clientSocket = socketRef.get();
            assertNotNull(clientSocket);
            Thread.sleep(700);
            assertEquals(0, errors.get(), "idle open connection received an error: " + error.get());
            assertEquals(0, closes.get(), "idle open connection was closed");
            assertTrue(clientSocket.isOutputOpen(), "idle open connection is no longer open");
            clientSocket.sendText("idle-ok");
            assertTrue(textLatch.await(3, TimeUnit.SECONDS), "idle connection did not exchange a text frame");
            assertEquals("ack:idle-ok", reply.get());
            assertEquals(0, errors.get(), "idle exchange reported an error: " + error.get());
            assertFalse(closes.get() > 0, "idle exchange closed the connection");
        } finally {
            if (clientSocket != null) clientSocket.abort();
            if (serverChannel != null) serverChannel.close().awaitUninterruptibly(2, TimeUnit.SECONDS);
            boss.shutdownGracefully(0L, 500L, TimeUnit.MILLISECONDS).awaitUninterruptibly(2, TimeUnit.SECONDS);
            workers.shutdownGracefully(0L, 500L, TimeUnit.MILLISECONDS).awaitUninterruptibly(2, TimeUnit.SECONDS);
        }
    }

    private static Thread daemon(Runnable runnable, String name) {
        Thread thread = new Thread(runnable, name);
        thread.setDaemon(true);
        return thread;
    }
}
