package com.libriumteam.speedruns_mod.testprofile;

import com.google.gson.JsonObject;
import java.io.IOException;
import java.util.List;

/** Wraps the existing loopback HTTP fixture with the test-only WebSocket frontend. */
final class RealtimeProfileFixture implements AutoCloseable {
    private final TestProfileFixture http;
    private final RealtimeTestFrontend frontend;

    RealtimeProfileFixture(int requestedPort, boolean webSocketEnabled) throws IOException {
        this.http = new TestProfileFixture();
        this.frontend = new RealtimeTestFrontend(requestedPort, http, webSocketEnabled);
    }

    int port() { return frontend.port(); }
    TestProfileFixture delegate() { return http; }
    RealtimeTestFrontend frontend() { return frontend; }
    void setWebSocketEnabled(boolean enabled) { frontend.setWebSocketEnabled(enabled); }
    void setWebSocketDisabled() { frontend.setWebSocketEnabled(false); }

    synchronized String latestUserCode() { return http.latestUserCode(); }
    synchronized String latestDeviceCode() { return http.latestDeviceCode(); }
    synchronized void approve() { http.approve(); }
    synchronized TestProfileFixture.Run currentRun() { return http.currentRun(); }
    synchronized TestProfileFixture.Run issueRun(String address, String targetId, String targetName, String projectName, String version) {
        return http.issueRun(address, targetId, targetName, projectName, version);
    }
    synchronized List<TestProfileFixture.RecordedRequest> requests() { return http.requests(); }
    synchronized int requestCount(String pathSuffix) { return http.requestCount(pathSuffix); }
    synchronized List<TestProfileFixture.RecordedRequest> requestsMatching(String pathSuffix) {
        return http.requestsMatching(pathSuffix);
    }
    synchronized void revokeSession() { http.revokeSession(); }
    synchronized boolean containsCredential(String text) { return http.containsCredential(text); }
    synchronized boolean matchesRefreshToken(String value) { return http.matchesRefreshToken(value); }

    String configJson() {
        JsonObject root = new JsonObject();
        root.addProperty("site", "http://127.0.0.1:" + port());
        root.addProperty("api", "http://127.0.0.1:" + port() + "/speedruns");
        root.addProperty("refreshToken", "");
        return root.toString();
    }

    @Override public void close() {
        try { frontend.close(); } catch (RuntimeException ignored) { }
        try { http.close(); } catch (RuntimeException ignored) { }
    }
}
