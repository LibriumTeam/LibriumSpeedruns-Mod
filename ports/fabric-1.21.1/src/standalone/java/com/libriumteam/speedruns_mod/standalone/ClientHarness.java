package com.libriumteam.speedruns_mod.standalone;

import com.libriumteam.speedruns_mod.client.compat.ClientCompat;
import com.libriumteam.speedruns_mod.client.compat.WidgetCompat;
import java.awt.image.BufferedImage;
import java.lang.reflect.Method;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Consumer;
import java.util.function.Predicate;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Screenshot;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Real-client driver for native Fabric ports. It waits on real client ticks, dispatches actions on the
 * render thread and injects GUI input through the real MouseHandler/KeyboardHandler callbacks.
 */
final class ClientHarness {
    private static final Logger LOGGER = LoggerFactory.getLogger("speedruns-mod-standalone");
    private static final ConcurrentHashMap<String, Method> METHOD_CACHE = new ConcurrentHashMap<>();
    private final Minecraft client;
    private final AtomicLong ticks = new AtomicLong();
    private final Path runDir;

    ClientHarness(Minecraft client) {
        this.client = client;
        this.runDir = FabricPaths.gameDir();
    }

    private int nextScreenshotCounter;
    long ticks() { return ticks.get(); }
    void tick() { ticks.incrementAndGet(); }
    Path runDir() { return runDir; }
    Minecraft rawClient() { return client; }

    @FunctionalInterface
    interface ClientCall<T> {
        T run(Minecraft client) throws Exception;
    }

    private final AtomicLong taskSequence = new AtomicLong();

    <T> T onClient(ClientCall<T> action) {
        long overallDeadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(45);
        int attempt = 0;
        while (true) {
            attempt++;
            long taskId = taskSequence.incrementAndGet();
            CompletableFuture<T> future = new CompletableFuture<>();
            client.execute(() -> {
                try {
                    T value = action.run(client);
                    future.complete(value);
                } catch (Throwable failure) {
                    future.completeExceptionally(failure);
                }
            });
            long started = System.nanoTime();
            try {
                T result = future.get(5, TimeUnit.SECONDS);
                long elapsedMillis = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started);
                if (elapsedMillis > 1000) LOGGER.warn("Slow client action {}: {} ms", taskId, elapsedMillis);
                return result;
            } catch (ExecutionException failure) {
                Throwable cause = failure.getCause();
                if (cause instanceof RuntimeException runtime) throw runtime;
                if (cause instanceof Error error) throw error;
                throw new RuntimeException(cause);
            } catch (java.util.concurrent.TimeoutException dropped) {
                // Minecraft.disconnect() calls dropAllTasks(), which silently discards queued client
                // tasks. Polling actions are safe to resubmit; side-effecting actions complete quickly.
                if (System.nanoTime() > overallDeadline) {
                    LOGGER.error("Client action timeout task={} attempts={} ticks={} pendingClientTasks={} screen={}",
                            taskId, attempt, ticks.get(), ClientCompat.pendingTasks(client),
                            ClientCompat.screen(client) == null ? "null" : ClientCompat.screen(client).getClass().getName());
                    throw new RuntimeException("Client action did not complete", dropped);
                }
                sleep(25);
            } catch (Exception failure) {
                throw new RuntimeException("Client action was interrupted", failure);
            }
        }
    }

    <T> T onClient(Callable<T> action) {
        return onClient(ignored -> action.call());
    }

    void runOnClient(Runnable action) {
        onClient(() -> { action.run(); return null; });
    }

    void waitTicks(int count) {
        long target = ticks.get() + Math.max(0, count);
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(Math.max(5, count / 2L + 5));
        while (ticks.get() < target) {
            if (System.nanoTime() > deadline) throw new AssertionError("Timed out waiting " + count + " client ticks");
            sleep(5);
        }
    }

    void waitFor(String description, Predicate<Minecraft> condition, int timeoutTicks) {
        long start = ticks.get();
        long wallDeadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(Math.max(10_000L, timeoutTicks * 120L + 5_000L));
        while (true) {
            if (onClient(() -> condition.test(client))) return;
            if (ticks.get() - start > timeoutTicks) {
                throw new AssertionError("Timed out after " + timeoutTicks + " ticks waiting for: " + description);
            }
            if (System.nanoTime() > wallDeadline) {
                throw new AssertionError("Wall-clock timeout waiting for: " + description + " (ticks=" + (ticks.get() - start) + ")");
            }
            sleep(10);
        }
    }

    void waitForScreen(Class<? extends Screen> type, int timeoutTicks) {
        waitFor("screen " + type.getSimpleName(), c -> type.isInstance(c.screen), timeoutTicks);
    }

    void waitForScreen(String description, Predicate<Screen> type, int timeoutTicks) {
        waitFor("screen " + description, c -> c.screen != null && type.test(c.screen), timeoutTicks);
    }

    Path takeScreenshot(String name) {
        String fileName = String.format("%04d_%s.png", nextScreenshotCounter++, name);
        Path target = runDir.resolve("screenshots").resolve(fileName);
        CompletableFuture<Void> saved = new CompletableFuture<>();
        onClient(() -> {
            Screenshot.grab(runDir.toFile(), fileName, client.getMainRenderTarget(), message -> saved.complete(null));
            return null;
        });
        try {
            saved.get(15, TimeUnit.SECONDS);
        } catch (Exception failure) {
            throw new RuntimeException("Screenshot was not written: " + target, failure);
        }
        if (!Files.isRegularFile(target)) throw new AssertionError("Screenshot file is missing: " + target);
        waitTicks(1);
        LOGGER.info("Saved screenshot {}", fileName);
        return target;
    }

    ButtonInfo findButton(Screen screen, String label) {
        if (screen == null) return null;
        double scaleX = (double) client.getWindow().getScreenWidth() / client.getWindow().getGuiScaledWidth();
        double scaleY = (double) client.getWindow().getScreenHeight() / client.getWindow().getGuiScaledHeight();
        for (AbstractWidget widget : ClientCompat.screenWidgets(screen)) {
            if (widget instanceof Button button && WidgetCompat.message(button).getString().equals(label)) {
                return new ButtonInfo(WidgetCompat.x(button), WidgetCompat.y(button), WidgetCompat.width(button), WidgetCompat.height(button),
                        WidgetCompat.isVisible(button), WidgetCompat.isActive(button), scaleX, scaleY, label);
            }
        }
        return null;
    }

    ButtonInfo computeButton(String label) {
        return onClient(() -> findButton(client.screen, label));
    }

    ButtonInfo availableButton(String label, int timeoutTicks) {
        waitFor("active button '" + label + "'", c -> {
            ButtonInfo button = findButton(c.screen, label);
            return button != null && button.visible() && button.active();
        }, timeoutTicks);
        return computeButton(label);
    }

    void clickLabel(String label) {
        click(availableButton(label, 400));
    }

    List<String> labels() {
        return onClient(() -> labels(client.screen));
    }

    List<String> labels(Screen screen) {
        List<String> result = new ArrayList<>();
        if (screen != null) {
            for (AbstractWidget widget : ClientCompat.screenWidgets(screen)) result.add(WidgetCompat.message(widget).getString());
        }
        return result;
    }

    void click(ButtonInfo button) {
        if (button == null) throw new AssertionError("Cannot click a missing button");
        double targetX = (button.x() + button.width() / 2.0) * button.scaleX();
        double targetY = (button.y() + button.height() / 2.0) * button.scaleY();
        clickWindowPixels(targetX, targetY);
    }

    void clickGui(double guiX, double guiY) {
        double[] target = onClient(() -> new double[] {
                guiX * ((double) client.getWindow().getScreenWidth() / client.getWindow().getGuiScaledWidth()),
                guiY * ((double) client.getWindow().getScreenHeight() / client.getWindow().getGuiScaledHeight())
        });
        clickWindowPixels(target[0], target[1]);
    }

    private void clickWindowPixels(double x, double y) {
        onClient(() -> {
            long window = client.getWindow().getWindow();
            invoke(window, "onMove", window, x, y);
            return null;
        });
        waitTicks(1);
        onClient(() -> {
            long window = client.getWindow().getWindow();
            invoke(window, "onPress", window, 0, 1, 0);
            return null;
        });
        waitTicks(1);
        onClient(() -> {
            long window = client.getWindow().getWindow();
            invoke(window, "onPress", window, 0, 0, 0);
            return null;
        });
        waitTicks(1);
    }

    void pressKey(int keyCode) {
        onClient(() -> {
            long window = client.getWindow().getWindow();
            client.keyboardHandler.keyPress(window, keyCode, 0, 1, 0);
            return null;
        });
        waitTicks(1);
        onClient(() -> {
            long window = client.getWindow().getWindow();
            client.keyboardHandler.keyPress(window, keyCode, 0, 0, 0);
            return null;
        });
        waitTicks(1);
    }

    void typeChars(String text) {
        onClient(() -> {
            long window = client.getWindow().getWindow();
            for (int offset = 0; offset < text.length(); ) {
                int codePoint = text.codePointAt(offset);
                invoke(window, "charTyped", window, codePoint, 0);
                offset += Character.charCount(codePoint);
            }
            return null;
        });
        waitTicks(2);
    }

    private Object invoke(long window, String name, Object... args) {
        try {
            Method method;
            if ("onMove".equals(name) || "onPress".equals(name)) {
                method = findMethod(client.mouseHandler.getClass(), name, name.equals("onMove") ? 3 : 4);
                return method.invoke(client.mouseHandler, args);
            }
            if ("charTyped".equals(name)) {
                method = findMethod(client.keyboardHandler.getClass(), name, 3);
                return method.invoke(client.keyboardHandler, args);
            }
            throw new IllegalArgumentException("Unknown input callback: " + name);
        } catch (AssertionError error) {
            throw error;
        } catch (Throwable failure) {
            Throwable cause = failure instanceof java.lang.reflect.InvocationTargetException && failure.getCause() != null ? failure.getCause() : failure;
            if (cause instanceof RuntimeException runtime) throw runtime;
            throw new RuntimeException("Input callback failed: " + name, cause);
        }
    }

    private static Method findMethod(Class<?> type, String name, int parameterCount) {
        String key = type.getName() + "#" + name + "/" + parameterCount;
        Method cached = METHOD_CACHE.get(key);
        if (cached != null) return cached;
        for (Class<?> current = type; current != null; current = current.getSuperclass()) {
            for (Method method : current.getDeclaredMethods()) {
                if (method.getName().equals(name) && method.getParameterCount() == parameterCount) {
                    method.setAccessible(true);
                    METHOD_CACHE.put(key, method);
                    return method;
                }
            }
        }
        throw new IllegalStateException("Missing method " + key);
    }

    static Object invokeNoArg(Object target, String name) {
        return invokeWithArgs(target, name);
    }

    static Object invokeWithArgs(Object target, String name, Object... args) {
        try {
            for (Class<?> current = target.getClass(); current != null; current = current.getSuperclass()) {
                for (Method method : current.getDeclaredMethods()) {
                    if (!method.getName().equals(name) || method.getParameterCount() != args.length) continue;
                    method.setAccessible(true);
                    try {
                        return method.invoke(target, args);
                    } catch (IllegalArgumentException mismatch) {
                        continue;
                    }
                }
            }
            throw new IllegalStateException("Missing method " + target.getClass().getName() + "#" + name + "/" + args.length);
        } catch (RuntimeException failure) {
            throw failure;
        } catch (Exception failure) {
            throw new RuntimeException("Invocation failed: " + name, failure);
        }
    }

    static Object readField(Object target, String name) {
        try {
            for (Class<?> current = target.getClass(); current != null; current = current.getSuperclass()) {
                try {
                    var field = current.getDeclaredField(name);
                    field.setAccessible(true);
                    return field.get(target);
                } catch (NoSuchFieldException ignored) { }
            }
            throw new IllegalStateException("Missing field " + target.getClass().getName() + "#" + name);
        } catch (RuntimeException failure) {
            throw failure;
        } catch (Exception failure) {
            throw new RuntimeException("Field read failed: " + name, failure);
        }
    }

    static int classifyIconPixels(Path screenshot, int scale, int guiWidth, int guiHeight) {
        try {
            BufferedImage image = javax.imageio.ImageIO.read(screenshot.toFile());
            if (image == null) throw new IllegalStateException("Screenshot is not a readable image: " + screenshot);
            int top = Math.max(8, Math.min(guiHeight / 2 - 116, guiHeight - 236));
            int cx = Math.round(guiWidth / 2.0f * scale);
            int cy = Math.round((top + 100.0f) * scale);
            int half = Math.max(4, Math.round(9.0f * scale));
            int x0 = Math.max(0, cx - half), y0 = Math.max(0, cy - half);
            int x1 = Math.min(image.getWidth() - 1, cx + half), y1 = Math.min(image.getHeight() - 1, cy + half);
            int lightNeutral = 0;
            for (int py = y0; py <= y1; py++) {
                for (int px = x0; px <= x1; px++) {
                    int pixel = image.getRGB(px, py);
                    int r = (pixel >>> 16) & 0xFF, g = (pixel >>> 8) & 0xFF, b = pixel & 0xFF;
                    int max = Math.max(r, Math.max(g, b));
                    int min = Math.min(r, Math.min(g, b));
                    if (!(g > 110 && b > 110 && r < g * 0.7 && r < b * 0.7)
                            && !(r > 120 && r > g * 1.4 && r > b * 1.4)
                            && max - min < 24 && r >= 120 && r <= 235) {
                        lightNeutral++;
                    }
                }
            }
            return lightNeutral;
        } catch (Exception failure) {
            throw new RuntimeException(failure);
        }
    }

    static double backgroundLeakFraction(Path screenshot, int scale, int guiWidth, int guiHeight) {
        try {
            BufferedImage image = javax.imageio.ImageIO.read(screenshot.toFile());
            if (image == null) throw new IllegalStateException("Screenshot is not a readable image: " + screenshot);
            // All native product screens keep their interactive layout within a centred 220 GUI px column.
            // Side strips must therefore show only the stock dim background, never bright parent UI/panorama.
            int centralHalf = 112;
            int leftEnd = Math.max(0, (guiWidth / 2 - centralHalf) * scale);
            int rightStart = Math.min(image.getWidth(), (guiWidth / 2 + centralHalf) * scale);
            int sampled = 0;
            int leak = 0;
            for (int py = 0; py < image.getHeight(); py += 2) {
                for (int px = 0; px < image.getWidth(); px += 2) {
                    if (px >= leftEnd && px < rightStart) continue;
                    int pixel = image.getRGB(px, py);
                    int r = (pixel >>> 16) & 0xFF, g = (pixel >>> 8) & 0xFF, b = pixel & 0xFF;
                    int max = Math.max(r, Math.max(g, b));
                    int min = Math.min(r, Math.min(g, b));
                    double luminance = 0.2126 * r + 0.7152 * g + 0.0722 * b;
                    sampled++;
                    if (luminance > 95 || max > 120 || (max - min > 35 && max > 90)) leak++;
                }
            }
            return sampled == 0 ? 1.0 : (double) leak / sampled;
        } catch (Exception failure) {
            throw new RuntimeException(failure);
        }
    }

    static void sleep(long millis) {
        try { Thread.sleep(millis); }
        catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new RuntimeException("Interrupted", interrupted);
        }
    }

    record ButtonInfo(int x, int y, int width, int height, boolean visible, boolean active, double scaleX, double scaleY, String label) { }
}
