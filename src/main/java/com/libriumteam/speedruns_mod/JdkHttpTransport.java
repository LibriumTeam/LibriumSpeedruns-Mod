package com.libriumteam.speedruns_mod;

import java.io.IOException;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;

/** Java 25 HttpClient adapter. HTTP/1.1 avoids cleartext h2c upgrade issues at local proxies. */
public final class JdkHttpTransport implements LibriumApiClient.Transport {
    private final HttpClient client;

    public JdkHttpTransport() { this(Duration.ofSeconds(10)); }

    public JdkHttpTransport(Duration connectTimeout) {
        client = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1).connectTimeout(connectTimeout).build();
    }

    @Override
    public LibriumApiClient.Response send(LibriumApiClient.Request request) throws IOException, InterruptedException {
        HttpRequest.Builder builder = HttpRequest.newBuilder(request.uri()).timeout(request.timeout());
        for (var header : request.headers().entrySet()) builder.header(header.getKey(), header.getValue());
        if (request.method().equals("POST")) {
            builder.POST(HttpRequest.BodyPublishers.ofString(request.body() == null ? "{}" : request.body()));
        } else {
            builder.GET();
        }
        HttpResponse<String> response = client.send(builder.build(), HttpResponse.BodyHandlers.ofString());
        return new LibriumApiClient.Response(response.statusCode(), response.body());
    }
}
