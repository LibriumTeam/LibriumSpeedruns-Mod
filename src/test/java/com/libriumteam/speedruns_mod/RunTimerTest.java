package com.libriumteam.speedruns_mod;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class RunTimerTest {
    private final AtomicLong nanos = new AtomicLong(10_000_000_000L);
    private RunTimer timer;

    @BeforeEach void createTimer() { timer = new RunTimer(nanos::get); }
    private void advanceMillis(long millis) { nanos.addAndGet(millis * 1_000_000L); }

    @Test @Tag("TIME-01") @DisplayName("TIME-01 timer is not confirmed before backend acknowledgement")
    void pendingUntilConfirmed() {
        timer.beginPending();
        assertFalse(timer.isConfirmed());
        assertFalse(timer.isRunning());
        advanceMillis(30_000);
        assertEquals(0, timer.elapsedMillis());
        assertEquals("00:00:00", timer.formattedElapsed());
    }

    @Test @Tag("TIME-02") @DisplayName("TIME-02 confirmed start applies the initial server value")
    void initialValue() {
        timer.beginPending();
        assertEquals(0, timer.confirmStart(0));
        assertTrue(timer.isConfirmed());
        assertEquals(0, timer.elapsedMillis());
        RunTimer resumed = new RunTimer(nanos::get);
        assertEquals(12_500, resumed.confirmStart(12_500));
        assertEquals(12_500, resumed.elapsedMillis());
    }

    @Test @Tag("TIME-03") @DisplayName("TIME-03 elapsed time advances monotonically")
    void increases() {
        timer.confirmStart(0);
        advanceMillis(1_234);
        assertEquals(1_234, timer.elapsedMillis());
        advanceMillis(8_766);
        assertEquals(10_000, timer.elapsedMillis());
        assertEquals("00:00:10", timer.formattedElapsed());
    }

    @Test @Tag("TIME-04") @DisplayName("TIME-04 timer reconciles with authoritative server elapsed time")
    void synchronizes() {
        timer.confirmStart(0);
        advanceMillis(12_000);
        assertEquals(42_000, timer.synchronize(42_000));
        advanceMillis(1_500);
        assertEquals(43_500, timer.elapsedMillis());
        assertEquals(43_500, timer.synchronize(43_500), "synchronization uses the current monotonic instant");
    }

    @Test @Tag("TIME-05") @DisplayName("TIME-05 pause stops elapsed time")
    void pauses() {
        timer.confirmStart(0);
        advanceMillis(5_000);
        assertEquals(5_000, timer.pause());
        assertFalse(timer.isRunning());
        advanceMillis(60_000);
        assertEquals(5_000, timer.elapsedMillis());
    }

    @Test @Tag("TIME-06") @DisplayName("TIME-06 resume continues from saved server value")
    void resumes() {
        timer.confirmStart(0);
        advanceMillis(5_000);
        timer.pause();
        advanceMillis(60_000);
        assertEquals(5_000, timer.confirmStart(5_000));
        assertTrue(timer.isRunning());
        advanceMillis(2_000);
        assertEquals(7_000, timer.elapsedMillis());
    }

    @Test @Tag("TIME-07") @DisplayName("TIME-07 death reset returns timer to zero")
    void resetsAfterDeath() {
        timer.confirmStart(0);
        advanceMillis(9_000);
        timer.reset();
        assertEquals(0, timer.elapsedMillis());
        assertFalse(timer.isConfirmed());
        advanceMillis(5_000);
        assertEquals(0, timer.elapsedMillis());
    }

    @Test @Tag("TIME-08") @DisplayName("TIME-08 cancellation reset returns timer to zero")
    void resetsAfterCancel() {
        timer.confirmStart(25_000);
        advanceMillis(9_000);
        timer.reset();
        assertEquals(0, timer.elapsedMillis());
        assertFalse(timer.isRunning());
        assertFalse(timer.isFinished());
    }

    @Test @Tag("TIME-09") @DisplayName("TIME-09 finish freezes final elapsed time")
    void freezesOnFinish() {
        timer.confirmStart(0);
        advanceMillis(12_345);
        assertEquals(12_345, timer.finish());
        assertTrue(timer.isFinished());
        assertFalse(timer.isRunning());
        advanceMillis(999_000);
        assertEquals(12_345, timer.elapsedMillis());
        assertEquals(12_345, timer.finish());
    }

    @Test @Tag("TIME-10") @DisplayName("TIME-10 negative and overflowing values are clamped")
    void neverNegative() {
        assertEquals(0, timer.confirmStart(-500));
        advanceMillis(-2_000);
        assertEquals(0, timer.elapsedMillis());
        assertEquals(0, timer.synchronize(Long.MIN_VALUE));
        assertEquals(0, timer.elapsedMillis());
        timer.confirmStart(Long.MAX_VALUE);
        advanceMillis(100_000);
        assertEquals(Long.MAX_VALUE / 1_000_000L, timer.elapsedMillis());
        assertEquals(Long.MAX_VALUE / 1_000_000L, timer.pause());
    }

    @ParameterizedTest(name = "TIME-11 format {0} ms as {1}") @CsvSource({
        "-1,00:00:00", "0,00:00:00", "999,00:00:00", "1000,00:00:01", "59999,00:00:59", "60000,00:01:00",
        "3599999,00:59:59", "3600000,01:00:00", "360000000,100:00:00"
    }) @Tag("TIME-11") @DisplayName("TIME-11 hours minutes seconds formatting")
    void formats(long millis, String expected) { assertEquals(expected, RunTimer.format(millis)); }
}
