package com.libriumteam.speedruns_mod.testprofile;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.libriumteam.speedruns_mod.JsonCompat;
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
import io.netty.handler.codec.http.HttpHeaders;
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
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.InetSocketAddress;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Test-only Java 8 loopback frontend that proxies HTTP to the existing TestProfileFixture and
 * handles /speedruns/realtime through Netty's standard WebSocket protocol handler.
 */
final class RealtimeTestFrontend implements AutoCloseable {
    static final String WEBSOCKET_PATH = "/speedruns/realtime";
    private static final int MAX_FRAME_BYTES = 65_536;
    private static final int MAX_HTTP_BYTES = 1_048_576;

    static final class UpgradeAttempt {
        final int number;
        final String path;
        final boolean queryPresent;
        final boolean authorizationHeaderPresent;
        final boolean authorized;
        final boolean tokenInUrl;

        UpgradeAttempt(int number, String path, boolean queryPresent, boolean authorizationHeaderPresent,
                       boolean authorized, boolean tokenInUrl) {
            this.number = number;
            this.path = path;
            this.queryPresent = queryPresent;
            this.authorizationHeaderPresent = authorizationHeaderPresent;
            this.authorized = authorized;
            this.tokenInUrl = tokenInUrl;
        }
    }

    static final class Hello {
        final int connectionId;
        final JsonObject envelope;

        Hello(int connectionId, JsonObject envelope) {
            this.connectionId = connectionId;
            this.envelope = envelope;
        }
    }

    static final class ClientAck {
        final int connectionId;
        final JsonObject envelope;

        ClientAck(int connectionId, JsonObject envelope) {
            this.connectionId = connectionId;
            this.envelope = envelope;
        }
    }

    static final class SentEvent {
        final int connectionId;
        final String type;
        final String eventId;
        final String raw;
        final boolean duplicate;

        SentEvent(int connectionId, String type, String eventId, String raw, boolean duplicate) {
            this.connectionId = connectionId;
            this.type = type;
            this.eventId = eventId;
            this.raw = raw;
            this.duplicate = duplicate;
        }
    }

    static final class CloseSent {
        final int connectionId;
        final int code;
        final String reason;

        CloseSent(int connectionId, int code, String reason) {
            this.connectionId = connectionId;
            this.code = code;
            this.reason = reason;
        }
    }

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

    private final TestProfileFixture http;
    private final int frontendPort;
    private final EventLoopGroup bossGroup;
    private final EventLoopGroup workerGroup;
    private final Channel serverChannel;
    private final ExecutorService proxyExecutor;
    private final Object lock = new Object();
    private final List<UpgradeAttempt> upgrades = new ArrayList<UpgradeAttempt>();
    private final List<Connection> connections = new ArrayList<Connection>();
    private final Map<ChannelId, Connection> byChannel = new HashMap<ChannelId, Connection>();
    private final List<Hello> hellos = new ArrayList<Hello>();
    private final List<ClientAck> acks = new ArrayList<ClientAck>();
    private final List<SentEvent> sentEvents = new ArrayList<SentEvent>();
    private final List<CloseSent> closesSent = new ArrayList<CloseSent>();
    private final AtomicInteger nextAttempt = new AtomicInteger();
    private volatile boolean webSocketEnabled;
    private int abortedConnections;
    private int invalidClientFrames;
    private int otherClientFrames;
    private Connection current;

    RealtimeTestFrontend(int requestedPort, TestProfileFixture http, boolean webSocketEnabled) {
        this.http = http;
        this.webSocketEnabled = webSocketEnabled;
        ThreadFactory bossFactory = new ThreadFactory() {
            @Override public Thread newThread(Runnable runnable) { return daemon(runnable, "librium-rt-ws-boss"); }
        };
        ThreadFactory workerFactory = new ThreadFactory() {
            @Override public Thread newThread(Runnable runnable) { return daemon(runnable, "librium-rt-ws-io"); }
        };
        this.bossGroup = new NioEventLoopGroup(1, bossFactory);
        this.workerGroup = new NioEventLoopGroup(2, workerFactory);
        this.proxyExecutor = Executors.newCachedThreadPool(new ThreadFactory() {
            @Override public Thread newThread(Runnable runnable) { return daemon(runnable, "librium-rt-proxy"); }
        });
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
                ChannelFuture future = bootstrap.bind(new InetSocketAddress("127.0.0.1", requestedPort)).sync();
                bound = future.channel();
            } catch (Exception failure) {
                lastFailure = failure;
                try { Thread.sleep(40L); } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                    break;
                }
            }
        }
        if (bound == null) {
            proxyExecutor.shutdownNow();
            shutdownGroups();
            throw new IllegalStateException("Cannot bind loopback realtime fixture on 127.0.0.1:" + requestedPort, lastFailure);
        }
        this.serverChannel = bound;
        this.frontendPort = ((InetSocketAddress) bound.localAddress()).getPort();
    }

    private static Thread daemon(Runnable runnable, String name) {
        Thread thread = new Thread(runnable, name);
        thread.setDaemon(true);
        return thread;
    }

    int port() { return frontendPort; }
    void setWebSocketEnabled(boolean enabled) { webSocketEnabled = enabled; }

    synchronized int upgradeAttempts() { synchronized (lock) { return upgrades.size(); } }
    synchronized UpgradeAttempt lastUpgradeAttempt() {
        synchronized (lock) { return upgrades.isEmpty() ? null : upgrades.get(upgrades.size() - 1); }
    }
    synchronized List<UpgradeAttempt> upgradeAttemptList() {
        synchronized (lock) { return new ArrayList<UpgradeAttempt>(upgrades); }
    }
    synchronized boolean allUpgradeAttemptsAuthorized() {
        synchronized (lock) {
            for (UpgradeAttempt attempt : upgrades) if (!attempt.authorized) return false;
            return true;
        }
    }
    synchronized int connectionCount() { synchronized (lock) { return connections.size(); } }
    synchronized int currentConnectionId() {
        synchronized (lock) { return current == null ? 0 : current.id; }
    }
    synchronized boolean currentConnectionActive() {
        synchronized (lock) { return current != null && current.active && current.channel.isActive(); }
    }
    synchronized int helloCount() { synchronized (lock) { return hellos.size(); } }
    synchronized List<Hello> helloList() { synchronized (lock) { return new ArrayList<Hello>(hellos); } }
    synchronized List<ClientAck> ackList() { synchronized (lock) { return new ArrayList<ClientAck>(acks); } }
    synchronized List<SentEvent> sentEventList() { synchronized (lock) { return new ArrayList<SentEvent>(sentEvents); } }
    synchronized List<CloseSent> closeList() { synchronized (lock) { return new ArrayList<CloseSent>(closesSent); } }
    synchronized int abortedCount() { synchronized (lock) { return abortedConnections; } }
    synchronized long sentEventCount(String type) {
        synchronized (lock) {
            long count = 0;
            for (SentEvent event : sentEvents) if (event.type.equals(type)) count++;
            return count;
        }
    }
    synchronized int ackCount() { synchronized (lock) { return acks.size(); } }

    SentEvent sendEvent(String type, JsonObject data) {
        JsonObject payload = data == null ? new JsonObject() : JsonCompat.copy(data);
        JsonObject envelope = new JsonObject();
        envelope.addProperty("v", 1);
        envelope.addProperty("type", type);
        String eventId = UUID.randomUUID().toString();
        envelope.addProperty("eventId", eventId);
        envelope.addProperty("ts", Instant.now().toString());
        envelope.add("data", payload);
        return sendRaw(envelope.toString(), type, eventId, false);
    }

    SentEvent sendDuplicateRaw(String raw) {
        String type = "";
        String eventId = "";
        try {
            JsonElement parsed = new JsonParser().parse(raw);
            if (parsed != null && parsed.isJsonObject()) {
                JsonObject envelope = parsed.getAsJsonObject();
                type = primitiveString(envelope, "type");
                eventId = primitiveString(envelope, "eventId");
            }
        } catch (RuntimeException ignored) { }
        return sendRaw(raw, type, eventId, true);
    }

    private SentEvent sendRaw(String raw, String type, String eventId, boolean duplicate) {
        Connection target;
        synchronized (lock) {
            target = current;
            if (target == null) throw new IllegalStateException("No realtime WebSocket connection");
        }
        if (!target.active || !target.channel.isActive()) throw new IllegalStateException("Current WebSocket connection is not active");
        ChannelFuture write = target.channel.writeAndFlush(new TextWebSocketFrame(raw));
        write.syncUninterruptibly();
        if (!write.isSuccess()) throw new IllegalStateException("Cannot send WebSocket event " + type, write.cause());
        SentEvent sent = new SentEvent(target.id, type, eventId, raw, duplicate);
        synchronized (lock) { sentEvents.add(sent); }
        return sent;
    }

    void closeCurrent(int code, String reason) {
        final Connection target;
        synchronized (lock) {
            target = current;
            if (target == null || !target.channel.isActive()) throw new IllegalStateException("No active WebSocket connection to close");
            closesSent.add(new CloseSent(target.id, code, reason));
        }
        ChannelFuture write = target.channel.writeAndFlush(new CloseWebSocketFrame(code, reason));
        write.addListener(new ChannelFutureListener() {
            @Override public void operationComplete(ChannelFuture future) {
                if (future.isSuccess()) {
                    target.channel.eventLoop().schedule(new Runnable() {
                        @Override public void run() {
                            if (target.channel.isActive()) target.channel.close();
                        }
                    }, 300L, TimeUnit.MILLISECONDS);
                }
            }
        });
    }

    void abortCurrent() {
        Connection target;
        synchronized (lock) {
            target = current;
            if (target == null || !target.channel.isActive()) throw new IllegalStateException("No active WebSocket connection to abort");
            abortedConnections++;
        }
        target.channel.close();
    }

    private int registerConnection(UpgradeAttempt attempt, Channel channel) {
        Connection connection = new Connection(attempt.number, attempt, channel);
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
            JsonElement parsed = new JsonParser().parse(text);
            if (parsed == null || !parsed.isJsonObject()) throw new IllegalArgumentException("not object");
            envelope = parsed.getAsJsonObject();
        } catch (RuntimeException invalid) {
            synchronized (lock) { invalidClientFrames++; }
            return;
        }
        JsonObject copy = JsonCompat.copy(envelope);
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
        String upgrade = request.headers().get("Upgrade");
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
        response.headers().set("Content-Type", "application/json; charset=utf-8");
        response.headers().set("Cache-Control", "no-store");
        response.headers().set("Content-Length", response.content().readableBytes());
        response.headers().set("Connection", "close");
        ctx.writeAndFlush(response).addListener(ChannelFutureListener.CLOSE);
    }

    private final class FrontendHandler extends SimpleChannelInboundHandler<FullHttpRequest> {
        @Override protected void channelRead0(ChannelHandlerContext ctx, FullHttpRequest request) {
            String uri = request.uri();
            int queryStart = uri.indexOf('?');
            String path = queryStart >= 0 ? uri.substring(0, queryStart) : uri;
            if (WEBSOCKET_PATH.equals(path) && isWebSocketUpgrade(request)) {
                HttpHeaders headers = request.headers();
                String authorization = headers.get("Authorization");
                String token = bearerToken(authorization);
                boolean headerPresent = authorization != null && !authorization.trim().isEmpty();
                boolean authorized;
                boolean tokenInUrl;
                synchronized (RealtimeTestFrontend.this) {
                    authorized = http.isCurrentAccessToken(token);
                    tokenInUrl = http.containsCredential(uri);
                }
                UpgradeAttempt attempt = new UpgradeAttempt(nextAttempt.incrementAndGet(), path, queryStart >= 0,
                        headerPresent, authorized, tokenInUrl);
                synchronized (lock) { upgrades.add(attempt); }
                if (!webSocketEnabled) {
                    sendHttp(ctx, HttpResponseStatus.NOT_FOUND, "{\"success\":false,\"code\":\"NOT_FOUND\"}");
                    return;
                }
                if (!authorized) {
                    sendHttp(ctx, HttpResponseStatus.UNAUTHORIZED, "{\"success\":false,\"code\":\"UNAUTHORIZED\"}");
                    return;
                }
                registerConnection(attempt, ctx.channel());
                ctx.fireChannelRead(request.retain());
                return;
            }
            if (WEBSOCKET_PATH.equals(path)) {
                sendHttp(ctx, HttpResponseStatus.UPGRADE_REQUIRED, "{\"success\":false,\"code\":\"UPGRADE_REQUIRED\"}");
                return;
            }
            proxy(ctx, request, uri);
        }

        @Override public void exceptionCaught(ChannelHandlerContext ctx, Throwable cause) {
            markInactive(ctx.channel());
            ctx.close();
        }

        @Override public void channelInactive(ChannelHandlerContext ctx) throws Exception {
            markInactive(ctx.channel());
            super.channelInactive(ctx);
        }
    }

    private void proxy(final ChannelHandlerContext ctx, FullHttpRequest request, final String uri) {
        if (!uri.startsWith("/")) {
            sendHttp(ctx, HttpResponseStatus.BAD_REQUEST, "{\"success\":false,\"code\":\"BAD_PROXY_URI\"}");
            return;
        }
        final byte[] body = new byte[request.content().readableBytes()];
        request.content().getBytes(request.content().readerIndex(), body);
        final Map<String, String> headers = new HashMap<String, String>();
        for (Map.Entry<String, String> header : request.headers()) {
            if (!skipRequestHeader(header.getKey())) headers.put(header.getKey(), header.getValue());
        }
        final String method = request.method().name();
        proxyExecutor.execute(new Runnable() {
            @Override public void run() {
                int status = 502;
                byte[] responseBody = new byte[0];
                Map<String, List<String>> responseHeaders = new HashMap<String, List<String>>();
                Throwable failure = null;
                HttpURLConnection connection = null;
                try {
                    URL url = new URL("http://127.0.0.1:" + http.port() + uri);
                    connection = (HttpURLConnection) url.openConnection();
                    connection.setInstanceFollowRedirects(false);
                    connection.setUseCaches(false);
                    connection.setConnectTimeout(5000);
                    connection.setReadTimeout(20000);
                    connection.setRequestMethod(method);
                    for (Map.Entry<String, String> header : headers.entrySet()) {
                        connection.setRequestProperty(header.getKey(), header.getValue());
                    }
                    if (!"GET".equals(method) && !"HEAD".equals(method)) {
                        connection.setDoOutput(true);
                        if (body.length > 0) {
                            connection.setFixedLengthStreamingMode(body.length);
                            connection.getOutputStream().write(body);
                        } else {
                            connection.getOutputStream().close();
                        }
                    }
                    status = connection.getResponseCode();
                    InputStream stream = status >= 400 ? connection.getErrorStream() : connection.getInputStream();
                    if (stream != null) {
                        try {
                            ByteArrayOutputStream output = new ByteArrayOutputStream();
                            byte[] buffer = new byte[4096];
                            int read;
                            while ((read = stream.read(buffer)) != -1) output.write(buffer, 0, read);
                            responseBody = output.toByteArray();
                        } finally {
                            stream.close();
                        }
                    }
                    responseHeaders = connection.getHeaderFields();
                } catch (IOException error) {
                    failure = error;
                } catch (RuntimeException error) {
                    failure = error;
                } finally {
                    if (connection != null) connection.disconnect();
                }
                final int finalStatus = status;
                final byte[] finalBody = responseBody;
                final Map<String, List<String>> finalHeaders = responseHeaders;
                final Throwable finalFailure = failure;
                final ChannelHandlerContext context = ctx;
                context.executor().execute(new Runnable() {
                    @Override public void run() {
                        writeProxyResponse(context, finalStatus, finalBody, finalHeaders, finalFailure);
                    }
                });
            }
        });
    }

    private void writeProxyResponse(ChannelHandlerContext ctx, int status, byte[] body,
                                    Map<String, List<String>> headers, Throwable failure) {
        if (!ctx.channel().isActive()) return;
        if (failure != null) {
            sendHttp(ctx, HttpResponseStatus.BAD_GATEWAY, "{\"success\":false,\"code\":\"LOOPBACK_PROXY_FAILED\"}");
            return;
        }
        DefaultFullHttpResponse outgoing = new DefaultFullHttpResponse(
                HttpVersion.HTTP_1_1, HttpResponseStatus.valueOf(status),
                Unpooled.wrappedBuffer(body == null ? new byte[0] : body));
        if (headers != null) {
            for (Map.Entry<String, List<String>> header : headers.entrySet()) {
                String name = header.getKey();
                if (name == null || skipResponseHeader(name)) continue;
                for (String value : header.getValue()) if (value != null) outgoing.headers().add(name, value);
            }
        }
        outgoing.headers().set("Content-Length", outgoing.content().readableBytes());
        outgoing.headers().set("Connection", "close");
        ctx.writeAndFlush(outgoing).addListener(ChannelFutureListener.CLOSE);
    }

    private final class FrameHandler extends SimpleChannelInboundHandler<WebSocketFrame> {
        @Override protected void channelRead0(ChannelHandlerContext ctx, WebSocketFrame frame) {
            if (frame instanceof TextWebSocketFrame) onClientText(ctx.channel(), ((TextWebSocketFrame) frame).text());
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

    JsonObject observationSummary() {
        JsonObject root = new JsonObject();
        synchronized (lock) {
            root.addProperty("upgradeAttempts", upgrades.size());
            root.addProperty("connections", connections.size());
            root.addProperty("helloCount", hellos.size());
            root.addProperty("ackCount", acks.size());
            root.addProperty("duplicateRawSends", duplicateCount());
            root.addProperty("closedConnections", closesSent.size());
            root.addProperty("abortedConnections", abortedConnections);
            root.addProperty("invalidClientFrames", invalidClientFrames);
            root.addProperty("otherClientFrames", otherClientFrames);
            JsonArray upgradeArray = new JsonArray();
            for (UpgradeAttempt attempt : upgrades) {
                JsonObject item = new JsonObject();
                item.addProperty("number", attempt.number);
                item.addProperty("path", attempt.path);
                item.addProperty("queryPresent", attempt.queryPresent);
                item.addProperty("authorizationHeaderPresent", attempt.authorizationHeaderPresent);
                item.addProperty("authorized", attempt.authorized);
                item.addProperty("tokenInUrl", attempt.tokenInUrl);
                upgradeArray.add(item);
            }
            root.add("upgrades", upgradeArray);
            JsonArray helloArray = new JsonArray();
            for (Hello hello : hellos) {
                JsonObject item = new JsonObject();
                item.addProperty("connection", hello.connectionId);
                item.addProperty("version", hello.envelope.has("v") ? hello.envelope.get("v").getAsInt() : -1);
                item.addProperty("type", primitiveString(hello.envelope, "type"));
                JsonObject data = hello.envelope.has("data") && hello.envelope.get("data").isJsonObject()
                        ? hello.envelope.getAsJsonObject("data") : new JsonObject();
                JsonObject safe = new JsonObject();
                safe.addProperty("minecraftVersion", primitiveString(data, "minecraftVersion"));
                safe.addProperty("modVersion", primitiveString(data, "modVersion"));
                safe.addProperty("deviceName", primitiveString(data, "deviceName"));
                item.add("data", safe);
                helloArray.add(item);
            }
            root.add("hellos", helloArray);
            JsonArray ackArray = new JsonArray();
            for (ClientAck ack : acks) {
                JsonObject item = new JsonObject();
                item.addProperty("connection", ack.connectionId);
                item.addProperty("version", ack.envelope.has("v") ? ack.envelope.get("v").getAsInt() : -1);
                item.addProperty("type", primitiveString(ack.envelope, "type"));
                JsonObject data = ack.envelope.has("data") && ack.envelope.get("data").isJsonObject()
                        ? ack.envelope.getAsJsonObject("data") : new JsonObject();
                JsonObject safe = new JsonObject();
                safe.addProperty("commandId", primitiveString(data, "commandId"));
                safe.addProperty("status", primitiveString(data, "status"));
                item.add("data", safe);
                ackArray.add(item);
            }
            root.add("acks", ackArray);
            JsonArray eventArray = new JsonArray();
            for (SentEvent event : sentEvents) {
                JsonObject item = new JsonObject();
                item.addProperty("connection", event.connectionId);
                item.addProperty("type", event.type);
                item.addProperty("eventId", event.eventId);
                item.addProperty("duplicate", event.duplicate);
                eventArray.add(item);
            }
            root.add("sentEvents", eventArray);
        }
        return root;
    }

    private int duplicateCount() {
        int count = 0;
        for (SentEvent event : sentEvents) if (event.duplicate) count++;
        return count;
    }

    private void shutdownGroups() {
        bossGroup.shutdownGracefully(0L, 500L, TimeUnit.MILLISECONDS).awaitUninterruptibly(2000, TimeUnit.MILLISECONDS);
        workerGroup.shutdownGracefully(0L, 500L, TimeUnit.MILLISECONDS).awaitUninterruptibly(2000, TimeUnit.MILLISECONDS);
    }

    @Override public void close() {
        if (serverChannel != null) serverChannel.close().awaitUninterruptibly(2000, TimeUnit.MILLISECONDS);
        proxyExecutor.shutdownNow();
        shutdownGroups();
    }
}
