package com.libriumteam.speedruns_mod;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.io.IOException;
import java.net.URI;
import java.time.Duration;
import java.util.Map;
import java.util.Objects;
import java.util.function.Supplier;

/**
 * Small transport-injectable client for Librium's envelope format. It owns HTTP method/header
 * construction and response validation; token refresh and run state stay in higher layers.
 */
public final class LibriumApiClient {
    public interface Transport {
        Response send(Request request) throws IOException, InterruptedException;
    }

    public record Request(String method, URI uri, Map<String, String> headers, String body, Duration timeout) {}
    public record Response(int status, String body) {}

    public static class ApiException extends Exception {
        private final String code;
        private final int status;
        public ApiException(String code, int status) {
            super("Сервер ответил: HTTP " + status + (code == null || code.isBlank() ? "" : " (" + code + ")"));
            this.code = code == null ? "" : code;
            this.status = status;
        }
        public String code() { return code; }
        public int status() { return status; }
        public boolean sessionExpired() {
            return status == 401 || code.equals("REAUTH_REQUIRED") || code.equals("EXPIRED") || code.equals("REVOKED");
        }
    }

    public static final class NoActiveRunException extends Exception {
        public NoActiveRunException() { super("Нет задания. Зайдите на сайт и получите его."); }
    }

    public static final class InvalidResponseException extends IllegalStateException {
        public InvalidResponseException(String message) { super(message); }
    }

    private final Supplier<String> apiBase;
    private final Supplier<String> accessToken;
    private final Transport transport;
    private final Duration timeout;

    public LibriumApiClient(Supplier<String> apiBase, Supplier<String> accessToken, Transport transport) {
        this(apiBase, accessToken, transport, Duration.ofSeconds(15));
    }

    public LibriumApiClient(Supplier<String> apiBase, Supplier<String> accessToken, Transport transport, Duration timeout) {
        this.apiBase = Objects.requireNonNull(apiBase, "apiBase");
        this.accessToken = Objects.requireNonNull(accessToken, "accessToken");
        this.transport = Objects.requireNonNull(transport, "transport");
        this.timeout = Objects.requireNonNull(timeout, "timeout");
        if (timeout.isZero() || timeout.isNegative()) throw new IllegalArgumentException("timeout must be positive");
    }

    public JsonObject get(String path, boolean authenticated) throws IOException, InterruptedException, ApiException, NoActiveRunException, InvalidResponseException {
        return request("GET", path, null, authenticated);
    }

    public JsonObject post(String path, JsonObject body, boolean authenticated) throws IOException, InterruptedException, ApiException, NoActiveRunException, InvalidResponseException {
        return request("POST", path, body == null ? new JsonObject() : body, authenticated);
    }

    public JsonObject request(String method, String path, JsonObject body, boolean authenticated) throws IOException, InterruptedException, ApiException, NoActiveRunException, InvalidResponseException {
        String verb = Objects.requireNonNull(method, "method").toUpperCase(java.util.Locale.ROOT);
        if (!verb.equals("GET") && !verb.equals("POST")) throw new IllegalArgumentException("unsupported method: " + method);
        String base = Objects.requireNonNull(apiBase.get(), "apiBase").replaceAll("/+$", "");
        String suffix = Objects.requireNonNull(path, "path");
        if (!suffix.startsWith("/")) suffix = "/" + suffix;
        URI uri = URI.create(base + suffix);
        java.util.Map<String, String> headers = new java.util.LinkedHashMap<>();
        headers.put("Accept", "application/json");
        if (authenticated) {
            String token = accessToken.get();
            if (token == null || token.isBlank()) throw new ApiException("UNAUTHENTICATED", 401);
            headers.put("Authorization", "Bearer " + token);
        }
        String payload = null;
        if (verb.equals("POST")) {
            headers.put("Content-Type", "application/json");
            payload = body == null ? "{}" : body.toString();
        }
        Response response = transport.send(new Request(verb, uri, Map.copyOf(headers), payload, timeout));
        if (response == null) throw new IOException("HTTP transport returned no response");
        if (response.status() / 100 != 2) {
            String code = errorCode(response.body());
            if (code.equals("NO_ACTIVE_RUN")) throw new NoActiveRunException();
            throw new ApiException(code, response.status());
        }
        String raw = response.body();
        if (raw == null || raw.isBlank()) throw new InvalidResponseException("Некорректный ответ сервера: пустой ответ");
        final JsonObject envelope;
        try {
            JsonElement parsed = JsonParser.parseString(raw);
            if (!parsed.isJsonObject()) throw new InvalidResponseException("Некорректный ответ сервера: ожидался JSON-объект");
            envelope = parsed.getAsJsonObject();
        } catch (InvalidResponseException invalid) {
            throw invalid;
        } catch (RuntimeException malformed) {
            throw new InvalidResponseException("Некорректный ответ сервера: повреждённый JSON");
        }
        JsonElement data = envelope.get("data");
        if (data == null) throw new InvalidResponseException("Некорректный ответ сервера: отсутствует поле data");
        return data.isJsonObject() ? data.getAsJsonObject() : new JsonObject();
    }

    private static String errorCode(String raw) {
        if (raw == null || raw.isBlank()) return "";
        try {
            JsonElement parsed = JsonParser.parseString(raw);
            if (!parsed.isJsonObject()) return "";
            JsonElement code = parsed.getAsJsonObject().get("code");
            return code != null && code.isJsonPrimitive() ? code.getAsString() : "";
        } catch (RuntimeException ignored) {
            return "";
        }
    }
}
