package com.libriumteam.speedruns_mod;

import java.net.URI;
import java.net.URISyntaxException;
import java.util.Set;

/** Validated, normalized client addresses and the API that owns the stored session. */
public record LibriumConfig(String site, String api, String refreshToken, String tokenApi) {
    public static final String DEFAULT_SITE = "https://libriumhub.com";
    public static final String DEFAULT_API = DEFAULT_SITE + "/api/speedruns";
    private static final Set<String> LIBRIUM_SITES = Set.of(DEFAULT_SITE, "https://devp.libriumhub.com");

    public LibriumConfig {
        site = address(site, DEFAULT_SITE, "сайта");
        api = address(api, DEFAULT_API, "API");

        // Old builds wrote the API without its /api prefix when the site and API shared a host.
        if (LIBRIUM_SITES.contains(site) && api.equals(site + "/speedruns")) {
            api = site + "/api/speedruns";
        }

        refreshToken = refreshToken == null ? "" : refreshToken;
        tokenApi = tokenApi == null ? "" : tokenApi.trim();
        if (refreshToken.isEmpty() || !api.equals(tokenApi)) {
            refreshToken = "";
            tokenApi = "";
        }
    }

    private static String address(String raw, String fallback, String label) {
        String value = raw == null ? "" : raw.trim();
        while (value.endsWith("/")) value = value.substring(0, value.length() - 1);
        if (value.isEmpty()) return fallback;

        final URI uri;
        try {
            uri = new URI(value);
        } catch (URISyntaxException e) {
            throw new IllegalArgumentException("Некорректный адрес " + label);
        }
        String scheme = uri.getScheme();
        boolean http = "http".equalsIgnoreCase(scheme) || "https".equalsIgnoreCase(scheme);
        if (!http || uri.getHost() == null || uri.getHost().isBlank() || uri.getRawUserInfo() != null
                || uri.getRawQuery() != null || uri.getRawFragment() != null) {
            throw new IllegalArgumentException("Адрес " + label + " должен быть HTTP(S) URL без параметров и фрагмента");
        }
        return value;
    }
}
