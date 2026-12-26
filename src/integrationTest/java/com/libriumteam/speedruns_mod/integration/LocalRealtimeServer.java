package com.libriumteam.speedruns_mod.integration;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import io.netty.bootstrap.ServerBootstrap;
import io.netty.buffer.Unpooled;
import io.netty.channel.Channel;
import io.netty.channel.ChannelFuture;
import io.netty.channel.ChannelFutureListener;
import io.netty.channel.ChannelHandlerContext;
import io.netty.channel.ChannelId;
import io.netty.channel.ChannelInitializer;
import io.netty.channel.ChannelOption;
import io.netty.channel.EventLoopGroup;
import io.netty.channel.SimpleChannelInboundHandler;
import io.netty.channel.nio.NioEventLoopGroup;
import io.netty.channel.socket.SocketChannel;
import io.netty.channel.socket.nio.NioServerSocketChannel;
import io.netty.handler.codec.http.DefaultFullHttpResponse;
import io.netty.handler.codec.http.FullHttpRequest;
import io.netty.handler.codec.http.FullHttpResponse;
import io.netty.handler.codec.http.HttpHeaderNames;
import io.netty.handler.codec.http.HttpHeaderValues;
import io.netty.handler.codec.http.HttpObjectAggregator;
import io.netty.handler.codec.http.HttpRequest;
import io.netty.handler.codec.http.HttpResponseStatus;
import io.netty.handler.codec.http.HttpServerCodec;
import io.netty.handler.codec.http.HttpVersion;
import io.netty.handler.codec.http.websocketx.CloseWebSocketFrame;
import io.netty.handler.codec.http.websocketx.TextWebSocketFrame;
import io.netty.handler.codec.http.websocketx.WebSocketFrame;
import io.netty.handler.codec.http.websocketx.WebSocketFrameAggregator;
import io.netty.handler.codec.http.websocketx.WebSocketServerProtocolHandler;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpResponse;
import java.util.concurrent.ThreadFactory;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Test-only loopback frontend for real Minecraft client WebSocket checks.
 * Normal HTTP requests are proxied unchanged to the ephemeral HTTP fixture; /speedruns/realtime
 * is handled by Netty's standard WebSocketServerProtocolHandler (no custom handshake or framing).
 * It records only safe audit counters and metadata, never access/refresh tokens.
 */
public final class LocalRealtimeServer implements AutoCloseable {
    public static final String WEBSOCKET_PATH = "/speedruns/realtime";
    private static final int MAX_FRAME_BYTES = 65_536;
    private static final int MAX_HTTP_BYTES = 1_048_576;

    public record UpgradeAttempt(int number, String path, boolean queryPresent, boolean authorizationHeaderPresent,
                                 boolean authorized, boolean tokenInUrl) {}
    public record Hello(int connectionId, JsonObject envelope) {
        public JsonObject data() {
            JsonElement data = envelope.get("data");
            return data != null && data.isJsonObject() ? data.getAsJsonObject() : new JsonObject();
        }
    }
    public record ClientAck(int connectionId, JsonObject envelope) {
        public JsonObject data() {
            JsonElement data = envelope.get("data");
            return data != null && data.isJsonObject() ? data.getAsJsonObject() : new JsonObject();
        }
    }
    public record SentEvent(int connectionId, String type, String eventId, String raw, boolean duplicate) {}
    public record CloseSent(int connectionId, int code, String reason) {}

    private final LocalLibriumBackend backend;
    private final int frontendPort;
    private final EventLoopGroup bossGroup;
    private final EventLoopGroup workerGroup;
    private final Channel serverChannel;
    private final HttpClient proxyClient;
    private final Object lock = new Object();
    private final List<UpgradeAttempt> upgrades = new ArrayList<>();
    private final List<Connection> connections = new ArrayList<>();
    private final Map<ChannelId, Connection> byChannel = new HashMap<>();
    private final List<Hello> hellos = new ArrayList<>();
    private final List<ClientAck> acks = new ArrayList<>();
    private final List<SentEvent> sentEvents = new ArrayList<>();
    private final List<CloseSent> closesSent = new ArrayList<>();
    private final AtomicInteger nextAttempt = new AtomicInteger();
    private int abortedConnections;
    private int invalidClientFrames;
    private int otherClientFrames;
    private Connection current;

    private static final class Connection {
        final int id;
        final UpgradeAttempt attempt;
        final Channel channel;
        volatile boolean active = true;
        Connection(int id, UpgradeAttempt attempt, Channel channel) {
            this.id = id;
            this.attempt = attempt;
            this.channel = channel;
        }
    }

    public LocalRealtimeServer(int frontendPort, LocalLibriumBackend backend) {
        this.frontendPort = frontendPort;
        this.backend = backend;
        ThreadFactory bossFactory = runnable -> daemon(runnable, "librium-ws-boss");
        ThreadFactory workerFactory = runnable -> daemon(runnable, "librium-ws-io");
        this.bossGroup = new NioEventLoopGroup(1, bossFactory);
        this.workerGroup = new NioEventLoopGroup(2, workerFactory);
        this.proxyClient = HttpClient.newBuilder()
                .version(HttpClient.Version.HTTP_1_1)
                .connectTimeout(Duration.ofSeconds(5))
                .build();
        Channel bound = null;
        Throwable lastFailure = null;
        for (int attempt = 0; attempt < 25 && bound == null; attempt++) {
            try {
                ServerBootstrap bootstrap = new ServerBootstrap()
                        .group(bossGroup, workerGroup)
                        .channel(NioServerSocketChannel.class)
                        .option(ChannelOption.SO_REUSEADDR, true)
                        .childHandler(new ChannelInitializer<SocketChannel>() {
                            @Override protected void initChannel(SocketChannel channel) {
                                channel.pipeline()
                                        .addLast("http-codec", new HttpServerCodec())
                                        .addLast("http-aggregator", new HttpObjectAggregator(MAX_HTTP_BYTES))
                                        .addLast("frontend", new FrontendHandler())
                                        .addLast("ws-protocol", new WebSocketServerProtocolHandler(WEBSOCKET_PATH, null, false, MAX_FRAME_BYTES))
                                        .addLast("ws-aggregator", new WebSocketFrameAggregator(MAX_FRAME_BYTES))
                                        .addLast("ws-frames", new FrameHandler());
                            }
                        });
                ChannelFuture future = bootstrap.bind(new InetSocketAddress("127.0.0.1", frontendPort)).sync();
                bound = future.channel();
            } catch (Exception failure) {
                lastFailure = failure;
                try { Thread.sleep(40L); } catch (InterruptedException interrupted) { Thread.currentThread().interrupt(); break; }
            }
        }
        if (bound == null) {
            shutdownGroups();
            throw new IllegalStateException("Cannot bind loopback realtime frontend on 127.0.0.1:" + frontendPort, lastFailure);
        }
        this.serverChannel = bound;
    }

    private static Thread daemon(Runnable runnable, String name) {
        Thread thread = new Thread(runnable, name);
        thread.setDaemon(true);
        return thread;
    }

    public int frontendPort() { return frontendPort; }

    public synchronized int upgradeAttempts() { synchronized (lock) { return upgrades.size(); } }
    public synchronized UpgradeAttempt lastUpgradeAttempt() {
        synchronized (lock) { return upgrades.isEmpty() ? null : upgrades.get(upgrades.size() - 1); }
    }
    public synchronized List<UpgradeAttempt> upgradeAttemptList() {
        synchronized (lock) { return List.copyOf(upgrades); }
    }
    public synchronized boolean allUpgradeAttemptsAuthorized() {
        synchronized (lock) { return upgrades.stream().allMatch(UpgradeAttempt::authorized); }
    }
    public synchronized int connectionCount() { synchronized (lock) { return connections.size(); } }
    public synchronized int currentConnectionId() {
        synchronized (lock) { return current == null ? 0 : current.id; }
    }
    public synchronized boolean currentConnectionActive() {
        Connection active;
        synchronized (lock) { active = current; }
        return active != null && active.active && active.channel.isActive();
    }
    public synchronized int helloCount() { synchronized (lock) { return hellos.size(); } }
    public synchronized List<Hello> helloList() { synchronized (lock) { return List.copyOf(hellos); } }
    public synchronized List<ClientAck> ackList() { synchronized (lock) { return List.copyOf(acks); } }
    public synchronized List<SentEvent> sentEventList() { synchronized (lock) { return List.copyOf(sentEvents); } }
    public synchronized List<CloseSent> closeList() { synchronized (lock) { return List.copyOf(closesSent); } }
    public synchronized int abortedCount() { synchronized (lock) { return abortedConnections; } }

    public synchronized long sentEventCount(String type) {
        synchronized (lock) {
            return sentEvents.stream().filter(event -> event.type().equals(type)).count();
        }
    }
    public synchronized long ackCount() {
        synchronized (lock) { return acks.size(); }
    }

    public SentEvent sendEvent(String type, JsonObject data) {
        JsonObject payload = data == null ? new JsonObject() : data.deepCopy();
        JsonObject envelope = new JsonObject();
        envelope.addProperty("v", 1);
        envelope.addProperty("type", type);
        String eventId = UUID.randomUUID().toString();
        envelope.addProperty("eventId", eventId);
        envelope.addProperty("ts", Instant.now().toString());
        envelope.add("data", payload);
        String raw = envelope.toString();
        return sendRaw(raw, type, eventId, false);
    }

    /** Re-sends the exact same bytes, including the same eventId, to verify client de-duplication. */
    public SentEvent sendDuplicateRaw(String raw) {
        String type = "";
        String eventId = "";
        try {
            JsonObject envelope = JsonParser.parseString(raw).getAsJsonObject();
            type = envelope.has("type") ? envelope.get("type").getAsString() : "";
            eventId = envelope.has("eventId") ? envelope.get("eventId").getAsString() : "";
        } catch (RuntimeException ignored) { }
        return sendRaw(raw, type, eventId, true);
    }

    private SentEvent sendRaw(String raw, String type, String eventId, boolean duplicate) {
        Connection target;
        synchronized (lock) {
            target = current;
            if (target == null) throw new IllegalStateException("No realtime WebSocket connection");
        }
        if (!target.channel.isActive()) throw new IllegalStateException("Current WebSocket connection is not active");
        ChannelFuture write = target.channel.writeAndFlush(new TextWebSocketFrame(raw));
        if (!write.awaitUninterruptibly(3_000L) || !write.isSuccess()) {
            throw new IllegalStateException("Cannot send WebSocket event " + type);
        }
        SentEvent sent = new SentEvent(target.id, type, eventId, raw, duplicate);
        synchronized (lock) { sentEvents.add(sent); }
        return sent;
    }

    public void closeCurrent(int code, String reason) {
        Connection target;
        synchronized (lock) {
            target = current;
            if (target == null || !target.channel.isActive()) throw new IllegalStateException("No active WebSocket connection to close");
            closesSent.add(new CloseSent(target.id, code, reason));
        }
        ChannelFuture write = target.channel.writeAndFlush(new CloseWebSocketFrame(code, reason));
        write.addListener(future -> {
            if (future.isSuccess()) {
                target.channel.eventLoop().schedule(() -> {
                    if (target.channel.isActive()) target.channel.close();
                }, 300L, TimeUnit.MILLISECONDS);
            }
        });
    }

    public void abortCurrent() {
        Connection target;
        synchronized (lock) {
            target = current;
            if (target == null || !target.channel.isActive()) throw new IllegalStateException("No active WebSocket connection to abort");
            abortedConnections++;
        }
        target.channel.close();
    }

    public void awaitClosed(long timeoutMillis) throws InterruptedException {
        long deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(timeoutMillis);
        while (System.nanoTime() < deadline) {
            if (!currentConnectionActive()) return;
            Thread.sleep(10L);
        }
    }

    private int registerConnection(UpgradeAttempt attempt, Channel channel) {
        Connection connection = new Connection(attempt.number(), attempt, channel);
        synchronized (lock) {
            connections.add(connection);
            byChannel.put(channel.id(), connection);
            current = connection;
        }
        return connection.id;
    }

    private int connectionId(Channel channel) {
        synchronized (lock) {
            Connection connection = byChannel.get(channel.id());
            return connection == null ? 0 : connection.id;
        }
    }

    private void markInactive(Channel channel) {
        synchronized (lock) {
            Connection connection = byChannel.get(channel.id());
            if (connection != null) connection.active = false;
        }
    }

    private void onClientText(Channel channel, String text) {
        JsonObject envelope;
        try {
            JsonElement parsed = JsonParser.parseString(text);
            if (!parsed.isJsonObject()) throw new IllegalArgumentException("not object");
            envelope = parsed.getAsJsonObject();
        } catch (RuntimeException invalid) {
            synchronized (lock) { invalidClientFrames++; }
            return;
        }
        JsonObject copy = envelope.deepCopy();
        String type = primitiveString(copy, "type");
        int connectionId = connectionId(channel);
        synchronized (lock) {
            if ("client.hello".equals(type)) hellos.add(new Hello(connectionId, copy));
            else if ("client.command_ack".equals(type)) acks.add(new ClientAck(connectionId, copy));
            else otherClientFrames++;
        }
    }

    private static String primitiveString(JsonObject object, String key) {
        JsonElement value = object.get(key);
        return value != null && value.isJsonPrimitive() && value.getAsJsonPrimitive().isString() ? value.getAsString() : "";
    }

    private static String bearerToken(String header) {
        if (header == null || !header.regionMatches(true, 0, "Bearer ", 0, 7)) return "";
        return header.substring(7).trim();
    }

    private static boolean isWebSocketUpgrade(HttpRequest request) {
        String upgrade = request.headers().get(HttpHeaderNames.UPGRADE);
        return upgrade != null && upgrade.toLowerCase(Locale.ROOT).contains("websocket");
    }

    private static boolean skipRequestHeader(String name) {
        String lower = name.toLowerCase(Locale.ROOT);
        return lower.equals("host") || lower.equals("connection") || lower.equals("content-length")
                || lower.equals("transfer-encoding") || lower.equals("upgrade") || lower.equals("expect")
                || lower.equals("keep-alive") || lower.equals("proxy-connection") || lower.startsWith("sec-websocket-");
    }

    private static boolean skipResponseHeader(String name) {
        String lower = name.toLowerCase(Locale.ROOT);
        return lower.equals("content-length") || lower.equals("transfer-encoding") || lower.equals("connection")
                || lower.equals("keep-alive") || lower.equals("upgrade") || lower.equals("proxy-connection");
    }

    private static void sendHttp(ChannelHandlerContext ctx, HttpResponseStatus status, String json) {
        FullHttpResponse response = new DefaultFullHttpResponse(
                HttpVersion.HTTP_1_1, status, Unpooled.copiedBuffer(json, StandardCharsets.UTF_8));
        response.headers().set(HttpHeaderNames.CONTENT_TYPE, "application/json; charset=utf-8");
        response.headers().set(HttpHeaderNames.CACHE_CONTROL, "no-store");
        response.headers().set(HttpHeaderNames.CONTENT_LENGTH, response.content().readableBytes());
        response.headers().set(HttpHeaderNames.CONNECTION, HttpHeaderValues.CLOSE);
        ctx.writeAndFlush(response).addListener(ChannelFutureListener.CLOSE);
    }

    private final class FrontendHandler extends SimpleChannelInboundHandler<FullHttpRequest> {
        @Override protected void channelRead0(ChannelHandlerContext ctx, FullHttpRequest request) {
            String uri = request.uri();
            int queryStart = uri.indexOf('?');
            String path = queryStart >= 0 ? uri.substring(0, queryStart) : uri;
            if (WEBSOCKET_PATH.equals(path) && isWebSocketUpgrade(request)) {
                String authorization = request.headers().get(HttpHeaderNames.AUTHORIZATION);
                String token = bearerToken(authorization);
                boolean headerPresent = authorization != null && !authorization.isBlank();
                boolean authorized;
                boolean tokenInUrl;
                synchronized (LocalRealtimeServer.this) {
                    authorized = backend.isCurrentAccessToken(token);
                    tokenInUrl = backend.containsCredential(uri);
                }
                UpgradeAttempt attempt = new UpgradeAttempt(nextAttempt.incrementAndGet(), path, queryStart >= 0,
                        headerPresent, authorized, tokenInUrl);
                synchronized (lock) { upgrades.add(attempt); }
                if (!authorized) {
                    sendHttp(ctx, HttpResponseStatus.UNAUTHORIZED, "{\"success\":false,\"code\":\"UNAUTHORIZED\"}");
                    return;
                }
                registerConnection(attempt, ctx.channel());
                // Netty's WebSocketServerProtocolHandler performs the RFC 6455 handshake itself.
                ctx.fireChannelRead(request.retain());
                return;
            }
            if (WEBSOCKET_PATH.equals(path)) {
                sendHttp(ctx, HttpResponseStatus.UPGRADE_REQUIRED, "{\"success\":false,\"code\":\"UPGRADE_REQUIRED\"}");
                return;
            }
            proxy(ctx, request, uri);
        }
    }

    private void proxy(ChannelHandlerContext ctx, FullHttpRequest request, String uri) {
        byte[] body = new byte[request.content().readableBytes()];
        request.content().getBytes(request.content().readerIndex(), body);
        java.net.http.HttpRequest.Builder builder;
        try {
            builder = java.net.http.HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + backend.port() + uri))
                    .timeout(Duration.ofSeconds(20));
        } catch (RuntimeException invalid) {
            sendHttp(ctx, HttpResponseStatus.BAD_REQUEST, "{\"success\":false,\"code\":\"BAD_PROXY_URI\"}");
            return;
        }
        for (Map.Entry<String, String> header : request.headers()) {
            if (skipRequestHeader(header.getKey())) continue;
            try {
                builder.header(header.getKey(), header.getValue());
            } catch (IllegalArgumentException restricted) { /* JDK HttpClient owns restricted headers. */ }
        }
        String method = request.method().name();
        builder.method(method, body.length == 0 ? java.net.http.HttpRequest.BodyPublishers.noBody() : java.net.http.HttpRequest.BodyPublishers.ofByteArray(body));
        proxyClient.sendAsync(builder.build(), HttpResponse.BodyHandlers.ofByteArray()).whenComplete((response, failure) -> {
            if (!ctx.channel().eventLoop().inEventLoop()) {
                ctx.executor().execute(() -> writeProxyResponse(ctx, response, failure));
            } else {
                writeProxyResponse(ctx, response, failure);
            }
        });
    }

    private void writeProxyResponse(ChannelHandlerContext ctx, HttpResponse<byte[]> response, Throwable failure) {
        if (!ctx.channel().isActive()) return;
        if (failure != null || response == null) {
            sendHttp(ctx, HttpResponseStatus.BAD_GATEWAY, "{\"success\":false,\"code\":\"LOOPBACK_PROXY_FAILED\"}");
            return;
        }
        byte[] body = response.body() == null ? new byte[0] : response.body();
        DefaultFullHttpResponse outgoing = new DefaultFullHttpResponse(
                HttpVersion.HTTP_1_1, HttpResponseStatus.valueOf(response.statusCode()), Unpooled.wrappedBuffer(body));
        response.headers().map().forEach((name, values) -> {
            if (skipResponseHeader(name)) return;
            for (String value : values) outgoing.headers().add(name, value);
        });
        outgoing.headers().set(HttpHeaderNames.CONTENT_LENGTH, outgoing.content().readableBytes());
        outgoing.headers().set(HttpHeaderNames.CONNECTION, HttpHeaderValues.CLOSE);
        ctx.writeAndFlush(outgoing).addListener(ChannelFutureListener.CLOSE);
    }

    private final class FrameHandler extends SimpleChannelInboundHandler<WebSocketFrame> {
        @Override protected void channelRead0(ChannelHandlerContext ctx, WebSocketFrame frame) {
            if (frame instanceof TextWebSocketFrame text) onClientText(ctx.channel(), text.text());
        }
        @Override public void channelInactive(ChannelHandlerContext ctx) throws Exception {
            markInactive(ctx.channel());
            super.channelInactive(ctx);
        }
        @Override public void exceptionCaught(ChannelHandlerContext ctx, Throwable cause) {
            markInactive(ctx.channel());
            ctx.close();
        }
    }

    /** Safe, secret-free observation snapshot for JUnit and the artifact log. */
    public JsonObject observationSummary() {
        JsonObject root = new JsonObject();
        synchronized (lock) {
            root.addProperty("upgradeAttempts", upgrades.size());
            root.addProperty("connections", connections.size());
            root.addProperty("helloCount", hellos.size());
            root.addProperty("ackCount", acks.size());
            root.addProperty("duplicateRawSends", sentEvents.stream().filter(SentEvent::duplicate).count());
            root.addProperty("abortedConnections", abortedConnections);
            root.addProperty("invalidClientFrames", invalidClientFrames);
            root.addProperty("otherClientFrames", otherClientFrames);
            JsonArray upgradeArray = new JsonArray();
            for (UpgradeAttempt attempt : upgrades) {
                JsonObject item = new JsonObject();
                item.addProperty("number", attempt.number());
                item.addProperty("path", attempt.path());
                item.addProperty("queryPresent", attempt.queryPresent());
                item.addProperty("authorizationHeaderPresent", attempt.authorizationHeaderPresent());
                item.addProperty("authorized", attempt.authorized());
                item.addProperty("tokenInUrl", attempt.tokenInUrl());
                upgradeArray.add(item);
            }
            root.add("upgrades", upgradeArray);
            JsonArray helloArray = new JsonArray();
            for (Hello hello : hellos) {
                JsonObject item = new JsonObject();
                item.addProperty("connection", hello.connectionId());
                item.addProperty("version", hello.envelope().has("v") ? hello.envelope().get("v").getAsInt() : -1);
                item.addProperty("type", primitiveString(hello.envelope(), "type"));
                JsonObject data = hello.data();
                item.addProperty("minecraftVersion", primitiveString(data, "minecraftVersion"));
                item.addProperty("modVersion", primitiveString(data, "modVersion"));
                item.addProperty("deviceName", primitiveString(data, "deviceName"));
                helloArray.add(item);
            }
            root.add("hellos", helloArray);
            JsonObject eventCounts = new JsonObject();
            Map<String, Integer> counts = new java.util.TreeMap<>();
            for (SentEvent event : sentEvents) counts.merge(event.type(), 1, Integer::sum);
            for (Map.Entry<String, Integer> entry : counts.entrySet()) eventCounts.addProperty(entry.getKey(), entry.getValue());
            root.add("sentEventCounts", eventCounts);
            JsonArray eventsArray = new JsonArray();
            for (SentEvent event : sentEvents) {
                JsonObject item = new JsonObject();
                item.addProperty("connection", event.connectionId());
                item.addProperty("type", event.type());
                item.addProperty("eventId", event.eventId());
                item.addProperty("duplicate", event.duplicate());
                eventsArray.add(item);
            }
            root.add("sentEvents", eventsArray);
            JsonArray ackArray = new JsonArray();
            for (ClientAck ack : acks) {
                JsonObject item = new JsonObject();
                item.addProperty("connection", ack.connectionId());
                item.addProperty("version", ack.envelope().has("v") ? ack.envelope().get("v").getAsInt() : -1);
                item.addProperty("type", primitiveString(ack.envelope(), "type"));
                JsonObject data = ack.data();
                item.addProperty("commandId", primitiveString(data, "commandId"));
                item.addProperty("status", primitiveString(data, "status"));
                item.addProperty("code", primitiveString(data, "code"));
                ackArray.add(item);
            }
            root.add("acks", ackArray);
            JsonArray closeArray = new JsonArray();
            for (CloseSent close : closesSent) {
                JsonObject item = new JsonObject();
                item.addProperty("connection", close.connectionId());
                item.addProperty("code", close.code());
                item.addProperty("reason", close.reason());
                closeArray.add(item);
            }
            root.add("closeFramesSent", closeArray);
        }
        return root;
    }

    public Channel serverChannelForTests() { return serverChannel; }

    private void shutdownGroups() {
        bossGroup.shutdownGracefully(0L, 500L, TimeUnit.MILLISECONDS).awaitUninterruptibly(2L, TimeUnit.SECONDS);
        workerGroup.shutdownGracefully(0L, 500L, TimeUnit.MILLISECONDS).awaitUninterruptibly(2L, TimeUnit.SECONDS);
    }

    @Override public void close() {
        try {
            List<Connection> snapshot;
            synchronized (lock) { snapshot = List.copyOf(connections); }
            for (Connection connection : snapshot) {
                if (connection.channel.isActive()) connection.channel.close();
            }
            serverChannel.close().awaitUninterruptibly(2L, TimeUnit.SECONDS);
        } finally {
            shutdownGroups();
        }
    }
}
