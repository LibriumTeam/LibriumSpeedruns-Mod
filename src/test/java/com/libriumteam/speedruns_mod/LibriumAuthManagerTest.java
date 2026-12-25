package com.libriumteam.speedruns_mod;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

class LibriumAuthManagerTest {
    private final AtomicLong now = new AtomicLong(1_000_000L);
    private final LibriumAuthManager auth = new LibriumAuthManager(now::get);
    private static final LibriumAuthManager.DeviceCode CODE = new LibriumAuthManager.DeviceCode("device-secret", "AB12CD34", "/speedruns/connect", 600, 5);
    private static final LibriumAuthManager.Tokens TOKENS = new LibriumAuthManager.Tokens("access-1", "refresh-1", 900, 7_776_000);

    private void awaiting() {
        long gen = auth.beginDeviceAuthorization();
        assertTrue(auth.receiveDeviceCode(gen, CODE));
    }

    private LibriumAuthManager.PollTicket pollAt(long offsetMillis, boolean force) {
        now.addAndGet(offsetMillis);
        return auth.beginPoll(force);
    }

    @Test @Tag("AUTH-01") @DisplayName("AUTH-01 initial state is unauthenticated")
    void initialUnauthenticated() {
        assertEquals(LibriumAuthManager.State.UNAUTHENTICATED, auth.state());
        assertFalse(auth.hasStoredSession());
        assertFalse(auth.accessTokenUsable());
        assertNull(auth.challenge());
    }

    @Test @Tag("AUTH-02") @DisplayName("AUTH-02 device code is received")
    void receivesCode() {
        long generation = auth.beginDeviceAuthorization();
        assertTrue(generation > 0);
        assertEquals(LibriumAuthManager.State.REQUESTING_CODE, auth.state());
        assertTrue(auth.receiveDeviceCode(generation, CODE));
        assertEquals(LibriumAuthManager.State.AWAITING_APPROVAL, auth.state());
        assertEquals("AB12CD34", auth.challenge().userCode());
        assertEquals("device-secret", auth.challenge().deviceCode());
        assertEquals(now.get() + 5_000, auth.challenge().nextPollAtMillis());
        assertEquals(now.get() + 600_000, auth.challenge().expiresAtMillis());
    }

    @Test @Tag("AUTH-03") @DisplayName("AUTH-03 waiting respects interval and exposes one in-flight poll")
    void waitsAndPolls() {
        awaiting();
        assertNull(auth.beginPoll(false), "first scheduled poll is not due yet");
        var ticket = pollAt(5_000, false);
        assertNotNull(ticket);
        assertEquals("device-secret", ticket.deviceCode());
        assertNull(auth.beginPoll(true), "overlapping polling is forbidden");
        assertTrue(auth.completePoll(ticket, LibriumAuthManager.PollResult.pending()));
        assertEquals(LibriumAuthManager.State.AWAITING_APPROVAL, auth.state());
        now.addAndGet(5_000);
        assertTrue(auth.completePoll(auth.beginPoll(false), LibriumAuthManager.PollResult.pending()), "a later interval can poll again");
    }

    @Test @Tag("AUTH-04") @DisplayName("AUTH-04 approval stores a usable session")
    void approves() {
        awaiting();
        var ticket = pollAt(5_000, false);
        assertTrue(auth.completePoll(ticket, LibriumAuthManager.PollResult.approved(TOKENS)));
        assertEquals(LibriumAuthManager.State.AUTHENTICATED, auth.state());
        assertTrue(auth.hasStoredSession());
        assertTrue(auth.accessTokenUsable());
        assertNull(auth.challenge());
        assertFalse(auth.needsAccessRefresh());
    }

    @Test @Tag("AUTH-05") @DisplayName("AUTH-05 code expiry is enforced locally and by the server")
    void expires() {
        awaiting();
        now.addAndGet(600_000);
        assertNull(auth.beginPoll(true));
        assertEquals(LibriumAuthManager.State.EXPIRED, auth.state());
        assertFalse(auth.hasStoredSession());

        LibriumAuthManager other = new LibriumAuthManager(now::get);
        long gen = other.beginDeviceAuthorization();
        other.receiveDeviceCode(gen, CODE);
        var ticket = other.beginPoll(true);
        assertTrue(other.completePoll(ticket, LibriumAuthManager.PollResult.expired()));
        assertEquals(LibriumAuthManager.State.EXPIRED, other.state());
    }

    @Test @Tag("AUTH-06") @DisplayName("AUTH-06 denied pairing leaves no session")
    void denied() {
        awaiting();
        var ticket = pollAt(5_000, false);
        assertTrue(auth.completePoll(ticket, LibriumAuthManager.PollResult.denied()));
        assertEquals(LibriumAuthManager.State.DENIED, auth.state());
        assertFalse(auth.hasStoredSession());
        assertEquals("DENIED", auth.lastError());
    }

    @Test @Tag("AUTH-07") @DisplayName("AUTH-07 user cancellation clears the challenge")
    void cancellation() {
        awaiting();
        auth.cancelDeviceAuthorization();
        assertEquals(LibriumAuthManager.State.CANCELLED, auth.state());
        assertNull(auth.challenge());
        assertNull(auth.beginPoll(true));
        assertFalse(auth.hasStoredSession());
    }

    @Test @Tag("AUTH-08") @DisplayName("AUTH-08 late approval after cancellation is ignored")
    void ignoresLateApproval() {
        awaiting();
        var ticket = pollAt(5_000, false);
        auth.cancelDeviceAuthorization();
        assertFalse(auth.completePoll(ticket, LibriumAuthManager.PollResult.approved(TOKENS)));
        assertEquals(LibriumAuthManager.State.CANCELLED, auth.state());
        assertFalse(auth.hasStoredSession());

        long newGeneration = auth.beginDeviceAuthorization();
        assertFalse(auth.receiveDeviceCode(newGeneration - 1, CODE), "an old code response cannot attach to a new request");
        assertEquals(LibriumAuthManager.State.REQUESTING_CODE, auth.state());
        assertTrue(auth.receiveDeviceCode(newGeneration, CODE));
    }

    @Test @Tag("AUTH-09") @DisplayName("AUTH-09 refresh rotates both tokens and extends access")
    void rotatesTokens() {
        awaiting();
        assertTrue(auth.completePoll(auth.beginPoll(true), LibriumAuthManager.PollResult.approved(TOKENS)));
        now.addAndGet(850_000);
        assertTrue(auth.needsAccessRefresh());
        assertTrue(auth.accessTokenUsable(), "five-minute window still has access");
        var rotated = new LibriumAuthManager.Tokens("access-2", "refresh-2", 900, 8_000_000);
        assertTrue(auth.rotateTokens(rotated));
        assertEquals(LibriumAuthManager.State.AUTHENTICATED, auth.state());
        assertFalse(auth.needsAccessRefresh());
        assertTrue(auth.accessTokenUsable());
    }

    @Test @Tag("AUTH-10") @DisplayName("AUTH-10 expired or revoked authorization ends the session")
    void expiryOrRevocation() {
        awaiting();
        auth.completePoll(auth.beginPoll(true), LibriumAuthManager.PollResult.approved(TOKENS));
        auth.accessExpired();
        assertEquals(LibriumAuthManager.State.EXPIRED, auth.state());
        assertFalse(auth.hasStoredSession());
        assertFalse(auth.accessTokenUsable());

        LibriumAuthManager revoked = new LibriumAuthManager(now::get);
        long gen = revoked.beginDeviceAuthorization();
        revoked.receiveDeviceCode(gen, CODE);
        revoked.completePoll(revoked.beginPoll(true), LibriumAuthManager.PollResult.approved(TOKENS));
        revoked.revoked("logged_out");
        assertEquals(LibriumAuthManager.State.REVOKED, revoked.state());
        assertEquals("logged_out", revoked.lastError());
        assertFalse(revoked.hasStoredSession());
    }

    @Test @Tag("AUTH-11") @DisplayName("AUTH-11 session is restored after process restart")
    void restoresAfterRestart() {
        assertTrue(auth.restore(TOKENS));
        assertEquals(LibriumAuthManager.State.AUTHENTICATED, auth.state());
        assertTrue(auth.hasStoredSession());
        assertTrue(auth.accessTokenUsable());
        LibriumAuthManager restarted = new LibriumAuthManager(now::get);
        assertTrue(restarted.restore(TOKENS));
        assertTrue(restarted.hasStoredSession());

        assertFalse(new LibriumAuthManager(now::get).restore(null));
    }

    @Test @Tag("AUTH-12") @DisplayName("AUTH-12 logout clears tokens and pending work")
    void logsOut() {
        auth.restore(TOKENS);
        auth.logout();
        assertEquals(LibriumAuthManager.State.UNAUTHENTICATED, auth.state());
        assertFalse(auth.hasStoredSession());
        assertNull(auth.challenge());
        assertFalse(auth.accessTokenUsable());
        long gen = auth.beginDeviceAuthorization();
        assertTrue(auth.receiveDeviceCode(gen, CODE));
        auth.cancelDeviceAuthorization();
        assertTrue(auth.restore(TOKENS), "a new session can be established after logout");
    }

    @Test @Tag("AUTH-13") @DisplayName("AUTH-13 conflicting pairing requests are rejected")
    void preventsConflicts() {
        long first = auth.beginDeviceAuthorization();
        assertEquals(-1, auth.beginDeviceAuthorization(), "a code request in flight blocks another");
        assertFalse(auth.receiveDeviceCode(first + 1, CODE), "stale generation is rejected");
        assertTrue(auth.receiveDeviceCode(first, CODE));
        assertEquals(-1, auth.beginDeviceAuthorization(), "an awaiting challenge blocks replacement");
        var ticket = pollAt(5_000, false);
        assertNotNull(ticket);
        assertNull(auth.beginPoll(true));
        assertFalse(auth.completePoll(new LibriumAuthManager.PollTicket(first + 1, "device-secret"), LibriumAuthManager.PollResult.approved(TOKENS)));
        assertEquals(LibriumAuthManager.State.AWAITING_APPROVAL, auth.state());
        assertTrue(auth.completePoll(ticket, LibriumAuthManager.PollResult.approved(TOKENS)));
        assertEquals(-1, auth.beginDeviceAuthorization(), "authenticated session is not silently replaced");
    }

    @Test @Tag("AUTH-14") @DisplayName("AUTH-14 device limit is a terminal, actionable outcome")
    void handlesDeviceLimit() {
        awaiting();
        var ticket = pollAt(5_000, false);
        assertTrue(auth.completePoll(ticket, LibriumAuthManager.PollResult.deviceLimit()));
        assertEquals(LibriumAuthManager.State.DEVICE_LIMIT_REACHED, auth.state());
        assertEquals("DEVICE_LIMIT_REACHED", auth.lastError());
        assertFalse(auth.hasStoredSession());

        LibriumAuthManager requestFailure = new LibriumAuthManager(now::get);
        long gen = requestFailure.beginDeviceAuthorization();
        assertTrue(requestFailure.failDeviceCodeRequest(gen, "DEVICE_LIMIT_REACHED"));
        assertEquals(LibriumAuthManager.State.DEVICE_LIMIT_REACHED, requestFailure.state());
        assertTrue(requestFailure.beginDeviceAuthorization() > 0, "limit can be retried after freeing a device");
    }
}
