package com.libriumteam.speedruns_mod.standalone;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** Records objective checks from the real client as JUnit XML plus a bounded JSON artifact. */
final class NativeGameEvidence {
    record Case(String id, String name, String status, long durationMillis, String failure) {}
    private final String suite;
    private final Path junitDirectory;
    private final Path artifactDirectory;
    private final List<Case> cases = new ArrayList<>();
    private boolean completed;

    NativeGameEvidence(String suite) {
        this.suite = suite;
        junitDirectory = Paths.get(System.getProperty("speedruns.test.junitDir", "build/test-results/clientSmokeTest"));
        artifactDirectory = Paths.get(System.getProperty("speedruns.test.artifactDir", "build/ci/logs/metadata"));
    }

    void check(String id, String name, Checked action) {
        long started = System.nanoTime();
        try {
            action.run();
            cases.add(new Case(id, name, "PASSED", elapsed(started), ""));
        } catch (Throwable failure) {
            String message = failure.getMessage();
            if (message == null || message.isBlank()) message = failure.getClass().getSimpleName();
            cases.add(new Case(id, name, "FAILED", elapsed(started), message));
            if (failure instanceof Error error) throw error;
            if (failure instanceof RuntimeException runtime) throw runtime;
            throw new AssertionError(message, failure);
        }
    }

    private static long elapsed(long started) { return (System.nanoTime() - started) / 1_000_000L; }

    void complete() throws IOException {
        completed = true;
        writeArtifact();
        Runtime.getRuntime().addShutdownHook(new Thread(this::recordNormalShutdown, "speedruns-native-standalone-shutdown-evidence"));
    }

    private void writeArtifact() throws IOException {
        Files.createDirectories(artifactDirectory);
        StringBuilder json = new StringBuilder("{\n  \"suite\": \"").append(escapeJson(suite)).append("\",\n  \"cases\": [\n");
        for (int i = 0; i < cases.size(); i++) {
            Case item = cases.get(i);
            json.append("    {\"id\": \"").append(escapeJson(item.id())).append("\", \"name\": \"").append(escapeJson(item.name()))
                    .append("\", \"status\": \"").append(item.status()).append("\", \"durationMillis\": ").append(item.durationMillis())
                    .append("}").append(i + 1 < cases.size() ? ",\n" : "\n");
        }
        json.append("  ]\n}\n");
        Files.writeString(artifactDirectory.resolve("game-checks-" + suite + ".json"), json, StandardCharsets.UTF_8);
    }

    private void recordNormalShutdown() {
        if (!completed) return;
        try {
            Files.createDirectories(junitDirectory);
            String xml = "<?xml version=\"1.0\" encoding=\"UTF-8\"?><testsuite name=\"client-shutdown\" tests=\"1\" failures=\"0\" errors=\"0\" skipped=\"0\"><testcase classname=\"standalone."
                    + escapeXml(suite) + "\" name=\"GAME-09 clean Minecraft shutdown\" time=\"0.001\"/></testsuite>";
            Files.writeString(junitDirectory.resolve("TEST-client-shutdown-" + suite + ".xml"), xml, StandardCharsets.UTF_8);
        } catch (IOException ignored) { }
    }

    void writeJUnit() {
        try {
            writeArtifact();
            Files.createDirectories(junitDirectory);
            int failures = (int) cases.stream().filter(c -> c.status().equals("FAILED")).count();
            StringBuilder xml = new StringBuilder("<?xml version=\"1.0\" encoding=\"UTF-8\"?><testsuite name=\"client-")
                    .append(escapeXml(suite)).append("\" tests=\"").append(cases.size()).append("\" failures=\"").append(failures)
                    .append("\" errors=\"0\" skipped=\"0\">");
            for (Case item : cases) {
                xml.append("<testcase classname=\"standalone.").append(escapeXml(suite)).append("\" name=\"")
                        .append(escapeXml(item.id() + " " + item.name())).append("\" time=\"")
                        .append(String.format(Locale.ROOT, "%.3f", item.durationMillis() / 1000.0)).append("\">");
                if (item.status().equals("FAILED")) xml.append("<failure message=\"").append(escapeXml(item.failure())).append("\"/>");
                xml.append("</testcase>");
            }
            xml.append("</testsuite>");
            Files.writeString(junitDirectory.resolve("TEST-client-" + suite + ".xml"), xml, StandardCharsets.UTF_8);
        } catch (IOException persistenceFailure) { persistenceFailure.printStackTrace(); }
    }

    private static String escapeXml(String value) {
        if (value == null) return "";
        return value.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;").replace("'", "&apos;");
    }

    private static String escapeJson(String value) { return value == null ? "" : value.replace("\\", "\\\\").replace("\"", "\\\"").replace("\n", " "); }

    @FunctionalInterface interface Checked { void run() throws Exception; }
}
