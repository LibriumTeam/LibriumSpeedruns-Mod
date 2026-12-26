package com.libriumteam.speedruns_mod.testprofile;

import com.google.gson.JsonElement;
import com.google.gson.JsonNull;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Test-only loopback HTTP fixture for the Forge gameplay observation profile. Never shipped in the mod JAR. */
final class TestProfileFixture implements AutoCloseable {
    static final class RecordedRequest {
        final String method;
        final String path;
        final String body;
        final int status;

        RecordedRequest(String method, String path, String body, int status) {
            this.method = method;
            this.path = path;
            this.body = body;
            this.status = status;
        }
    }

    static final class Run {
        final String id, address, targetId, targetName, projectName, version;
        String status = "issued";
        long revision = 1, startedAtMillis, accumulatedPausedMillis, pausedAtMillis = -1, finishedElapsedMillis;
        final Map<String, Receipt> receipts = new HashMap<String, Receipt>();

        Run(String id, String address, String targetId, String targetName, String projectName, String version) {
            this.id = id;
            this.address = address;
            this.targetId = targetId;
            this.targetName = targetName;
            this.projectName = projectName;
            this.version = version;
        }
    }

    private static final class Receipt {
        final String fingerprint;
        final String resultingStatus;

        Receipt(String fingerprint, String resultingStatus) {
            this.fingerprint = fingerprint;
            this.resultingStatus = resultingStatus;
        }
    }

    private static final class ResetReceipt {
        final String fingerprint;
        final Run result;

        ResetReceipt(String fingerprint, Run result) {
            this.fingerprint = fingerprint;
            this.result = result;
        }
    }

    private static final class DeviceFlow {
        final String deviceCode, userCode;
        String status = "pending";

        DeviceFlow(String deviceCode, String userCode) {
            this.deviceCode = deviceCode;
            this.userCode = userCode;
        }
    }

    private final HttpServer server;
    private final ExecutorService executor;
    private final int port;
    private final List<RecordedRequest> requestLog = new ArrayList<RecordedRequest>();
    private final Map<String, DeviceFlow> devices = new LinkedHashMap<String, DeviceFlow>();
    private final Map<String, ResetReceipt> resetReceipts = new HashMap<String, ResetReceipt>();
    private final String accessToken = "lsa_test_profile_access";
    private final String refreshToken = "lsr_test_profile_refresh";
    private String deviceCode = "";
    private String userCode = "";
    private boolean loggedOut;
    private boolean refreshRevoked;
    private Run currentRun;

    TestProfileFixture() throws IOException {
        server = HttpServer.create(new InetSocketAddress(InetAddress.getByName("127.0.0.1"), 0), 0);
        executor = Executors.newCachedThreadPool();
        server.setExecutor(executor);
        server.createContext("/", this::handle);
        server.start();
        port = server.getAddress().getPort();
    }

    int port() { return port; }
    synchronized String latestUserCode() { return userCode; }
    synchronized String latestDeviceCode() { return deviceCode; }
    synchronized void approve() {
        DeviceFlow flow = devices.get(deviceCode);
        if (flow != null) flow.status = "approved";
    }
    synchronized Run currentRun() { return currentRun; }
    synchronized Run issueRun(String address, String targetId, String targetName, String projectName, String version) {
        currentRun = new Run(UUID.randomUUID().toString(), address, targetId, targetName, projectName, version);
        return currentRun;
    }
    synchronized List<RecordedRequest> requests() { return new ArrayList<RecordedRequest>(requestLog); }
    synchronized int requestCount(String pathSuffix) {
        int count = 0;
        for (RecordedRequest request : requestLog) if (request.path.endsWith(pathSuffix)) count++;
        return count;
    }
    synchronized List<RecordedRequest> requestsMatching(String pathSuffix) {
        List<RecordedRequest> result = new ArrayList<RecordedRequest>();
        for (RecordedRequest request : requestLog) if (request.path.endsWith(pathSuffix)) result.add(request);
        return result;
    }

    synchronized boolean isCurrentAccessToken(String token) {
        return token != null && !token.isEmpty() && bearerMatches("Bearer " + token);
    }

    synchronized boolean containsCredential(String text) {
        return text != null && (text.contains(accessToken) || text.contains(refreshToken));
    }

    synchronized boolean matchesRefreshToken(String value) {
        return value != null && value.equals(refreshToken);
    }

    synchronized void revokeSession() {
        loggedOut = true;
        refreshRevoked = true;
    }

    synchronized String configJson() {
        JsonObject root = new JsonObject();
        root.addProperty("site", "http://127.0.0.1:" + port);
        root.addProperty("api", "http://127.0.0.1:" + port + "/speedruns");
        root.addProperty("refreshToken", "");
        return root.toString();
    }

    private void handle(HttpExchange exchange) throws IOException {
        String method = exchange.getRequestMethod();
        String fullPath = exchange.getRequestURI().getPath();
        String path = fullPath.startsWith("/speedruns") ? fullPath.substring("/speedruns".length()) : fullPath;
        String body = readBody(exchange);
        String authorization = exchange.getRequestHeaders().getFirst("Authorization");
        int status = 200;
        JsonObject response;
        synchronized (this) {
            response = new JsonObject();
            try {
                if (path.equals("/mod/auth/device") && method.equals("POST")) {
                    deviceCode = "lsd_test_profile_device";
                    userCode = "AB12CD34";
                    devices.put(deviceCode, new DeviceFlow(deviceCode, userCode));
                    JsonObject data = new JsonObject();
                    data.addProperty("deviceCode", deviceCode);
                    data.addProperty("userCode", userCode);
                    data.addProperty("verificationPath", "/speedruns/connect");
                    data.addProperty("expiresIn", 600);
                    data.addProperty("interval", 5);
                    response = ok(data);
                } else if (path.equals("/mod/auth/token") && method.equals("POST")) {
                    JsonObject bodyJson = parseObject(body);
                    String requested = string(bodyJson, "deviceCode");
                    DeviceFlow flow = devices.get(requested);
                    JsonObject data = new JsonObject();
                    if (flow == null) {
                        status = 410;
                        response = error("EXPIRED");
                    } else if ("pending".equals(flow.status)) {
                        data.addProperty("status", "pending");
                        response = ok(data);
                    } else if ("consumed".equals(flow.status)) {
                        status = 410;
                        response = error("EXPIRED");
                    } else {
                        flow.status = "consumed";
                        loggedOut = false;
                        refreshRevoked = false;
                        data.addProperty("status", "approved");
                        addTokens(data);
                        response = ok(data);
                    }
                } else if (path.equals("/mod/auth/refresh") && method.equals("POST")) {
                    if (refreshRevoked) {
                        status = 401;
                        response = error("REVOKED");
                    } else {
                        loggedOut = false;
                        JsonObject data = new JsonObject();
                        addTokens(data);
                        response = ok(data);
                    }
                } else if (path.equals("/mod/auth/me") && method.equals("GET")) {
                    if (!bearerMatches(authorization)) {
                        status = 401;
                        response = error("UNAUTHORIZED");
                    } else {
                        JsonObject data = new JsonObject();
                        data.addProperty("nickname", "TestRunner");
                        response = ok(data);
                    }
                } else if (path.equals("/mod/auth/logout") && method.equals("POST")) {
                    loggedOut = true;
                    JsonObject data = new JsonObject();
                    data.addProperty("revoked", true);
                    response = ok(data);
                } else if (path.equals("/mod/runs/current") && method.equals("GET")) {
                    if (!bearerMatches(authorization)) {
                        status = 401;
                        response = error("UNAUTHORIZED");
                    } else if (currentRun == null || "finished".equals(currentRun.status)) {
                        status = 404;
                        response = error("NO_ACTIVE_RUN");
                    } else {
                        response = ok(runJson(currentRun));
                    }
                } else if (path.matches("^/mod/runs/[^/]+/events$") && method.equals("POST")) {
                    response = handleEvent(path.split("/")[3], authorization, body);
                    status = lastStatus;
                } else if (path.matches("^/mod/runs/[^/]+/reset$") && method.equals("POST")) {
                    response = handleReset(path.split("/")[3], authorization, body);
                    status = lastStatus;
                } else if (path.equals("/connect") && method.equals("GET")) {
                    response = ok(new JsonObject());
                } else if (path.equals("/favicon.ico")) {
                    response = new JsonObject();
                } else {
                    status = 404;
                    response = error("NOT_FOUND");
                }
            } catch (ApiProblem problem) {
                status = problem.status;
                response = error(problem.code);
            } catch (RuntimeException failure) {
                status = 400;
                response = error("INVALID_REQUEST");
            }
            requestLog.add(new RecordedRequest(method, path, body, status));
        }
        byte[] bytes = response.toString().getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().set("Content-Type", "application/json; charset=utf-8");
        exchange.getResponseHeaders().set("Cache-Control", "no-store");
        try {
            exchange.sendResponseHeaders(status, bytes.length);
            OutputStream out = exchange.getResponseBody();
            out.write(bytes);
            out.close();
        } finally {
            exchange.close();
        }
    }

    private int lastStatus;

    private static final class ApiProblem extends RuntimeException {
        final int status;
        final String code;

        ApiProblem(int status, String code) {
            super(code);
            this.status = status;
            this.code = code;
        }
    }

    private boolean bearerMatches(String authorization) {
        return !loggedOut && authorization != null && authorization.equals("Bearer " + accessToken);
    }

    private void addTokens(JsonObject data) {
        data.addProperty("accessToken", accessToken);
        data.addProperty("refreshToken", refreshToken);
        data.addProperty("expiresIn", 900);
        data.addProperty("refreshExpiresIn", 7776000);
    }

    private JsonObject handleEvent(String runId, String authorization, String rawBody) {
        if (!bearerMatches(authorization)) throw new ApiProblem(401, "UNAUTHORIZED");
        JsonObject body = parseObject(rawBody);
        for (String key : keys(body)) {
            if (!"eventId".equals(key) && !"type".equals(key) && !"targetId".equals(key)) {
                throw new ApiProblem(400, "INVALID_BODY");
            }
        }
        String eventId = text(body, "eventId");
        String type = text(body, "type");
        try { UUID.fromString(eventId); } catch (RuntimeException invalid) { throw new ApiProblem(400, "INVALID_BODY"); }
        if (!"start".equals(type) && !"heartbeat".equals(type) && !"finish".equals(type) && !"disconnect".equals(type)) {
            throw new ApiProblem(400, "INVALID_BODY");
        }
        String targetId = body.has("targetId") && body.get("targetId").isJsonPrimitive()
                ? body.get("targetId").getAsString() : null;
        if (currentRun == null || !currentRun.id.equals(runId)) throw new ApiProblem(404, "RUN_NOT_FOUND");
        Run run = currentRun;
        String fingerprint = type + "|" + (targetId == null ? "" : targetId);
        Receipt existing = run.receipts.get(eventId);
        JsonObject result = runJson(run);
        if (existing != null) {
            if (!existing.fingerprint.equals(fingerprint)) throw new ApiProblem(409, "EVENT_ID_CONFLICT");
            result.addProperty("eventStatus", existing.resultingStatus);
            result.addProperty("replayed", true);
            lastStatus = 200;
            return ok(result);
        }
        if ("finished".equals(run.status) || "interrupted".equals(run.status)) {
            throw new ApiProblem(409, "INVALID_RUN_TRANSITION");
        }
        if ("running".equals(run.status) && run.pausedAtMillis >= 0 && ("finish".equals(type) || "heartbeat".equals(type))) {
            throw new ApiProblem(409, "RUN_PAUSED");
        }
        long now = System.currentTimeMillis();
        if ("start".equals(type)) {
            if ("issued".equals(run.status)) {
                run.status = "running";
                run.startedAtMillis = now;
                run.revision++;
            } else if ("running".equals(run.status)) {
                if (run.pausedAtMillis >= 0) run.accumulatedPausedMillis += Math.max(0, now - run.pausedAtMillis);
                run.pausedAtMillis = -1;
                run.revision++;
            } else {
                throw new ApiProblem(409, "INVALID_RUN_TRANSITION");
            }
        } else if ("heartbeat".equals(type)) {
            if (!"running".equals(run.status)) throw new ApiProblem(409, "INVALID_RUN_TRANSITION");
        } else if ("disconnect".equals(type)) {
            if ("running".equals(run.status)) {
                run.pausedAtMillis = now;
                run.revision++;
            } else if ("issued".equals(run.status)) {
                run.status = "interrupted";
                run.revision++;
            } else {
                throw new ApiProblem(409, "INVALID_RUN_TRANSITION");
            }
        } else if ("finish".equals(type)) {
            if (!"running".equals(run.status)) throw new ApiProblem(409, "INVALID_RUN_TRANSITION");
            if (targetId == null || !targetId.equals(run.targetId)) throw new ApiProblem(400, "WRONG_TARGET");
            run.finishedElapsedMillis = elapsed(run, now);
            run.status = "finished";
            run.revision++;
        }
        run.receipts.put(eventId, new Receipt(fingerprint, run.status));
        result = runJson(run);
        result.addProperty("eventStatus", run.status);
        result.addProperty("replayed", false);
        lastStatus = 200;
        return ok(result);
    }

    private JsonObject handleReset(String runId, String authorization, String rawBody) {
        if (!bearerMatches(authorization)) throw new ApiProblem(401, "UNAUTHORIZED");
        JsonObject body = parseObject(rawBody);
        if (!keys(body).equals(setOf("requestId", "reason"))) throw new ApiProblem(400, "INVALID_BODY");
        String requestId = text(body, "requestId");
        String reason = text(body, "reason");
        try { UUID.fromString(requestId); } catch (RuntimeException invalid) { throw new ApiProblem(400, "INVALID_BODY"); }
        if (!"death".equals(reason) && !"cancel".equals(reason)) throw new ApiProblem(400, "INVALID_BODY");
        String fingerprint = runId + "|" + reason;
        ResetReceipt existing = resetReceipts.get(requestId);
        if (existing != null) {
            if (!existing.fingerprint.equals(fingerprint)) throw new ApiProblem(409, "ISSUE_REQUEST_CONFLICT");
            JsonObject replay = runJson(existing.result);
            replay.addProperty("replayed", true);
            lastStatus = 200;
            return ok(replay);
        }
        if (currentRun == null || !currentRun.id.equals(runId)) throw new ApiProblem(404, "RUN_NOT_FOUND");
        if ("finished".equals(currentRun.status)) throw new ApiProblem(409, "INVALID_RUN_TRANSITION");
        Run previous = currentRun;
        Run fresh = new Run(UUID.randomUUID().toString(), previous.address, previous.targetId, previous.targetName,
                previous.projectName, previous.version);
        fresh.revision = previous.revision + 1;
        currentRun = fresh;
        resetReceipts.put(requestId, new ResetReceipt(fingerprint, fresh));
        JsonObject result = runJson(fresh);
        result.addProperty("replayed", false);
        lastStatus = 200;
        return ok(result);
    }

    private JsonObject runJson(Run run) {
        JsonObject data = new JsonObject();
        data.addProperty("runId", run.id);
        data.addProperty("address", run.address);
        data.addProperty("targetId", run.targetId);
        data.addProperty("targetName", run.targetName);
        data.addProperty("projectName", run.projectName);
        data.addProperty("minecraftVersion", run.version);
        data.addProperty("status", run.status);
        data.addProperty("elapsedMilliseconds", elapsed(run, System.currentTimeMillis()));
        data.addProperty("revision", run.revision);
        if ("running".equals(run.status) && run.pausedAtMillis >= 0) {
            data.addProperty("pausedAt", Instant.ofEpochMilli(run.pausedAtMillis).toString());
        } else {
            data.add("pausedAt", JsonNull.INSTANCE);
        }
        if ("finished".equals(run.status)) {
            long seconds = run.finishedElapsedMillis / 1000L;
            data.addProperty("seconds", seconds);
            data.addProperty("durationSeconds", seconds);
        }
        return data;
    }

    private static long elapsed(Run run, long now) {
        if ("finished".equals(run.status)) return Math.max(0, run.finishedElapsedMillis);
        if (run.startedAtMillis == 0) return 0;
        long end = run.pausedAtMillis >= 0 ? run.pausedAtMillis : now;
        return Math.max(0, end - run.startedAtMillis - run.accumulatedPausedMillis);
    }

    private static JsonObject parseObject(String raw) {
        try {
            JsonElement parsed = new JsonParser().parse(raw);
            if (parsed == null || !parsed.isJsonObject()) throw new IllegalArgumentException();
            return parsed.getAsJsonObject();
        } catch (RuntimeException invalid) {
            throw new ApiProblem(400, "INVALID_JSON");
        }
    }

    private static Set<String> keys(JsonObject object) {
        Set<String> result = new java.util.HashSet<String>();
        for (Map.Entry<String, JsonElement> entry : object.entrySet()) result.add(entry.getKey());
        return result;
    }

    private static Set<String> setOf(String... values) {
        Set<String> result = new java.util.HashSet<String>();
        for (String value : values) result.add(value);
        return result;
    }

    private static String text(JsonObject object, String key) {
        JsonElement value = object.get(key);
        if (value == null || !value.isJsonPrimitive() || !value.getAsJsonPrimitive().isString()
                || value.getAsString().trim().isEmpty()) throw new ApiProblem(400, "INVALID_BODY");
        return value.getAsString();
    }

    private static String string(JsonObject object, String key) {
        return object.has(key) && object.get(key).isJsonPrimitive() ? object.get(key).getAsString() : "";
    }

    private static JsonObject ok(JsonObject data) {
        JsonObject root = new JsonObject();
        root.addProperty("success", true);
        root.add("data", data);
        return root;
    }

    private static JsonObject error(String code) {
        JsonObject root = new JsonObject();
        root.addProperty("success", false);
        root.addProperty("code", code);
        root.addProperty("message", code);
        return root;
    }

    private static String readBody(HttpExchange exchange) throws IOException {
        InputStream input = exchange.getRequestBody();
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        byte[] buffer = new byte[2048];
        int read;
        while ((read = input.read(buffer)) != -1) output.write(buffer, 0, read);
        return new String(output.toByteArray(), StandardCharsets.UTF_8);
    }

    @Override public void close() {
        server.stop(0);
        executor.shutdownNow();
    }
}
