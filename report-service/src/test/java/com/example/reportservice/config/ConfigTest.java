package com.example.reportservice.config;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class ConfigTest {

    @Test
    void parsesDotEnvSyntax() {
        Map<String, String> values = Config.parseDotEnv(List.of(
                "\uFEFF# comment",
                "",
                "PLAIN=value",
                "export EXPORTED=1",
                "SPACED = padded ",
                "DOUBLE=\"with # hash\"",
                "SINGLE='quoted'",
                "EQUALS=a=b",
                "no-equals-line",
                "=novalue"));

        assertEquals("value", values.get("PLAIN"));
        assertEquals("1", values.get("EXPORTED"));
        assertEquals("padded", values.get("SPACED"));
        assertEquals("with # hash", values.get("DOUBLE"));
        assertEquals("quoted", values.get("SINGLE"));
        assertEquals("a=b", values.get("EQUALS"));
        assertEquals(6, values.size());
    }

    @Test
    void appliesDefaults() {
        Config config = Config.from(Map.of("OR_CLIENT_ID", "id", "OR_CLIENT_SECRET", "secret")::get);

        assertEquals("http://127.0.0.1:8080", config.managerUrl());
        assertEquals("http://127.0.0.1:8081/auth", config.keycloakUrl());
        assertEquals("master", config.realm());
        assertEquals(5000, config.port());
        assertEquals("http://localhost:5000", config.serviceUrl());
        assertEquals("", config.basePath());
        assertFalse(config.insecureTls());
        assertFalse(config.globalService());
        assertTrue(config.requireLogin());
        assertEquals(Path.of("data/reports"), config.reportsDir());
    }

    @Test
    void turnsTheLoginOffOnlyForFalseAndRefusesAnyOtherValueThanTrueOrFalse() {
        assertFalse(Config.from(withLogin("false")::get).requireLogin());
        assertTrue(Config.from(withLogin("true")::get).requireLogin());
        for (String value : List.of("no", "False", "0", "")) {
            IllegalArgumentException e =
                    assertThrows(IllegalArgumentException.class, () -> Config.from(withLogin(value)::get));
            assertTrue(e.getMessage().contains("REQUIRE_LOGIN"), value);
        }
    }

    private static Map<String, String> withLogin(String requireLogin) {
        return Map.of("OR_CLIENT_ID", "id", "OR_CLIENT_SECRET", "secret", "REQUIRE_LOGIN", requireLogin);
    }

    @Test
    void takesTheAddressOfTheServiceWithItsPathAsTheBasePath() {
        Config local = Config.from(Map.of("OR_CLIENT_ID", "id", "OR_CLIENT_SECRET", "secret", "PORT", "6000")::get);
        Config proxied = Config.from(Map.of("OR_CLIENT_ID", "id", "OR_CLIENT_SECRET", "secret",
                "SERVICE_URL", "https://example.com/services/report-studio/")::get);

        assertEquals("http://localhost:6000", local.serviceUrl(), "the address follows the port");
        assertEquals("https://example.com/services/report-studio", proxied.serviceUrl());
        assertEquals("/services/report-studio", proxied.basePath());
    }

    @Test
    void refusesAnAddressOfTheServiceThatIsNotAWebAddress() {
        for (String address : List.of("example.com/report-studio", "ftp://example.com", "https://example.com/?a=b",
                "https://example.com/#top", "https:///report-studio", "http://exa mple.com")) {
            IllegalArgumentException e = assertThrows(IllegalArgumentException.class, () -> Config.from(Map.of(
                    "OR_CLIENT_ID", "id", "OR_CLIENT_SECRET", "secret", "SERVICE_URL", address)::get), address);

            assertTrue(e.getMessage().contains("SERVICE_URL"), address);
        }
    }

    @Test
    void readsOverrides() {
        Config config = Config.from(Map.of(
                "OR_CLIENT_ID", "id",
                "OR_CLIENT_SECRET", "secret",
                "OR_MANAGER", "https://localhost",
                "OR_REALM", "building",
                "PORT", "6000",
                "OR_INSECURE_TLS", "TRUE",
                "REPORTS_DIR", "/var/lib/report-studio")::get);

        assertEquals("https://localhost", config.managerUrl());
        assertEquals("building", config.realm());
        assertEquals(6000, config.port());
        assertTrue(config.insecureTls());
        assertEquals(Path.of("/var/lib/report-studio"), config.reportsDir());
    }

    @Test
    void registersAsAGlobalServiceFromTheMasterRealm() {
        Config config = Config.from(Map.of(
                "OR_CLIENT_ID", "id", "OR_CLIENT_SECRET", "secret", "OR_GLOBAL_SERVICE", "true")::get);

        assertTrue(config.globalService());
        assertEquals("master", config.realm());
    }

    @Test
    void refusesAGlobalServiceOutsideTheMasterRealm() {
        IllegalArgumentException e = assertThrows(IllegalArgumentException.class, () -> Config.from(Map.of(
                "OR_CLIENT_ID", "id",
                "OR_CLIENT_SECRET", "secret",
                "OR_REALM", "building",
                "OR_GLOBAL_SERVICE", "true")::get));

        assertTrue(e.getMessage().contains("OR_REALM=master"));
    }

    @Test
    void requiresCredentials() {
        IllegalArgumentException e = assertThrows(IllegalArgumentException.class,
                () -> Config.from(Map.of("OR_CLIENT_ID", "id")::get));

        assertTrue(e.getMessage().contains("OR_CLIENT_SECRET"));
    }

    @Test
    void toStringHidesSecret() {
        Config config = Config.from(Map.of("OR_CLIENT_ID", "id", "OR_CLIENT_SECRET", "hunter2")::get);

        assertFalse(config.toString().contains("hunter2"));
    }
}
