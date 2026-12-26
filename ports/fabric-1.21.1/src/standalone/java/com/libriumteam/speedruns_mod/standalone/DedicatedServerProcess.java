package com.libriumteam.speedruns_mod.standalone;

import com.libriumteam.speedruns_mod.integration.ClientRuntime;
import java.io.BufferedWriter;
import java.io.File;
import java.io.OutputStreamWriter;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardOpenOption;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Test-only process wrapper for the official Mojang dedicated server matching this client.
 * It is configured for 127.0.0.1:25575 only, accepts commands on stdin and records logs.
 */
final class DedicatedServerProcess implements AutoCloseable {
    private static final Logger LOGGER = LoggerFactory.getLogger("speedruns-mod-standalone-server");
    private final Path runDir;
    private final Path serverDir;
    private final Path serverJar;
    private final Path logFile;
    private final CountDownLatch ready = new CountDownLatch(1);
    private final AtomicReference<String> spawnError = new AtomicReference<>("");
    private final Deque<String> tail = new ArrayDeque<>();
    private final Object lock = new Object();
    private Process process;
    private BufferedWriter stdin;
    private Thread reader;
    private volatile String serverVersion = "";
    private volatile String listenAddress = "";
    private volatile boolean started;

    DedicatedServerProcess(Path runDir, Path serverJar, String address) {
        if (!"127.0.0.1:25575".equals(address)) throw new IllegalArgumentException("Unexpected server address: " + address);
        this.runDir = runDir;
        this.serverDir = runDir.resolve("server");
        this.serverJar = serverJar;
        this.logFile = runDir.resolve("logs").resolve("standalone-server.log");
    }

    String serverVersion() { return serverVersion; }
    String listenAddress() { return listenAddress; }
    Path logFile() { return logFile; }

    void start() throws Exception {
        if (started) throw new IllegalStateException("Dedicated server already started");
        started = true;
        Files.createDirectories(logFile.getParent());
        Path java = Paths.get(System.getProperty("java.home"), "bin", "java.exe");
        if (!Files.isRegularFile(java)) java = Paths.get(System.getProperty("java.home"), "bin", "java");
        if (!Files.isRegularFile(java)) throw new IllegalStateException("Java executable not found for dedicated server");
        ProcessBuilder builder = new ProcessBuilder(java.toString(), "-Xms256m", "-Xmx1g", "-jar", serverJar.toString(), "nogui");
        builder.directory(serverDir.toFile());
        builder.redirectErrorStream(true);
        process = builder.start();
        stdin = new BufferedWriter(new OutputStreamWriter(process.getOutputStream(), StandardCharsets.UTF_8));
        reader = new Thread(this::readOutput, "speedruns-standalone-server-reader");
        reader.setDaemon(true);
        reader.start();
        // Process.pid() is Java 9+; the legacy port runs this test mod through JvmDowngrader on Java 8.
        LOGGER.info("Started official dedicated server java={} javaVersion={} jar={} directory={}",
                java, System.getProperty("java.version"), serverJar.getFileName(), serverDir);
        appendLog("[test-harness] dedicated server java executable=" + java + " java.version=" + System.getProperty("java.version"));
    }

    void awaitReady(long timeoutMillis) throws Exception {
        long deadline = System.currentTimeMillis() + timeoutMillis;
        while (!ready.await(100, TimeUnit.MILLISECONDS)) {
            if (!spawnError.get().isEmpty()) throw new IllegalStateException("Dedicated server failed: " + spawnError.get() + tail());
            if (process != null && !process.isAlive()) {
                throw new IllegalStateException("Dedicated server exited before ready (exit=" + process.exitValue() + ")" + tail());
            }
            if (System.currentTimeMillis() > deadline) {
                throw new IllegalStateException("Dedicated server did not become ready in " + timeoutMillis + " ms" + tail());
            }
        }
        if (!spawnError.get().isEmpty()) throw new IllegalStateException("Dedicated server safety failure: " + spawnError.get());
        String expectedVersion = ClientRuntime.minecraftVersion();
        if (!serverVersion.contains(expectedVersion)) {
            throw new IllegalStateException("Dedicated server version mismatch: '" + serverVersion + "' != " + expectedVersion);
        }
        if (!listenAddress.contains("127.0.0.1:25575")) {
            throw new IllegalStateException("Dedicated server did not bind the isolated loopback address: '" + listenAddress + "'");
        }
    }

    void command(String command) throws Exception {
        if (process == null || !process.isAlive() || stdin == null) {
            throw new IllegalStateException("Dedicated server is not running");
        }
        stdin.write(command);
        stdin.write('\n');
        stdin.flush();
        appendLog("[test-harness] sent server command: " + command);
    }

    private void readOutput() {
        try (var reader = new java.io.BufferedReader(new java.io.InputStreamReader(process.getInputStream(), StandardCharsets.UTF_8))) {
            String line;
            while ((line = reader.readLine()) != null) {
                appendLog(line);
                synchronized (lock) {
                    tail.addLast(line);
                    while (tail.size() > 40) tail.removeFirst();
                }
                if (line.contains("Starting minecraft server version")) serverVersion = line;
                if (line.contains("Starting Minecraft server on")) {
                    listenAddress = line;
                    if (!line.contains("127.0.0.1:25575")) spawnError.compareAndSet("", "Server bound a non-loopback address");
                }
                if (line.contains("FAILED TO BIND TO PORT") || line.contains("You need to agree to the EULA")) {
                    spawnError.compareAndSet("", line);
                }
                if (line.contains("Done (") && line.contains("For help, type")) ready.countDown();
            }
        } catch (Exception failure) {
            if (started) spawnError.compareAndSet("", "Server output reader stopped: " + failure.getMessage());
        }
    }

    private void appendLog(String line) {
        try {
            synchronized (lock) {
                Files.writeString(logFile, line + System.lineSeparator(), StandardCharsets.UTF_8,
                        StandardOpenOption.CREATE, StandardOpenOption.APPEND);
            }
        } catch (Exception ignored) { }
    }

    private String tail() {
        synchronized (lock) {
            return tail.isEmpty() ? "" : "\nRecent server output:\n" + String.join("\n", tail);
        }
    }

    @Override
    public void close() {
        Process current = process;
        if (current == null) return;
        try {
            if (current.isAlive() && stdin != null) {
                stdin.write("stop\n");
                stdin.flush();
                if (!current.waitFor(15, TimeUnit.SECONDS)) {
                    current.destroy();
                    if (!current.waitFor(5, TimeUnit.SECONDS)) current.destroyForcibly();
                }
            }
        } catch (Exception failure) {
            LOGGER.warn("Clean dedicated server stop failed: {}", failure.toString());
            try { current.destroy(); } catch (Exception ignored) { }
        } finally {
            try { if (stdin != null) stdin.close(); } catch (Exception ignored) { }
            try { if (reader != null) reader.join(2_000); } catch (InterruptedException interrupted) { Thread.currentThread().interrupt(); }
            appendLog("[test-harness] stopped dedicated server");
            process = null;
        }
    }
}
