package com.libriumteam.speedruns_mod;

import com.google.gson.JsonParser;

/** Standalone checks for realtime protocol, reconnect, dedupe and GUI reaction rules. */
public final class RealtimePolicyTest {
    private static void check(boolean value, String message) {
        if (!value) throw new AssertionError(message);
    }

    public static void main(String[] args) {
        check(RealtimeBackoff.delayMillis(0, 0.0) == 500, "The first retry must have a lower jitter bound");
        check(RealtimeBackoff.delayMillis(0, 1.0) == 1_000, "The first retry must have an upper jitter bound");
        check(RealtimeBackoff.delayMillis(3, 1.0) > RealtimeBackoff.delayMillis(2, 1.0), "Backoff must grow exponentially");
        check(RealtimeBackoff.delayMillis(50, 1.0) == 30_000, "Backoff must be capped");
        check(RealtimeBackoff.delayMillis(1, Double.NaN) >= 900, "Non-finite jitter must be safe");

        var dedupe = new RealtimeDeduplicator(2);
        check(dedupe.accept("a"), "A new event id must be accepted");
        check(!dedupe.accept("a"), "A duplicate event id must be ignored");
        check(dedupe.accept("b") && dedupe.accept("c"), "The cache must accept new ids up to capacity");
        check(dedupe.size() == 2, "The event cache must stay bounded");
        check(RealtimeDeduplicator.revisionIsNew("run-a", 4, "run-a", 5), "A newer revision must notify");
        check(!RealtimeDeduplicator.revisionIsNew("run-a", 5, "run-a", 5), "The same revision must not notify twice");
        check(RealtimeDeduplicator.revisionIsNew("run-a", 5, "run-b", 1), "A new run id must notify");

        var ui = RealtimeUiPolicy.ScreenContext.class;
        check(RealtimeUiPolicy.onAssignment(RealtimeUiPolicy.ScreenContext.TITLE, false) == RealtimeUiPolicy.AssignmentReaction.OPEN_RUN_SCREEN, "Title screen may open the run screen");
        check(RealtimeUiPolicy.onAssignment(RealtimeUiPolicy.ScreenContext.RUN_SCREEN, false) == RealtimeUiPolicy.AssignmentReaction.UPDATE_IN_PLACE, "An open run screen must update in place");
        check(RealtimeUiPolicy.onAssignment(RealtimeUiPolicy.ScreenContext.LIBRIUM_MENU, false) == RealtimeUiPolicy.AssignmentReaction.UPDATE_IN_PLACE, "The Librium menu must refresh in place");
        check(RealtimeUiPolicy.onAssignment(RealtimeUiPolicy.ScreenContext.GAMEPLAY, false) == RealtimeUiPolicy.AssignmentReaction.HUD_NOTIFICATION, "Gameplay must only receive a HUD notification");
        check(RealtimeUiPolicy.onAssignment(RealtimeUiPolicy.ScreenContext.OTHER, false) == RealtimeUiPolicy.AssignmentReaction.STORE_ONLY, "Other modal screens must not be covered");
        check(RealtimeUiPolicy.onAssignment(RealtimeUiPolicy.ScreenContext.TITLE, true) == RealtimeUiPolicy.AssignmentReaction.STORE_ONLY, "An active run must not be interrupted");
        check(RealtimeUiPolicy.onOpenCommand(RealtimeUiPolicy.ScreenContext.TITLE, true) == RealtimeUiPolicy.CommandReaction.OPEN_RUN_SCREEN, "The title screen may open a requested run");
        check(RealtimeUiPolicy.onOpenCommand(RealtimeUiPolicy.ScreenContext.GAMEPLAY, true) == RealtimeUiPolicy.CommandReaction.NOTIFY, "Gameplay requires a non-blocking command notification");
        check(RealtimeUiPolicy.onOpenCommand(RealtimeUiPolicy.ScreenContext.TITLE, false) == RealtimeUiPolicy.CommandReaction.REJECT, "A stale command must be rejected");

        String raw = "{\"v\":1,\"type\":\"run.changed\",\"eventId\":\"e1\",\"ts\":\"2026-12-23T00:00:00Z\",\"data\":{\"runId\":\"r1\",\"revision\":2,\"status\":\"issued\"}}";
        var event = RealtimeProtocol.parseServer(raw);
        check(event != null && event.version() == 1 && event.type().equals("run.changed"), "A valid server event must parse");
        check(event.data().get("revision").getAsLong() == 2, "Event data must be readable");
        check(RealtimeProtocol.parseServer(raw.replace("\"v\":1", "\"v\":2")) == null, "Unknown protocol versions must be rejected");
        check(RealtimeProtocol.parseServer("not-json") == null, "Malformed JSON must be rejected");
        var hello = JsonParser.parseString(RealtimeProtocol.clientHello("26.3", "1.0.2", "Домашний ПК")).getAsJsonObject();
        check(hello.get("v").getAsInt() == 1 && hello.get("type").getAsString().equals("client.hello"), "Hello must use the common envelope");
        check(hello.getAsJsonObject("data").get("deviceName").getAsString().equals("Домашний ПК"), "Hello must preserve Cyrillic device names");
        check(RealtimeProtocol.commandAck("cmd", "rejected", "BAD_STATE").contains("client.command_ack"), "Command acknowledgements must be encodable");
        check(RealtimeState.CONNECTED.message().contains("Подключено"), "States must expose human-readable Russian messages");
        check(RealtimeState.SESSION_SUPERSEDED.action().contains("Подключить"), "Superseded sessions require an explicit action");
        check(RealtimeState.handshakeFallback(404) == RealtimeState.MANUAL_SYNC, "An older server must allow manual assignment sync");
        check(RealtimeState.handshakeFallback(405) == RealtimeState.MANUAL_SYNC, "A proxy without upgrade support must allow manual assignment sync");
        check(RealtimeState.handshakeFallback(426) == RealtimeState.INCOMPATIBLE_CLIENT, "Only an explicit upgrade status can ask for an update");
        check(RealtimeState.handshakeFallback(503) == null, "A temporary outage must be handled by reconnect policy");
        check(RealtimeState.MANUAL_SYNC.canRetry(), "Users must be able to retry after realtime is enabled");
    }
}
