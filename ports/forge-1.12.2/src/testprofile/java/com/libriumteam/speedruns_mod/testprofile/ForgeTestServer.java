package com.libriumteam.speedruns_mod.testprofile;

import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.File;
import java.io.InputStreamReader;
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

/** Test-only wrapper for the official vanilla 1.12.2 dedicated server on 127.0.0.1:25575. */
final class ForgeTestServer implements AutoCloseable {
    private final Path serverDir;
    private final Path serverJar;
    private final Path logFile;
    private final CountDownLatch ready = new CountDownLatch(1);
    private final AtomicReference<String> spawnError = new AtomicReference<String>("");
    private final Deque<String> tail = new ArrayDeque<String>();
    private final Object lock = new Object();
    private Process process;
    private BufferedWriter stdin;
    private Thread reader;
    private volatile String serverVersion = "";
    private volatile String listenAddress = "";
    private volatile boolean started;

    ForgeTestServer(Path runDir, Path serverJar) {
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
        ProcessBuilder builder = new ProcessBuilder(java.toString(), "-Xms256m", "-Xmx1g",
                "-Dsun.net.useExclusiveBind=false", "-jar", serverJar.toString(), "nogui");
        builder.directory(serverDir.toFile());
        builder.redirectErrorStream(true);
        process = builder.start();
        stdin = new BufferedWriter(new OutputStreamWriter(process.getOutputStream(), StandardCharsets.UTF_8));
        reader = new Thread(new Runnable() {
            @Override public void run() { readOutput(); }
        }, "speedruns-forge-server-reader");
        reader.setDaemon(true);
        reader.start();
        appendLog("[test-harness] dedicated server java=" + java + " java.version=" + System.getProperty("java.version")
                + " jar=" + serverJar.getFileName() + " directory=" + serverDir);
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
        if (!serverVersion.contains("1.12.2")) {
            throw new IllegalStateException("Dedicated server version mismatch: '" + serverVersion + "'");
        }
        if (!listenAddress.contains("127.0.0.1:25575")) {
            throw new IllegalStateException("Dedicated server did not bind loopback: '" + listenAddress + "'");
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
        try {
            BufferedReader reader = new BufferedReader(new InputStreamReader(process.getInputStream(), StandardCharsets.UTF_8));
            try {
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
                        if (!line.contains("127.0.0.1:25575")) {
                            spawnError.compareAndSet("", "Server bound a non-loopback address");
                        }
                    }
                    if (line.contains("FAILED TO BIND TO PORT") || line.contains("You need to agree to the EULA")) {
                        spawnError.compareAndSet("", line);
                    }
                    if (line.contains("Done (") && line.contains("For help, type")) ready.countDown();
                }
            } finally {
                reader.close();
            }
        } catch (Exception failure) {
            if (started) spawnError.compareAndSet("", "Server output reader stopped: " + failure.getMessage());
        }
    }

    private void appendLog(String line) {
        try {
            synchronized (lock) {
                byte[] bytes = (line + System.lineSeparator()).getBytes(StandardCharsets.UTF_8);
                Files.write(logFile, bytes, StandardOpenOption.CREATE, StandardOpenOption.APPEND);
            }
        } catch (Exception ignored) { }
    }

    private String tail() {
        synchronized (lock) {
            if (tail.isEmpty()) return "";
            StringBuilder builder = new StringBuilder("\nRecent server output:\n");
            for (String line : tail) builder.append(line).append('\n');
            return builder.toString();
        }
    }

    @Override public void close() {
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
            try { current.destroy(); } catch (Exception ignored) { }
        } finally {
            try { if (stdin != null) stdin.close(); } catch (Exception ignored) { }
            try { if (reader != null) reader.join(2000); } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
            }
            appendLog("[test-harness] stopped dedicated server");
            process = null;
        }
    }
}
