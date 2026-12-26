package com.libriumteam.speedruns_mod;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLConnection;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Locale;
import java.util.Map;

/**
 * Java 8-compatible HTTP/1.1 transport for the REST contract.
 *
 * <p>It preserves the request methods and headers (including Bearer), connect/read timeouts,
 * disabled redirect following and the platform's standard HTTPS trust and hostname checks.</p>
 */
public final class JdkHttpTransport implements LibriumApiClient.Transport {
    static {
        // HttpURLConnection silently retries POST once on connection loss by default.
        // The Librium contract retries idempotent operations explicitly with the same eventId,
        // so disable transport-level POST replay before HttpURLConnection is initialized.
        if (System.getProperty("sun.net.http.retryPost") == null) {
            System.setProperty("sun.net.http.retryPost", "false");
        }
    }

    private final Duration connectTimeout;

    public JdkHttpTransport() { this(Duration.ofSeconds(10)); }

    public JdkHttpTransport(Duration connectTimeout) {
        if (connectTimeout == null || connectTimeout.isNegative()) throw new IllegalArgumentException("connectTimeout");
        this.connectTimeout = connectTimeout;
    }

    @Override
    public LibriumApiClient.Response send(LibriumApiClient.Request request) throws IOException, InterruptedException {
        if (Thread.interrupted()) throw new InterruptedException();
        if (request == null) throw new IOException("HTTP request is missing");
        String method = request.method() == null ? "GET" : request.method().toUpperCase(Locale.ROOT);
        if (!method.equals("GET") && !method.equals("POST")) {
            throw new IOException("Unsupported HTTP method: " + method);
        }
        HttpURLConnection connection = null;
        try {
            URL url = request.uri().toURL();
            URLConnection raw = url.openConnection();
            if (!(raw instanceof HttpURLConnection)) {
                throw new IOException("Unsupported URL scheme: " + url.getProtocol());
            }
            connection = (HttpURLConnection) raw;
            connection.setInstanceFollowRedirects(false);
            connection.setUseCaches(false);
            connection.setConnectTimeout(toTimeoutMillis(connectTimeout));
            connection.setReadTimeout(toTimeoutMillis(request.timeout()));
            connection.setRequestMethod(method);
            for (Map.Entry<String, String> header : request.headers().entrySet()) {
                if (header.getKey() != null && header.getValue() != null) {
                    connection.setRequestProperty(header.getKey(), header.getValue());
                }
            }
            // HttpsURLConnection keeps the platform default SSLContext/SocketFactory and
            // hostname verifier; TLS validation is never weakened or bypassed here.
            if (method.equals("POST")) {
                byte[] payload = (request.body() == null ? "{}" : request.body()).getBytes(StandardCharsets.UTF_8);
                connection.setDoOutput(true);
                try (OutputStream output = connection.getOutputStream()) {
                    output.write(payload);
                }
            }
            int status = connection.getResponseCode();
            InputStream stream = status >= 400 ? connection.getErrorStream() : connection.getInputStream();
            byte[] body = new byte[0];
            if (stream != null) {
                try (InputStream input = stream; ByteArrayOutputStream output = new ByteArrayOutputStream()) {
                    byte[] buffer = new byte[8192];
                    int read;
                    while ((read = input.read(buffer)) != -1) output.write(buffer, 0, read);
                    body = output.toByteArray();
                }
            }
            return new LibriumApiClient.Response(status, new String(body, StandardCharsets.UTF_8));
        } finally {
            if (connection != null) connection.disconnect();
        }
    }

    private static int toTimeoutMillis(Duration timeout) {
        if (timeout == null) return 0;
        long millis = timeout.toMillis();
        if (millis <= 0L) return 0;
        return (int) Math.min(Integer.MAX_VALUE, millis);
    }
}
