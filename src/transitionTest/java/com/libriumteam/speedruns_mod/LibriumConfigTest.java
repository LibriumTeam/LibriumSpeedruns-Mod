package com.libriumteam.speedruns_mod;

/** Standalone regression checks for persisted client addresses and session ownership. */
public final class LibriumConfigTest {
    private static void check(boolean value, String message) {
        if (!value) throw new AssertionError(message);
    }

    private static void rejected(String site, String api, String message) {
        try {
            new LibriumConfig(site, api, "", "");
        } catch (IllegalArgumentException expected) {
            return;
        }
        throw new AssertionError(message);
    }

    public static void main(String[] args) {
        var defaults = new LibriumConfig(null, null, null, null);
        check(defaults.site().equals("https://libriumhub.com"), "Production site must be the default");
        check(defaults.api().equals("https://libriumhub.com/api/speedruns"), "Production API must be the default");

        var local = new LibriumConfig(" http://localhost:4003/ ", "http://localhost:4001/speedruns/", "", "");
        check(local.site().equals("http://localhost:4003"), "A manual local site must be preserved and normalized");
        check(local.api().equals("http://localhost:4001/speedruns"), "A manual local API must be preserved and normalized");

        var oldProduction = new LibriumConfig("https://libriumhub.com", "https://libriumhub.com/speedruns", "token", "");
        check(oldProduction.api().equals("https://libriumhub.com/api/speedruns"), "The old production API path must be repaired");
        check(oldProduction.refreshToken().isEmpty(), "A legacy unbound token must not be sent to a repaired API");

        var dev = new LibriumConfig("https://devp.libriumhub.com", "https://devp.libriumhub.com/speedruns/", "", "");
        check(dev.api().equals("https://devp.libriumhub.com/api/speedruns"), "An explicit dev API must be preserved and repaired");

        var custom = new LibriumConfig("https://example.test", "https://example.test/speedruns", "", "");
        check(custom.api().equals("https://example.test/speedruns"), "A custom manual API path must not be rewritten");

        String api = "https://libriumhub.com/api/speedruns";
        var bound = new LibriumConfig("https://libriumhub.com", api, "token", api);
        check(bound.refreshToken().equals("token"), "A token bound to the unchanged API must be kept");

        var siteChanged = new LibriumConfig("http://localhost:4003", api, "token", api);
        check(siteChanged.refreshToken().equals("token"), "Changing only the site must not discard an API-bound token");

        var moved = new LibriumConfig("http://localhost:4003", "http://localhost:4001/speedruns", "token", api);
        check(moved.refreshToken().isEmpty() && moved.tokenApi().isEmpty(), "Changing the API must discard its old session");

        rejected("ftp://libriumhub.com", api, "Non-HTTP schemes must be rejected");
        rejected("libriumhub.com", api, "Addresses without a scheme must be rejected");
        rejected("https://libriumhub.com", "https://libriumhub.com/api/speedruns?x=1", "Query strings must be rejected");
        rejected("https://libriumhub.com", "not a url", "Invalid URIs must be rejected");
    }
}
