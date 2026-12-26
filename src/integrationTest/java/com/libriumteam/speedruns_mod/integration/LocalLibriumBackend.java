package com.libriumteam.speedruns_mod.integration;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonNull;
import com.google.gson.JsonObject;
import com.libriumteam.speedruns_mod.JsonCompat;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.SecureRandom;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Stateful loopback implementation of the Librium mod HTTP contract used by integration tests.
 * It validates methods, paths, headers, auth, JSON shape, ids and backend state transitions.
 * Nothing in this class is included in the production mod JAR.
 */
public final class LocalLibriumBackend implements AutoCloseable {
    public record RecordedRequest(String method, String path, String query, Map<String, String> headers, String body, int status) {}
    public record Scenario(String address, String targetId, String targetName, String projectName, String version) {
        public static Scenario diamond(String version) { return new Scenario("127.0.0.1:25575", "minecraft:diamond", "Алмаз", "Test Survival", version); }
    }
    private record Reply(int status, JsonObject body) {}
    private static final class ApiProblem extends RuntimeException {
        final int status; final String code;
        ApiProblem(int status, String code) { super(code); this.status = status; this.code = code; }
    }
    private enum FaultKind { STATUS, RAW, DROP_BEFORE, DROP_AFTER, DELAY }
    private record Fault(String suffix, FaultKind kind, int status, String code, String raw, long delayMillis) {}
    private record DeviceFlow(String deviceCode, String userCode, String status) { DeviceFlow withStatus(String next) { return new DeviceFlow(deviceCode, userCode, next); } }
    private static final class Session {
        final String id = UUID.randomUUID().toString(); final String nickname; String access; String refresh; boolean revoked;
        Session(String nickname, String access, String refresh) { this.nickname = nickname; this.access = access; this.refresh = refresh; }
    }
    public static final class Run {
        public final String id, address, targetId, targetName, projectName, version; public String status = "issued";
        public long revision = 1, startedAtMillis, accumulatedPausedMillis, pausedAtMillis = -1, finishedElapsedMillis;
        final Map<String, Receipt> receipts = new HashMap<>();
        Run(String id, Scenario scenario) { this.id = id; address = scenario.address; targetId = scenario.targetId; targetName = scenario.targetName; projectName = scenario.projectName; version = scenario.version; }
    }
    private static final class TokenLatch {
        final CountDownLatch entered = new CountDownLatch(1);
        final CountDownLatch gate = new CountDownLatch(1);
        boolean claimed;
    }
    private static final long LATCH_TIMEOUT_MILLIS = 5_000L;
    private record Receipt(String fingerprint, String resultingStatus) {}
    private record ResetReceipt(String fingerprint, Run result) {}

    private final int configuredPort; private final Scenario defaultScenario;
    private final List<RecordedRequest> journal = new ArrayList<>();
    private final Deque<Fault> faults = new ArrayDeque<>();
    private final Map<String, DeviceFlow> devices = new LinkedHashMap<>();
    private final Map<String, Session> accessSessions = new HashMap<>();
    private final Map<String, Session> refreshSessions = new HashMap<>();
    private final Map<String, Session> spentRefresh = new HashMap<>();
    private final Map<String, ResetReceipt> resetReceipts = new HashMap<>();
    private final SecureRandom random = new SecureRandom();
    private final int maxDevices;
    private HttpServer server; private ExecutorService executor; private int port;
    private Session currentSession; private Run currentRun;
    private TokenLatch pendingTokenLatch;
    private boolean testControlEnabled;
    private boolean seededFromPreviousConfig;
    private boolean previousConfigRefreshOnly;
    private boolean previousConfigLoopback;
    private boolean previousConfigTokenApiBound;
    private String seededRefreshToken = "";
    private Path observedConfigPath;

    public LocalLibriumBackend() { this(20, 0, "test-version"); }
    public LocalLibriumBackend(int maxDevices) { this(maxDevices, 0, "test-version"); }
    public LocalLibriumBackend(int maxDevices, int requestedPort) { this(maxDevices, requestedPort, "test-version"); }
    public LocalLibriumBackend(int maxDevices, int requestedPort, String defaultVersion) {
        this.maxDevices = maxDevices; this.defaultScenario = Scenario.diamond(defaultVersion); this.configuredPort = requestedPort; start(requestedPort);
    }

    private void start(int requestedPort) {
        try {
            server = HttpServer.create(new InetSocketAddress(InetAddress.getByName("127.0.0.1"), requestedPort), 0);
            executor = Executors.newCachedThreadPool();
            server.setExecutor(executor);
            server.createContext("/", this::handle);
            server.start(); port = server.getAddress().getPort();
        } catch (IOException error) { throw new IllegalStateException("Cannot bind loopback test backend", error); }
    }

    public synchronized String baseUrl() { return "http://127.0.0.1:" + port + "/speedruns"; }
    public int port() { return port; }
    public synchronized void stop() {
        if (server != null) {
            server.stop(0); server = null;
            if (executor != null) { executor.shutdownNow(); executor = null; }
        }
    }
    public synchronized void restart() { if (server == null) start(port); }
    /** Test-only: move the HTTP fixture to an ephemeral loopback port while keeping sessions and run state. */
    public synchronized int relocateToRandomPort() { return relocateToPort(0); }
    /** Test-only: move the HTTP fixture to the requested loopback port while keeping sessions and run state. */
    public synchronized int relocateToPort(int requestedPort) { stop(); start(requestedPort); return port; }
    @Override public synchronized void close() { stop(); }

    /** Test-only: expose a secret-free audit snapshot for the isolated restart/Mod Menu fixture process. */
    public synchronized void enableTestControl() { testControlEnabled = true; }

    /**
     * Test-only: seed an ephemeral session with the preserved refresh-only value from the previous real client.
     * The flag inputs are safe booleans about that file; the token never appears in logs or audit output.
     */
    public synchronized void seedRefreshSession(String nickname, String refreshToken,
                                                boolean refreshOnly, boolean loopback, boolean tokenApiBound,
                                                Path configPath) {
        if (refreshToken == null || refreshToken.isBlank()) throw new IllegalArgumentException("refresh token required");
        Session session = new Session(nickname, newAccess(), refreshToken);
        accessSessions.put(session.access, session);
        refreshSessions.put(refreshToken, session);
        currentSession = session;
        seededRefreshToken = refreshToken;
        seededFromPreviousConfig = true;
        previousConfigRefreshOnly = refreshOnly;
        previousConfigLoopback = loopback;
        previousConfigTokenApiBound = tokenApiBound;
        observedConfigPath = configPath;
    }

    private JsonObject audit() {
        JsonObject data = new JsonObject();
        data.addProperty("seededFromPreviousConfig", seededFromPreviousConfig);
        data.addProperty("previousConfigRefreshOnly", previousConfigRefreshOnly);
        data.addProperty("previousConfigLoopback", previousConfigLoopback);
        data.addProperty("previousConfigTokenApiBound", previousConfigTokenApiBound);
        data.addProperty("seedRefreshUsed", !seededRefreshToken.isEmpty() && spentRefresh.containsKey(seededRefreshToken));
        data.addProperty("refreshRotated", !seededRefreshToken.isEmpty() && currentSession != null
                && currentSession.refresh != null && !currentSession.refresh.equals(seededRefreshToken)
                && currentSession.refresh.startsWith("lsr_"));
        data.addProperty("currentNickname", currentSession == null ? "" : currentSession.nickname);
        List<RecordedRequest> refreshCalls = journal.stream().filter(r -> r.path().endsWith("/mod/auth/refresh")).collect(Collectors.toList());
        List<RecordedRequest> meCalls = journal.stream().filter(r -> r.path().endsWith("/mod/auth/me")).collect(Collectors.toList());
        data.addProperty("refreshPosts", refreshCalls.size());
        data.addProperty("refreshOk", !refreshCalls.isEmpty() && refreshCalls.stream().allMatch(r -> r.method().equals("POST") && r.status() == 200));
        data.addProperty("meGets", meCalls.size());
        data.addProperty("meOk", !meCalls.isEmpty() && meCalls.stream().allMatch(r -> r.method().equals("GET") && r.status() == 200
                && r.headers().getOrDefault("authorization", "").startsWith("Bearer ")));
        data.addProperty("devicePosts", journal.stream().filter(r -> r.path().endsWith("/mod/auth/device")).count());
        data.addProperty("tokenPosts", journal.stream().filter(r -> r.path().endsWith("/mod/auth/token")).count());
        data.addProperty("logoutPosts", journal.stream().filter(r -> r.path().endsWith("/mod/auth/logout")).count());
        boolean configPresent = false, hasRefresh = false, noAccess = false, tokenApiBound = false, refreshChanged = false;
        if (observedConfigPath != null && Files.exists(observedConfigPath)) {
            try {
                JsonObject root = JsonCompat.parse(Files.readString(observedConfigPath, StandardCharsets.UTF_8)).getAsJsonObject();
                configPresent = true;
                String storedRefresh = root.has("refreshToken") && root.get("refreshToken").isJsonPrimitive() ? root.get("refreshToken").getAsString() : "";
                hasRefresh = !storedRefresh.isEmpty();
                noAccess = !root.has("accessToken");
                String storedApi = root.has("api") && root.get("api").isJsonPrimitive() ? root.get("api").getAsString() : "";
                String storedTokenApi = root.has("tokenApi") && root.get("tokenApi").isJsonPrimitive() ? root.get("tokenApi").getAsString() : "";
                tokenApiBound = !storedApi.isEmpty() && storedApi.equals(storedTokenApi);
                refreshChanged = hasRefresh && !storedRefresh.equals(seededRefreshToken);
            } catch (Exception ignored) { }
        }
        data.addProperty("storedConfigPresent", configPresent);
        data.addProperty("storedConfigHasRefresh", hasRefresh);
        data.addProperty("storedConfigNoAccessToken", noAccess);
        data.addProperty("storedConfigTokenApiBound", tokenApiBound);
        data.addProperty("storedConfigRefreshChanged", refreshChanged);
        return data;
    }

    public synchronized void failNext(String pathSuffix, int status, String code) { faults.add(new Fault(pathSuffix, FaultKind.STATUS, status, code, null, 0)); }
    public synchronized void rawNext(String pathSuffix, int status, String raw) { faults.add(new Fault(pathSuffix, FaultKind.RAW, status, "", raw, 0)); }
    public synchronized void dropNext(String pathSuffix, boolean afterCommit) { faults.add(new Fault(pathSuffix, afterCommit ? FaultKind.DROP_AFTER : FaultKind.DROP_BEFORE, 0, "", null, 0)); }
    public synchronized void delayNext(String pathSuffix, long millis) { faults.add(new Fault(pathSuffix, FaultKind.DELAY, 0, "", null, millis)); }
    /** Test-only: hold the next /mod/auth/token response after the backend computed it until released. */
    public synchronized void latchNextTokenResponse() { pendingTokenLatch = new TokenLatch(); }
    public boolean awaitLatchedTokenRequest(long timeoutMillis) throws InterruptedException {
        TokenLatch latch; synchronized (this) { latch = pendingTokenLatch; }
        return latch != null && latch.entered.await(timeoutMillis, TimeUnit.MILLISECONDS);
    }
    public void releaseLatchedTokenResponse() {
        TokenLatch latch; synchronized (this) { latch = pendingTokenLatch; pendingTokenLatch = null; }
        if (latch != null) latch.gate.countDown();
    }
    public synchronized List<RecordedRequest> requests() { return List.copyOf(journal); }
    public synchronized List<RecordedRequest> requests(String suffix) { return journal.stream().filter(r -> r.path().endsWith(suffix)).collect(Collectors.toList()); }

    /** Test-side browser approval; the mod itself never calls this route. */
    public synchronized void approve(String userCode, boolean approve) {
        boolean found = false;
        for (var entry : devices.entrySet()) if (entry.getValue().userCode.equals(userCode)) { entry.setValue(entry.getValue().withStatus(approve ? "approved" : "denied")); found = true; }
        if (!found) throw new IllegalArgumentException("unknown user code");
    }
    public synchronized String latestDeviceCode() { String last = null; for (String code : devices.keySet()) last = code; return last; }
    public synchronized String latestUserCode() { String last = null; for (DeviceFlow flow : devices.values()) last = flow.userCode; return last; }

    public synchronized Run issueModRun() { return issueModRun(defaultScenario); }
    public synchronized Run issueModRun(Scenario scenario) {
        String id = UUID.randomUUID().toString(); currentRun = new Run(id, scenario); return currentRun;
    }
    public synchronized Run currentRun() { return currentRun; }
    public synchronized String currentAccessToken() { return currentSession == null ? "" : currentSession.access; }
    public synchronized String currentRefreshToken() { return currentSession == null ? "" : currentSession.refresh; }
    public synchronized void revokeCurrentSession() { if (currentSession != null) currentSession.revoked = true; }
    /** Test-only helper for realtime handshake validation without exposing the token to logs. */
    public synchronized boolean isCurrentAccessToken(String token) {
        return token != null && !token.isBlank() && currentSession != null && !currentSession.revoked && currentSession.access.equals(token);
    }
    /** Test-only credential leak detector for request URLs; never returns the credential itself. */
    public synchronized boolean containsCredential(String value) {
        if (value == null || value.isEmpty()) return false;
        if (currentSession != null && (value.contains(currentSession.access) || value.contains(currentSession.refresh))) return true;
        for (Session session : accessSessions.values()) if (!session.access.isEmpty() && value.contains(session.access)) return true;
        for (Session session : refreshSessions.values()) if (!session.refresh.isEmpty() && value.contains(session.refresh)) return true;
        for (Session session : spentRefresh.values()) if (!session.refresh.isEmpty() && value.contains(session.refresh)) return true;
        return false;
    }
    /** Test-only: simulate the backend cancelling/removing the current assignment (REST then returns NO_ACTIVE_RUN). */
    public synchronized void cancelCurrentRun() { currentRun = null; }

    private Fault takeFault(String relativePath) {
        var iterator = faults.iterator();
        while (iterator.hasNext()) { Fault fault = iterator.next(); if (relativePath.endsWith(fault.suffix)) { iterator.remove(); return fault; } }
        return null;
    }

    private void handle(HttpExchange exchange) throws IOException {
        String method = exchange.getRequestMethod(), fullPath = exchange.getRequestURI().getPath(), query = exchange.getRequestURI().getRawQuery();
        String prefix = "/speedruns"; String relative = fullPath.startsWith(prefix) ? fullPath.substring(prefix.length()) : fullPath;
        String body = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
        Map<String, String> headers = new LinkedHashMap<>();
        exchange.getRequestHeaders().forEach((key, values) -> headers.put(key.toLowerCase(java.util.Locale.ROOT), String.join(",", values)));
        Fault fault;
        synchronized (this) { fault = takeFault(relative); }
        if (fault != null && fault.kind == FaultKind.DELAY) { try { Thread.sleep(fault.delayMillis); } catch (InterruptedException interrupted) { Thread.currentThread().interrupt(); exchange.close(); return; } }
        if (fault != null && fault.kind == FaultKind.DROP_BEFORE) { record(method, fullPath, query, headers, body, 0); exchange.close(); return; }
        if (fault != null && fault.kind == FaultKind.STATUS) { send(exchange, method, fullPath, query, headers, body, fault.status, error(fault.code == null || fault.code.isBlank() ? "INJECTED_" + fault.status : fault.code, "injected failure"), fault.status); return; }
        if (fault != null && fault.kind == FaultKind.RAW) { sendRaw(exchange, method, fullPath, query, headers, body, fault.status, fault.raw); return; }
        Reply reply;
        try { synchronized (this) { reply = route(method, relative, headers, body); } }
        catch (ApiProblem problem) { reply = new Reply(problem.status, error(problem.code, problem.code)); }
        catch (RuntimeException invalid) { reply = new Reply(500, error("INTERNAL_FIXTURE_ERROR", invalid.getClass().getSimpleName())); }
        if (fault != null && fault.kind == FaultKind.DROP_AFTER) { record(method, fullPath, query, headers, body, 0); exchange.close(); return; }
        TokenLatch latch = null;
        if (relative.equals("/mod/auth/token")) {
            synchronized (this) {
                if (pendingTokenLatch != null && !pendingTokenLatch.claimed) { pendingTokenLatch.claimed = true; latch = pendingTokenLatch; }
            }
        }
        if (latch != null) {
            latch.entered.countDown();
            try { latch.gate.await(LATCH_TIMEOUT_MILLIS, TimeUnit.MILLISECONDS); }
            catch (InterruptedException interrupted) { Thread.currentThread().interrupt(); }
        }
        send(exchange, method, fullPath, query, headers, body, reply.status, reply.body, reply.status);
    }

    private synchronized void record(String method, String path, String query, Map<String, String> headers, String body, int status) { journal.add(new RecordedRequest(method, path, query, Map.copyOf(headers), body, status)); }
    private void send(HttpExchange exchange, String method, String path, String query, Map<String, String> headers, String body, int status, JsonObject json, int recordedStatus) throws IOException { sendRaw(exchange, method, path, query, headers, body, status, json.toString()); }
    private void sendRaw(HttpExchange exchange, String method, String fullPath, String query, Map<String, String> headers, String body, int status, String raw) throws IOException {
        record(method, fullPath, query, headers, body, status);
        byte[] bytes = raw.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().set("Content-Type", "application/json; charset=utf-8"); exchange.getResponseHeaders().set("Cache-Control", "no-store");
        try { exchange.sendResponseHeaders(status, bytes.length); exchange.getResponseBody().write(bytes); } catch (IOException ignored) { } finally { exchange.close(); }
    }

    private Reply route(String method, String path, Map<String, String> headers, String body) {
        if (path.equals("/__modci/audit")) {
            requireMethod(method, "GET");
            if (!testControlEnabled) throw new ApiProblem(404, "NOT_FOUND");
            return new Reply(200, ok(audit()));
        }
        if (path.equals("/mod/auth/device")) { requireMethod(method, "POST"); return new Reply(200, ok(device())); }
        if (path.equals("/mod/auth/approve")) { requireMethod(method, "POST"); JsonObject json = strictBody(body, Set.of("userCode", "approve")); String code = text(json, "userCode"); if (!json.get("approve").isJsonPrimitive() || !json.getAsJsonPrimitive("approve").isBoolean()) throw new ApiProblem(400, "INVALID_BODY"); approve(code, json.get("approve").getAsBoolean()); return new Reply(200, ok(new JsonObject())); }
        if (path.equals("/mod/auth/token")) { requireMethod(method, "POST"); return new Reply(200, ok(token(strictBody(body, Set.of("deviceCode"))))); }
        if (path.equals("/mod/auth/refresh")) { requireMethod(method, "POST"); return new Reply(200, ok(refresh(strictBody(body, Set.of("refreshToken"))))); }
        if (path.equals("/mod/auth/me")) { requireMethod(method, "GET"); Session session = authenticate(headers); JsonObject data = new JsonObject(); data.addProperty("nickname", session.nickname); return new Reply(200, ok(data)); }
        if (path.equals("/mod/auth/logout")) { requireMethod(method, "POST"); Session session = authenticate(headers); session.revoked = true; JsonObject data = new JsonObject(); data.addProperty("revoked", true); return new Reply(200, ok(data)); }
        if (path.equals("/mod/runs/current")) { requireMethod(method, "GET"); authenticate(headers); if (currentRun == null || currentRun.status.equals("finished")) throw new ApiProblem(404, "NO_ACTIVE_RUN"); return new Reply(200, ok(runJson(currentRun))); }
        Matcher events = Pattern.compile("^/mod/runs/([^/]+)/events$").matcher(path);
        if (events.matches()) { requireMethod(method, "POST"); return new Reply(200, ok(event(events.group(1), headers, body))); }
        Matcher reset = Pattern.compile("^/mod/runs/([^/]+)/reset$").matcher(path);
        if (reset.matches()) { requireMethod(method, "POST"); return new Reply(200, ok(reset(reset.group(1), headers, body))); }
        if (path.equals("/health")) { requireMethod(method, "GET"); return new Reply(200, ok(new JsonObject())); }
        throw new ApiProblem(404, "NOT_FOUND");
    }

    private static void requireMethod(String actual, String expected) { if (!actual.equals(expected)) throw new ApiProblem(405, "METHOD_NOT_ALLOWED"); }
    private JsonObject ok(JsonObject data) { JsonObject root = new JsonObject(); root.addProperty("success", true); root.add("data", data); return root; }
    private JsonObject error(String code, String message) { JsonObject root = new JsonObject(); root.addProperty("success", false); root.addProperty("code", code); root.addProperty("message", message); return root; }

    private JsonObject device() {
        String code = "lsd_" + randomToken(), user = String.format("%08X", random.nextInt());
        DeviceFlow flow = new DeviceFlow(code, user, "pending"); devices.put(code, flow);
        JsonObject data = new JsonObject(); data.addProperty("deviceCode", code); data.addProperty("userCode", user); data.addProperty("verificationPath", "/speedruns/connect"); data.addProperty("expiresIn", 600); data.addProperty("interval", 5); return data;
    }
    private JsonObject token(JsonObject body) {
        String code = text(body, "deviceCode"); DeviceFlow flow = devices.get(code); if (flow == null) throw new ApiProblem(410, "EXPIRED");
        JsonObject data = new JsonObject();
        if (flow.status.equals("pending")) { data.addProperty("status", "pending"); return data; }
        if (flow.status.equals("denied")) { data.addProperty("status", "denied"); return data; }
        if (flow.status.equals("consumed")) throw new ApiProblem(409, "CONSUMED");
        long active = refreshSessions.values().stream().filter(s -> !s.revoked).count();
        if (active >= maxDevices) throw new ApiProblem(409, "DEVICE_LIMIT_REACHED");
        Session session = newSession("TestRunner"); devices.put(code, new DeviceFlow(code, flow.userCode, "consumed"));
        data.addProperty("status", "approved"); tokens(data, session); return data;
    }
    private JsonObject refresh(JsonObject body) {
        String token = text(body, "refreshToken"); Session session = refreshSessions.remove(token);
        if (session == null || session.revoked) { Session reused = spentRefresh.get(token); if (reused != null) reused.revoked = true; throw new ApiProblem(401, "REAUTH_REQUIRED"); }
        spentRefresh.put(token, session); accessSessions.remove(session.access); session.access = newAccess(); session.refresh = newRefresh(); accessSessions.put(session.access, session); refreshSessions.put(session.refresh, session);
        JsonObject data = new JsonObject(); tokens(data, session); return data;
    }
    private JsonObject tokensJson(Session session) { JsonObject data = new JsonObject(); tokens(data, session); return data; }
    private void tokens(JsonObject data, Session session) { data.addProperty("accessToken", session.access); data.addProperty("refreshToken", session.refresh); data.addProperty("expiresIn", 900); data.addProperty("refreshExpiresIn", 7_776_000); }
    private Session newSession(String nickname) { String access = newAccess(), refresh = newRefresh(); Session session = new Session(nickname, access, refresh); accessSessions.put(access, session); refreshSessions.put(refresh, session); currentSession = session; return session; }
    private String newAccess() { return "lsa_" + randomToken(); }
    private String newRefresh() { return "lsr_" + randomToken(); }
    private String randomToken() { byte[] bytes = new byte[32]; random.nextBytes(bytes); return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes); }

    private Session authenticate(Map<String, String> headers) {
        String header = headers.get("authorization"); if (header == null || !header.startsWith("Bearer ")) throw new ApiProblem(401, "UNAUTHORIZED");
        Session session = accessSessions.get(header.substring(7));
        if (session == null) throw new ApiProblem(401, "UNAUTHORIZED");
        if (session.revoked) throw new ApiProblem(401, "REVOKED");
        return session;
    }

    private JsonObject event(String runId, Map<String, String> headers, String rawBody) {
        authenticate(headers);
        JsonObject body = parseObject(rawBody);
        Set<String> allowed = Set.of("eventId", "type", "targetId");
        for (String key : JsonCompat.keys(body)) if (!allowed.contains(key)) throw new ApiProblem(400, "INVALID_BODY");
        String eventId = text(body, "eventId"), type = text(body, "type");
        try { UUID.fromString(eventId); } catch (RuntimeException invalid) { throw new ApiProblem(400, "INVALID_BODY"); }
        if (!Set.of("start", "heartbeat", "finish", "disconnect").contains(type)) throw new ApiProblem(400, "INVALID_BODY");
        String targetId = body.has("targetId") && body.get("targetId").isJsonPrimitive() ? body.get("targetId").getAsString() : null;
        if (currentRun == null || !currentRun.id.equals(runId)) throw new ApiProblem(404, "RUN_NOT_FOUND");
        Run run = currentRun; String fingerprint = type + "|" + (targetId == null ? "" : targetId);
        Receipt existing = run.receipts.get(eventId);
        if (existing != null) { if (!existing.fingerprint.equals(fingerprint)) throw new ApiProblem(409, "EVENT_ID_CONFLICT"); JsonObject replay = runJson(run); replay.addProperty("eventStatus", existing.resultingStatus); replay.addProperty("replayed", true); return replay; }
        long now = System.currentTimeMillis();
        String previous = run.status;
        if (run.status.equals("finished") || run.status.equals("interrupted")) throw new ApiProblem(409, "INVALID_RUN_TRANSITION");
        if (run.status.equals("running") && run.pausedAtMillis >= 0 && (type.equals("finish") || type.equals("heartbeat"))) throw new ApiProblem(409, "RUN_PAUSED");
        switch (type) {
            case "start" -> {
                if (run.status.equals("issued")) { run.status = "running"; run.startedAtMillis = now; run.revision++; }
                else if (run.status.equals("running")) { if (run.pausedAtMillis >= 0) run.accumulatedPausedMillis += Math.max(0, now - run.pausedAtMillis); run.pausedAtMillis = -1; run.revision++; }
                else throw new ApiProblem(409, "INVALID_RUN_TRANSITION");
            }
            case "heartbeat" -> { if (!run.status.equals("running")) throw new ApiProblem(409, "INVALID_RUN_TRANSITION"); }
            case "disconnect" -> {
                if (run.status.equals("running")) { run.pausedAtMillis = now; run.revision++; }
                else if (run.status.equals("issued")) { run.status = "interrupted"; run.revision++; }
                else throw new ApiProblem(409, "INVALID_RUN_TRANSITION");
            }
            case "finish" -> {
                if (!run.status.equals("running")) throw new ApiProblem(409, "INVALID_RUN_TRANSITION");
                if (targetId == null || !targetId.equals(run.targetId)) throw new ApiProblem(400, "WRONG_TARGET");
                run.finishedElapsedMillis = elapsed(run, now); run.status = "finished"; run.revision++;
            }
            default -> throw new ApiProblem(409, "INVALID_RUN_TRANSITION");
        }
        if (!previous.equals(run.status) || !type.equals("heartbeat")) run.receipts.put(eventId, new Receipt(fingerprint, run.status));
        else run.receipts.put(eventId, new Receipt(fingerprint, run.status));
        JsonObject result = runJson(run); result.addProperty("eventStatus", run.status); result.addProperty("replayed", false); return result;
    }

    private JsonObject reset(String runId, Map<String, String> headers, String rawBody) {
        authenticate(headers);
        JsonObject body = strictBody(rawBody, Set.of("requestId", "reason")); String requestId = text(body, "requestId"), reason = text(body, "reason");
        try { UUID.fromString(requestId); } catch (RuntimeException invalid) { throw new ApiProblem(400, "INVALID_BODY"); }
        if (!reason.equals("death") && !reason.equals("cancel")) throw new ApiProblem(400, "INVALID_BODY");
        String fingerprint = runId + "|" + reason; ResetReceipt existing = resetReceipts.get(requestId);
        if (existing != null) { if (!existing.fingerprint.equals(fingerprint)) throw new ApiProblem(409, "ISSUE_REQUEST_CONFLICT"); JsonObject replay = runJson(existing.result); replay.addProperty("replayed", true); return replay; }
        if (currentRun == null || !currentRun.id.equals(runId)) throw new ApiProblem(404, "RUN_NOT_FOUND");
        if (currentRun.status.equals("finished")) throw new ApiProblem(409, "INVALID_RUN_TRANSITION");
        Run previous = currentRun; Run fresh = new Run(UUID.randomUUID().toString(), new Scenario(previous.address, previous.targetId, previous.targetName, previous.projectName, previous.version)); fresh.revision = previous.revision + 1; currentRun = fresh; resetReceipts.put(requestId, new ResetReceipt(fingerprint, fresh));
        JsonObject result = runJson(fresh); result.addProperty("replayed", false); return result;
    }

    private JsonObject runJson(Run run) {
        JsonObject data = new JsonObject(); data.addProperty("runId", run.id); data.addProperty("address", run.address); data.addProperty("targetId", run.targetId); data.addProperty("targetName", run.targetName); data.addProperty("projectName", run.projectName); data.addProperty("minecraftVersion", run.version); data.addProperty("status", run.status); data.addProperty("elapsedMilliseconds", elapsed(run, System.currentTimeMillis())); data.addProperty("revision", run.revision);
        if (run.status.equals("running") && run.pausedAtMillis >= 0) data.addProperty("pausedAt", Instant.ofEpochMilli(run.pausedAtMillis).toString()); else data.add("pausedAt", JsonNull.INSTANCE);
        if (run.status.equals("finished")) { long seconds = run.finishedElapsedMillis / 1000L; data.addProperty("seconds", seconds); data.addProperty("durationSeconds", seconds); } return data;
    }
    private static long elapsed(Run run, long now) {
        if (run.status.equals("finished")) return Math.max(0, run.finishedElapsedMillis);
        if (run.startedAtMillis == 0) return 0;
        long end = run.pausedAtMillis >= 0 ? run.pausedAtMillis : now;
        return Math.max(0, end - run.startedAtMillis - run.accumulatedPausedMillis);
    }

    private static JsonObject parseObject(String raw) { try { JsonElement parsed = JsonCompat.parse(raw); if (!parsed.isJsonObject()) throw new IllegalArgumentException(); return parsed.getAsJsonObject(); } catch (RuntimeException invalid) { throw new ApiProblem(400, "INVALID_JSON"); } }
    private static JsonObject strictBody(String raw, Set<String> required) { JsonObject object = parseObject(raw); if (!JsonCompat.keys(object).equals(required)) throw new ApiProblem(400, "INVALID_BODY"); return object; }
    private static String text(JsonObject object, String key) { JsonElement value = object.get(key); if (value == null || !value.isJsonPrimitive() || !value.getAsJsonPrimitive().isString() || value.getAsString().isBlank()) throw new ApiProblem(400, "INVALID_BODY"); return value.getAsString(); }
}
