package com.libriumteam.speedruns_mod.standalone;

import com.libriumteam.speedruns_mod.integration.ClientRuntime;
import java.util.concurrent.atomic.AtomicBoolean;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.minecraft.client.Minecraft;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Client entrypoint of the test-only standalone mod. It drives the real Minecraft client
 * through the shared scenarios, writes JUnit/JSON evidence and stops the process with the result.
 */
public final class StandaloneClientTests implements ClientModInitializer {
    private static final Logger LOGGER = LoggerFactory.getLogger("speedruns-mod-standalone");
    private final AtomicBoolean started = new AtomicBoolean();
    private volatile ClientHarness harness;

    @Override
    public void onInitializeClient() {
        String suite = System.getProperty("speedruns.test.suite", "smoke");
        LOGGER.info("Standalone test mod initializing; suite={} javaVersion={} javaMajor={} javaHome={} gameDir={} configDir={}",
                suite, System.getProperty("java.version"), ClientRuntime.javaMajor(), System.getProperty("java.home"),
                FabricPaths.gameDir(), FabricPaths.configDir());
        ClientTickEvents.END_CLIENT_TICK.register(client -> {
            if (harness == null) harness = new ClientHarness(client);
            harness.tick();
            if (started.compareAndSet(false, true)) {
                Thread driver = new Thread(() -> drive(client, harness, suite), "speedruns-standalone-driver");
                driver.setDaemon(true);
                driver.start();
            }
        });
    }

    private static void drive(Minecraft client, ClientHarness harness, String suite) {
        NativeGameEvidence evidence = new NativeGameEvidence(suite);
        boolean success = false;
        try {
            if ("menu".equals(suite)) {
                MenuStandaloneSuite.run(harness, evidence);
            } else {
                NativeStandaloneSuite.run(harness, evidence, suite);
            }
            success = true;
        } catch (Throwable problem) {
            LOGGER.error("Standalone client suite '{}' failed", suite, problem);
        } finally {
            evidence.writeJUnit();
        }
        if (!success) {
            sleepQuietly(500);
            // Non-zero exit fails the Gradle task and CI stage; shutdown evidence is not written for failures.
            System.exit(1);
            return;
        }
        try {
            harness.runOnClient(client::stop);
        } catch (RuntimeException stopFailure) {
            LOGGER.warn("Clean client stop request failed: {}", stopFailure.toString());
        }
        long deadline = System.currentTimeMillis() + 10_000L;
        while (System.currentTimeMillis() < deadline) {
            sleepQuietly(200);
        }
        LOGGER.error("Clean Minecraft shutdown timed out after 10000 ms; exiting with failure");
        System.exit(1);
    }

    private static void sleepQuietly(long millis) {
        try { Thread.sleep(millis); }
        catch (InterruptedException interrupted) { Thread.currentThread().interrupt(); }
    }
}
