package com.libriumteam.speedruns_mod;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.google.gson.JsonObject;
import com.libriumteam.speedruns_mod.JsonCompat;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class RealtimePolicyTest {
    private static final String EVENT_ID = "4a86d9a6-88cb-4ec0-99e4-32e82376a8d4";
    private static final String COMMAND_ID = "c3f7b66d-5648-4a0a-8d03-2f378c9ac8cc";
    private static final String VALID = "{\"v\":1,\"type\":\"run.changed\",\"eventId\":\"" + EVENT_ID + "\",\"ts\":\"2026-12-23T00:00:00Z\",\"data\":{\"runId\":\"r1\",\"revision\":2,\"status\":\"issued\"}}";

    @Test @DisplayName("WS protocol valid event keeps data and envelope")
    void validEvent() {
        var event = RealtimeProtocol.parseServer(VALID);
        assertNotNull(event);
        assertEquals(1, event.version());
        assertEquals("run.changed", event.type());
        assertEquals(EVENT_ID, event.eventId());
        assertEquals(2, event.data().get("revision").getAsLong());
        assertNotNull(RealtimeProtocol.parseServer(VALID.replace("run.changed", "future.optional_event")), "new server event types are forwarded for safe ignoring");
    }

    @ParameterizedTest @ValueSource(strings = {
        "", "not-json", "[]", "null", "{}",
        "{\"v\":2,\"type\":\"run.changed\",\"eventId\":\"4a86d9a6-88cb-4ec0-99e4-32e82376a8d4\",\"ts\":\"2026-12-23T00:00:00Z\",\"data\":{}}",
        "{\"v\":1.5,\"type\":\"run.changed\",\"eventId\":\"4a86d9a6-88cb-4ec0-99e4-32e82376a8d4\",\"ts\":\"2026-12-23T00:00:00Z\",\"data\":{}}",
        "{\"v\":1,\"type\":\"BAD TYPE\",\"eventId\":\"4a86d9a6-88cb-4ec0-99e4-32e82376a8d4\",\"ts\":\"2026-12-23T00:00:00Z\",\"data\":{}}",
        "{\"v\":1,\"type\":\"run.changed\",\"eventId\":\"e1\",\"ts\":\"2026-12-23T00:00:00Z\",\"data\":{}}",
        "{\"v\":1,\"type\":\"run.changed\",\"eventId\":\"4a86d9a6-88cb-4ec0-99e4-32e82376a8d4\",\"ts\":\"yesterday\",\"data\":{}}",
        "{\"v\":1,\"type\":\"run.changed\",\"eventId\":\"4a86d9a6-88cb-4ec0-99e4-32e82376a8d4\",\"ts\":\"2026-12-23T00:00:00Z\",\"data\":[]}",
        "{\"v\":1,\"type\":\"run.changed\",\"eventId\":\"4a86d9a6-88cb-4ec0-99e4-32e82376a8d4\",\"ts\":\"2026-12-23T00:00:00Z\",\"data\":{},\"extra\":true}"
    }) @DisplayName("WS protocol rejects malformed, unknown-version and non-strict envelopes")
    void rejectsInvalid(String raw) { assertNull(RealtimeProtocol.parseServer(raw)); }

    @Test @DisplayName("WS protocol enforces 8 KiB in UTF-8 bytes")
    void enforcesByteLimit() {
        String padding = "Ж".repeat(4_096); // 8192 UTF-8 bytes before JSON syntax pushes it over the limit
        String raw = "{\"v\":1,\"type\":\"run.changed\",\"eventId\":\"" + EVENT_ID + "\",\"ts\":\"2026-12-23T00:00:00Z\",\"data\":{\"x\":\"" + padding + "\"}}";
        assertTrue(raw.length() < RealtimeProtocol.MAX_MESSAGE_CHARS);
        assertNull(RealtimeProtocol.parseServer(raw));
        assertNull(RealtimeProtocol.parseServer("x".repeat(RealtimeProtocol.MAX_MESSAGE_CHARS + 1)));
    }

    @Test @DisplayName("WS client hello is strict and preserves Cyrillic device names")
    void hello() {
        JsonObject hello = JsonCompat.parse(RealtimeProtocol.clientHello("test-version", "1.0.2", "  Домашний ПК  ")).getAsJsonObject();
        assertEquals(java.util.Set.of("v", "type", "data"), JsonCompat.keys(hello));
        assertEquals(1, hello.get("v").getAsInt());
        assertEquals("client.hello", hello.get("type").getAsString());
        JsonObject data = hello.getAsJsonObject("data");
        assertEquals(java.util.Set.of("minecraftVersion", "modVersion", "deviceName"), JsonCompat.keys(data));
        assertEquals("Домашний ПК", data.get("deviceName").getAsString());
        assertThrows(IllegalArgumentException.class, () -> RealtimeProtocol.clientHello("", "1.0.2", "PC"));
        assertThrows(IllegalArgumentException.class, () -> RealtimeProtocol.clientHello("test-version", "bad version!", "PC"));
        assertThrows(IllegalArgumentException.class, () -> RealtimeProtocol.clientHello("test-version", "1.0.2", " "));
        assertThrows(IllegalArgumentException.class, () -> RealtimeProtocol.clientHello("test-version", "1.0.2", "a\nb"));
        assertThrows(IllegalArgumentException.class, () -> RealtimeProtocol.clientHello("test-version", "1.0.2", "x".repeat(65)));
    }

    @Test @DisplayName("WS command acknowledgements are strict")
    void acknowledgements() {
        for (String status : new String[] {"opened", "notified", "rejected"}) {
            JsonObject ack = JsonCompat.parse(RealtimeProtocol.commandAck(COMMAND_ID, status, null)).getAsJsonObject();
            assertEquals("client.command_ack", ack.get("type").getAsString());
            assertEquals(COMMAND_ID, ack.getAsJsonObject("data").get("commandId").getAsString());
            assertEquals(status, ack.getAsJsonObject("data").get("status").getAsString());
            assertFalse(ack.getAsJsonObject("data").has("code"));
        }
        assertTrue(RealtimeProtocol.commandAck(COMMAND_ID, "rejected", "BAD_STATE").contains("BAD_STATE"));
        assertThrows(IllegalArgumentException.class, () -> RealtimeProtocol.commandAck("cmd", "opened", null));
        assertThrows(IllegalArgumentException.class, () -> RealtimeProtocol.commandAck(COMMAND_ID, "unknown", null));
        assertThrows(IllegalArgumentException.class, () -> RealtimeProtocol.commandAck(COMMAND_ID, "rejected", "LOWERCASE"));
    }

    @Test @DisplayName("Realtime reconnect backoff is exponential, bounded and jittered")
    void backoff() {
        assertEquals(500, RealtimeBackoff.delayMillis(0, 0.0));
        assertEquals(1_000, RealtimeBackoff.delayMillis(0, 1.0));
        assertEquals(RealtimeBackoff.delayMillis(50, 0.0), 15_000);
        assertEquals(RealtimeBackoff.delayMillis(50, 1.0), 30_000);
        assertTrue(RealtimeBackoff.delayMillis(3, 1.0) > RealtimeBackoff.delayMillis(2, 1.0));
        assertEquals(RealtimeBackoff.delayMillis(0, Double.NaN), 750);
        assertEquals(RealtimeBackoff.delayMillis(-4, Double.POSITIVE_INFINITY), 750);
        for (int attempt = 0; attempt < 20; attempt++) {
            for (double jitter : new double[] {0.0, 0.25, 0.5, 1.0}) {
                long delay = RealtimeBackoff.delayMillis(attempt, jitter);
                assertTrue(delay >= 500 && delay <= 30_000, "aggressive reconnect delay must stay bounded");
            }
        }
    }

    @Test @DisplayName("Realtime event-id cache is bounded and revisions are monotonic")
    void deduplication() {
        var dedupe = new RealtimeDeduplicator(2);
        assertTrue(dedupe.accept("a"));
        assertFalse(dedupe.accept("a"));
        assertFalse(dedupe.accept(null));
        assertFalse(dedupe.accept(" "));
        assertTrue(dedupe.accept("b") && dedupe.accept("c"));
        assertEquals(2, dedupe.size());
        assertThrows(IllegalArgumentException.class, () -> new RealtimeDeduplicator(0));
        assertTrue(RealtimeDeduplicator.revisionIsNew("run-a", 4, "run-a", 5));
        assertFalse(RealtimeDeduplicator.revisionIsNew("run-a", 5, "run-a", 5));
        assertFalse(RealtimeDeduplicator.revisionIsNew("run-a", 5, "run-a", 4));
        assertTrue(RealtimeDeduplicator.revisionIsNew("run-a", 5, "run-b", 1));
        assertTrue(RealtimeDeduplicator.revisionIsNew(null, -1, "run-c", 0));
        for (int i = 0; i < 1000; i++) dedupe.accept("id-" + i);
        assertEquals(2, dedupe.size());
    }

    @Test @DisplayName("Realtime assignment and command reactions cover every screen context")
    void uiPolicy() {
        assertEquals(RealtimeUiPolicy.AssignmentReaction.OPEN_RUN_SCREEN, RealtimeUiPolicy.onAssignment(RealtimeUiPolicy.ScreenContext.TITLE, false));
        assertEquals(RealtimeUiPolicy.AssignmentReaction.UPDATE_IN_PLACE, RealtimeUiPolicy.onAssignment(RealtimeUiPolicy.ScreenContext.RUN_SCREEN, false));
        assertEquals(RealtimeUiPolicy.AssignmentReaction.UPDATE_IN_PLACE, RealtimeUiPolicy.onAssignment(RealtimeUiPolicy.ScreenContext.LIBRIUM_MENU, false));
        assertEquals(RealtimeUiPolicy.AssignmentReaction.HUD_NOTIFICATION, RealtimeUiPolicy.onAssignment(RealtimeUiPolicy.ScreenContext.GAMEPLAY, false));
        assertEquals(RealtimeUiPolicy.AssignmentReaction.STORE_ONLY, RealtimeUiPolicy.onAssignment(RealtimeUiPolicy.ScreenContext.OTHER, false));
        for (var context : RealtimeUiPolicy.ScreenContext.values()) assertEquals(RealtimeUiPolicy.AssignmentReaction.STORE_ONLY, RealtimeUiPolicy.onAssignment(context, true));
        assertEquals(RealtimeUiPolicy.CommandReaction.OPEN_RUN_SCREEN, RealtimeUiPolicy.onOpenCommand(RealtimeUiPolicy.ScreenContext.TITLE, true));
        assertEquals(RealtimeUiPolicy.CommandReaction.OPEN_RUN_SCREEN, RealtimeUiPolicy.onOpenCommand(RealtimeUiPolicy.ScreenContext.RUN_SCREEN, true));
        assertEquals(RealtimeUiPolicy.CommandReaction.OPEN_RUN_SCREEN, RealtimeUiPolicy.onOpenCommand(RealtimeUiPolicy.ScreenContext.LIBRIUM_MENU, true));
        assertEquals(RealtimeUiPolicy.CommandReaction.NOTIFY, RealtimeUiPolicy.onOpenCommand(RealtimeUiPolicy.ScreenContext.GAMEPLAY, true));
        assertEquals(RealtimeUiPolicy.CommandReaction.NOTIFY, RealtimeUiPolicy.onOpenCommand(RealtimeUiPolicy.ScreenContext.OTHER, true));
        assertEquals(RealtimeUiPolicy.CommandReaction.REJECT, RealtimeUiPolicy.onOpenCommand(RealtimeUiPolicy.ScreenContext.TITLE, false));
    }

    @Test @DisplayName("Realtime states distinguish retry from explicit re-authentication")
    void states() {
        assertTrue(RealtimeState.CONNECTED.message().contains("Подключено"));
        assertTrue(RealtimeState.SESSION_SUPERSEDED.action().contains("Подключить"));
        assertEquals(RealtimeState.MANUAL_SYNC, RealtimeState.handshakeFallback(404));
        assertEquals(RealtimeState.MANUAL_SYNC, RealtimeState.handshakeFallback(405));
        assertEquals(RealtimeState.INCOMPATIBLE_CLIENT, RealtimeState.handshakeFallback(426));
        assertNull(RealtimeState.handshakeFallback(503));
        assertTrue(RealtimeState.MANUAL_SYNC.canRetry());
        assertTrue(RealtimeState.SYNC_FAILED.canRetry());
        assertTrue(RealtimeState.DISCONNECTED.canRetry());
        assertFalse(RealtimeState.AUTH_EXPIRED.canRetry());
        assertFalse(RealtimeState.SESSION_SUPERSEDED.canRetry());
    }
}
