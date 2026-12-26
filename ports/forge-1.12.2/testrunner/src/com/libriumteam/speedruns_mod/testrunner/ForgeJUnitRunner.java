package com.libriumteam.speedruns_mod.testrunner;

import java.io.IOException;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;

import org.junit.platform.engine.TestExecutionResult;
import org.junit.platform.engine.TestSource;
import org.junit.platform.engine.discovery.DiscoverySelectors;
import org.junit.platform.engine.support.descriptor.ClassSource;
import org.junit.platform.engine.support.descriptor.MethodSource;
import org.junit.platform.launcher.Launcher;
import org.junit.platform.launcher.LauncherDiscoveryRequest;
import org.junit.platform.launcher.TagFilter;
import org.junit.platform.launcher.TestExecutionListener;
import org.junit.platform.launcher.TestIdentifier;
import org.junit.platform.launcher.TestPlan;
import org.junit.platform.launcher.core.LauncherDiscoveryRequestBuilder;
import org.junit.platform.launcher.core.LauncherFactory;
import org.junit.platform.launcher.listeners.SummaryGeneratingListener;
import org.junit.platform.launcher.listeners.TestExecutionSummary;

/**
 * Minimal JUnit Platform runner for the Forge 1.12.2 port. Gradle 5.6.4 bundles an old JUnit
 * Platform launcher, so unit and integration tests run in a separate process on the build
 * JDK 17/21 with the shared JUnit 5.13.4 engine and write standard JUnit XML into a
 * build/test-results subdirectory. The game client, dedicated server and stock Forge profiles
 * remain on Temurin Java 8.
 */
public final class ForgeJUnitRunner {
    private ForgeJUnitRunner() { }

    private static final class TestCaseRecord {
        final String className;
        final String name;
        final String status;
        final Throwable failure;
        final String message;
        final double seconds;

        TestCaseRecord(String className, String name, String status, Throwable failure, String message, double seconds) {
            this.className = className;
            this.name = name;
            this.status = status;
            this.failure = failure;
            this.message = message;
            this.seconds = seconds;
        }
    }

    public static void main(String[] args) {
        Path classesDir = null;
        Path reportsDir = null;
        String label = "tests";
        List<String> includeTags = new ArrayList<>();
        try {
            for (int index = 0; index < args.length; index++) {
                String argument = args[index];
                if ("--classes".equals(argument) && index + 1 < args.length) {
                    classesDir = Paths.get(args[++index]);
                } else if ("--reports".equals(argument) && index + 1 < args.length) {
                    reportsDir = Paths.get(args[++index]);
                } else if ("--label".equals(argument) && index + 1 < args.length) {
                    label = args[++index];
                } else if ("--include-tag".equals(argument) && index + 1 < args.length) {
                    includeTags.add(args[++index]);
                } else {
                    throw new IllegalArgumentException("Unknown argument: " + argument);
                }
            }
            if (classesDir == null || !Files.isDirectory(classesDir)) {
                throw new IllegalArgumentException("Test classes directory does not exist: " + classesDir);
            }
            if (reportsDir == null) {
                throw new IllegalArgumentException("--reports is required");
            }

            Files.createDirectories(reportsDir);
            LauncherDiscoveryRequestBuilder requestBuilder = LauncherDiscoveryRequestBuilder.request()
                    .selectors(DiscoverySelectors.selectClasspathRoots(Collections.singleton(classesDir)));
            if (!includeTags.isEmpty()) {
                requestBuilder.filters(TagFilter.includeTags(includeTags.toArray(new String[0])));
            }
            LauncherDiscoveryRequest request = requestBuilder.build();
            Launcher launcher = LauncherFactory.create();
            RecordingListener recorder = new RecordingListener();
            SummaryGeneratingListener summaryListener = new SummaryGeneratingListener();
            launcher.registerTestExecutionListeners(summaryListener, recorder);
            launcher.execute(request);

            TestExecutionSummary summary = summaryListener.getSummary();
            int failures = recorder.writeReports(reportsDir);
            System.out.println("Forge " + label + " JUnit runner on build JDK " + System.getProperty("java.version")
                    + " (" + System.getProperty("java.vendor") + "), separate process scope: shared Java core and API contract tests; "
                    + "game client, dedicated server and stock Forge E2E run on Temurin Java 8.");
            System.out.println("Forge " + label + " tests: total=" + recorder.total()
                    + ", passed=" + recorder.passed() + ", failed=" + failures
                    + ", skipped=" + recorder.skipped() + ", discovered=" + summary.getTestsFoundCount()
                    + ", reports=" + reportsDir);
            if (recorder.total() == 0 || failures > 0 || summary.getTestsFailedCount() > 0 || summary.getContainersFailedCount() > 0) {
                for (TestCaseRecord record : recorder.failedRecords()) {
                    System.err.println("FAILED " + record.className + " :: " + record.name);
                    if (record.failure != null) record.failure.printStackTrace(System.err);
                }
                System.exit(1);
            }
            System.exit(0);
        } catch (Throwable failure) {
            System.err.println("Forge " + label + " JUnit runner failed to execute tests");
            failure.printStackTrace(System.err);
            System.exit(2);
        }
    }

    private static final class RecordingListener implements TestExecutionListener {
        private final Map<String, Long> startNanos = new ConcurrentHashMap<>();
        private final Map<String, TestCaseRecord> finished = Collections.synchronizedMap(new LinkedHashMap<>());
        private final Map<String, TestCaseRecord> skipped = Collections.synchronizedMap(new LinkedHashMap<>());
        private final Map<String, TestCaseRecord> containerFailures = Collections.synchronizedMap(new LinkedHashMap<>());

        @Override
        public void testPlanExecutionStarted(TestPlan testPlan) {
            startNanos.clear();
        }

        @Override
        public void executionStarted(TestIdentifier testIdentifier) {
            startNanos.put(testIdentifier.getUniqueId(), System.nanoTime());
        }

        @Override
        public void executionSkipped(TestIdentifier testIdentifier, String reason) {
            if (!testIdentifier.isTest()) return;
            skipped.put(testIdentifier.getUniqueId(), new TestCaseRecord(
                    className(testIdentifier), testIdentifier.getDisplayName(), "SKIPPED", null,
                    reason == null ? "" : reason, 0.0d));
        }

        @Override
        public void executionFinished(TestIdentifier testIdentifier, TestExecutionResult result) {
            long started = startNanos.containsKey(testIdentifier.getUniqueId())
                    ? startNanos.get(testIdentifier.getUniqueId()) : System.nanoTime();
            double seconds = TimeUnit.NANOSECONDS.toMicros(System.nanoTime() - started) / 1_000_000.0d;
            if (testIdentifier.isTest()) {
                Throwable throwable = result.getThrowable().orElse(null);
                String status;
                if (result.getStatus() == TestExecutionResult.Status.SUCCESSFUL) {
                    status = "SUCCESS";
                } else if (result.getStatus() == TestExecutionResult.Status.ABORTED) {
                    status = "SKIPPED";
                } else {
                    status = throwable instanceof AssertionError ? "FAILURE" : "ERROR";
                }
                String message = throwable == null ? (status.equals("SKIPPED") ? "aborted" : "") : message(throwable);
                TestCaseRecord record = new TestCaseRecord(className(testIdentifier), testIdentifier.getDisplayName(),
                        status, throwable, message, seconds);
                if ("SKIPPED".equals(status)) skipped.put(testIdentifier.getUniqueId(), record);
                else finished.put(testIdentifier.getUniqueId(), record);
            } else if (result.getStatus() == TestExecutionResult.Status.FAILED) {
                Throwable throwable = result.getThrowable().orElse(null);
                String className = className(testIdentifier);
                String name = testIdentifier.getDisplayName();
                containerFailures.put(testIdentifier.getUniqueId(), new TestCaseRecord(className, name,
                        throwable instanceof AssertionError ? "FAILURE" : "ERROR", throwable,
                        throwable == null ? "container failed" : message(throwable), seconds));
            }
        }

        private static String className(TestIdentifier identifier) {
            Optional<TestSource> source = identifier.getSource();
            if (source.isPresent()) {
                TestSource testSource = source.get();
                if (testSource instanceof MethodSource) return ((MethodSource) testSource).getClassName();
                if (testSource instanceof ClassSource) return ((ClassSource) testSource).getClassName();
            }
            String uniqueId = identifier.getUniqueId();
            int marker = uniqueId.indexOf("[class:");
            if (marker >= 0) {
                int end = uniqueId.indexOf(']', marker);
                if (end > marker + 7) return uniqueId.substring(marker + 7, end);
            }
            return "com.libriumteam.speedruns_mod.forgeci.Container";
        }

        private static String message(Throwable throwable) {
            String value = throwable.getMessage();
            return value == null || value.trim().isEmpty() ? throwable.getClass().getName() : value;
        }

        int total() {
            return finished.size() + skipped.size() + containerFailures.size();
        }

        int passed() {
            int count = 0;
            for (TestCaseRecord record : finished.values()) if ("SUCCESS".equals(record.status)) count++;
            return count;
        }

        int skipped() {
            return skipped.size();
        }

        List<TestCaseRecord> failedRecords() {
            List<TestCaseRecord> failures = new ArrayList<>();
            for (TestCaseRecord record : finished.values()) if (!"SUCCESS".equals(record.status)) failures.add(record);
            failures.addAll(containerFailures.values());
            return failures;
        }

        int writeReports(Path reportsDir) throws IOException {
            Map<String, List<TestCaseRecord>> byClass = new TreeMap<>();
            List<TestCaseRecord> all = new ArrayList<>();
            all.addAll(finished.values());
            all.addAll(skipped.values());
            all.addAll(containerFailures.values());
            for (TestCaseRecord record : all) {
                List<TestCaseRecord> list = byClass.get(record.className);
                if (list == null) {
                    list = new ArrayList<>();
                    byClass.put(record.className, list);
                }
                list.add(record);
            }
            int failures = 0;
            for (Map.Entry<String, List<TestCaseRecord>> entry : byClass.entrySet()) {
                String className = entry.getKey();
                List<TestCaseRecord> records = entry.getValue();
                int failed = 0, errors = 0, skippedCount = 0;
                double time = 0.0d;
                for (TestCaseRecord record : records) {
                    time += record.seconds;
                    if ("FAILURE".equals(record.status)) failed++;
                    else if ("ERROR".equals(record.status)) errors++;
                    else if ("SKIPPED".equals(record.status)) skippedCount++;
                }
                StringBuilder xml = new StringBuilder();
                xml.append("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n");
                xml.append("<testsuite name=\"").append(escape(className)).append("\" tests=\"").append(records.size())
                        .append("\" skipped=\"").append(skippedCount).append("\" failures=\"").append(failed)
                        .append("\" errors=\"").append(errors).append("\" time=\"")
                        .append(String.format(java.util.Locale.ROOT, "%.3f", time)).append("\">\n");
                for (TestCaseRecord record : records) {
                    xml.append("  <testcase classname=\"").append(escape(record.className)).append("\" name=\"")
                            .append(escape(record.name)).append("\" time=\"")
                            .append(String.format(java.util.Locale.ROOT, "%.3f", record.seconds)).append("\"");
                    if ("SUCCESS".equals(record.status)) {
                        xml.append("/>\n");
                    } else if ("SKIPPED".equals(record.status)) {
                        xml.append("><skipped message=\"").append(escape(record.message)).append("\"/></testcase>\n");
                    } else {
                        String tag = "FAILURE".equals(record.status) ? "failure" : "error";
                        String type = record.failure == null ? record.status : record.failure.getClass().getName();
                        xml.append("><").append(tag).append(" message=\"").append(escape(record.message))
                                .append("\" type=\"").append(escape(type)).append("\">")
                                .append(escape(stackTrace(record))).append("</").append(tag).append("></testcase>\n");
                    }
                }
                xml.append("</testsuite>\n");
                String fileName = "TEST-" + safeFileName(className) + ".xml";
                Files.write(reportsDir.resolve(fileName), xml.toString().getBytes(StandardCharsets.UTF_8));
                failures += failed + errors;
            }
            return failures;
        }

        private static String stackTrace(TestCaseRecord record) {
            if (record.failure == null) return record.message;
            StringWriter writer = new StringWriter();
            record.failure.printStackTrace(new PrintWriter(writer));
            return writer.toString();
        }

        private static String safeFileName(String value) {
            return value.replaceAll("[^A-Za-z0-9._-]", "_");
        }

        private static String escape(String value) {
            if (value == null) return "";
            StringBuilder escaped = new StringBuilder(value.length() + 16);
            for (int index = 0; index < value.length(); index++) {
                char character = value.charAt(index);
                switch (character) {
                    case '&': escaped.append("&amp;"); break;
                    case '<': escaped.append("&lt;"); break;
                    case '>': escaped.append("&gt;"); break;
                    case '"': escaped.append("&quot;"); break;
                    case '\'': escaped.append("&apos;"); break;
                    default:
                        if (character == '\t' || character == '\n' || character == '\r' || character >= 0x20) {
                            escaped.append(character);
                        }
                        break;
                }
            }
            return escaped.toString();
        }
    }
}
