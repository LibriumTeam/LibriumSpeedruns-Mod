package com.libriumteam.speedruns_mod;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

class ConnectionTransitionPolicyTest {
    private ConnectionTransitionPolicy policy;
    @BeforeEach void createPolicy() { policy = new ConnectionTransitionPolicy(); }

    @Test @Tag("CON-01") @DisplayName("CON-01 normal connection keeps run active")
    void normalConnection() { assertFalse(policy.shouldPause(true, false, false, 1_000)); }

    @Test @Tag("CON-02") @DisplayName("CON-02 exit to title pauses")
    void exitToTitle() {
        assertFalse(policy.shouldPause(true, false, false, 1_000));
        assertTrue(policy.shouldPause(false, true, false, 1_100));
    }

    @Test @Tag("CON-03") @DisplayName("CON-03 exit to server list pauses")
    void exitToServerList() {
        assertFalse(policy.shouldPause(false, false, true, 100));
        assertTrue(policy.shouldPause(false, true, false, 200));
    }

    @Test @Tag("CON-04") @DisplayName("CON-04 brief missing world during transfer does not pause")
    void briefWorldAbsence() {
        assertFalse(policy.shouldPause(false, false, false, 1_000));
        assertFalse(policy.shouldPause(false, false, false, 5_000));
        assertFalse(policy.shouldPause(false, false, true, 6_000));
    }

    @Test @Tag("CON-05") @DisplayName("CON-05 dimension transfer is continuous")
    void dimensionTransition() {
        assertFalse(policy.shouldPause(true, false, false, 1_000));
        for (long t = 1_050; t <= 3_000; t += 50) assertFalse(policy.shouldPause(false, false, false, t));
        assertFalse(policy.shouldPause(true, false, false, 3_050));
    }

    @Test @Tag("CON-06") @DisplayName("CON-06 proxy transfer within grace is not a pause")
    void proxyTransfer() {
        assertFalse(policy.shouldPause(false, false, true, 10_000));
        assertFalse(policy.shouldPause(false, false, true, 12_999));
        assertFalse(policy.shouldPause(true, false, false, 13_000));
    }

    @Test @Tag("CON-07") @DisplayName("CON-07 prolonged disconnect pauses after grace")
    void prolongedDisconnect() {
        assertFalse(policy.shouldPause(false, false, true, 2_000));
        assertFalse(policy.shouldPause(false, false, true, 4_500));
        assertTrue(policy.shouldPause(false, false, true, 5_000));
    }

    @Test @Tag("CON-08") @DisplayName("CON-08 restored connection resets grace state")
    void restoredConnection() {
        assertFalse(policy.shouldPause(false, false, true, 2_000));
        assertTrue(policy.shouldPause(false, false, true, 5_000));
        assertFalse(policy.shouldPause(true, false, false, 5_100), "restoration resumes activity");
        assertFalse(policy.shouldPause(false, false, true, 6_000), "a later disconnect starts a new grace period");
        assertFalse(policy.shouldPause(false, false, true, 8_999));
        assertTrue(policy.shouldPause(false, false, true, 9_000));
    }

    @Test @Tag("CON-09") @DisplayName("CON-09 disconnect grace boundary is exactly 3000 ms")
    void boundary() {
        assertFalse(policy.shouldPause(false, false, true, 1_000));
        assertFalse(policy.shouldPause(false, false, true, 3_999));
        assertTrue(policy.shouldPause(false, false, true, 4_000));
    }
}
