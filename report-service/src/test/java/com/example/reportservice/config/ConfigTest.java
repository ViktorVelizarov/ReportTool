package com.example.reportservice.config;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Path;
import java.time.Duration;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class ConfigTest {

  private static final Map<String, String> CREDENTIALS =
      Map.of("OR_CLIENT_ID", "id", "OR_CLIENT_SECRET", "secret");

  /** The configuration of a service that has its credentials and these settings. */
  private static Config configWith(Map<String, String> settings) {
    Map<String, String> env = new HashMap<>(CREDENTIALS);
    env.putAll(settings);
    return Config.from(env::get);
  }

  private static String refusal(Map<String, String> settings) {
    return assertThrows(IllegalArgumentException.class, () -> configWith(settings)).getMessage();
  }

  @Test
  void parsesDotEnvSyntax() {
    Map<String, String> values =
        Config.parseDotEnv(
            List.of(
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
    assertEquals(
        List.of("http://127.0.0.1:8080"), config.frameAncestors(), "the manager may show the page");
    assertFalse(config.insecureTls());
    assertFalse(config.globalService());
    assertTrue(config.requireLogin());
    assertEquals(Path.of("data/reports"), config.reportsDir());
    assertNull(config.ai(), "AI text is not set up");
    assertNull(config.mail(), "email is not set up");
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
    return Map.of(
        "OR_CLIENT_ID", "id", "OR_CLIENT_SECRET", "secret", "REQUIRE_LOGIN", requireLogin);
  }

  @Test
  void takesTheAddressOfTheServiceWithItsPathAsTheBasePath() {
    Config local =
        Config.from(
            Map.of("OR_CLIENT_ID", "id", "OR_CLIENT_SECRET", "secret", "PORT", "6000")::get);
    Config proxied =
        Config.from(
            Map.of(
                    "OR_CLIENT_ID",
                    "id",
                    "OR_CLIENT_SECRET",
                    "secret",
                    "SERVICE_URL",
                    "https://example.com/services/report-studio/")
                ::get);

    assertEquals("http://localhost:6000", local.serviceUrl(), "the address follows the port");
    assertEquals("https://example.com/services/report-studio", proxied.serviceUrl());
    assertEquals("/services/report-studio", proxied.basePath());
  }

  @Test
  void refusesAnAddressOfTheServiceThatIsNotAWebAddress() {
    for (String address :
        List.of(
            "example.com/report-studio",
            "ftp://example.com",
            "https://example.com/?a=b",
            "https://example.com/#top",
            "https:///report-studio",
            "http://exa mple.com")) {
      IllegalArgumentException e =
          assertThrows(
              IllegalArgumentException.class,
              () ->
                  Config.from(
                      Map.of(
                              "OR_CLIENT_ID",
                              "id",
                              "OR_CLIENT_SECRET",
                              "secret",
                              "SERVICE_URL",
                              address)
                          ::get),
              address);

      assertTrue(e.getMessage().contains("SERVICE_URL"), address);
    }
  }

  @Test
  void linksToTheManagerOnTheHostOfTheServiceUnlessItsAddressIsSet() {
    Config proxied =
        Config.from(
            Map.of(
                    "OR_CLIENT_ID",
                    "id",
                    "OR_CLIENT_SECRET",
                    "secret",
                    "SERVICE_URL",
                    "https://example.com:8443/services/report-studio")
                ::get);
    Config elsewhere =
        Config.from(
            Map.of(
                    "OR_CLIENT_ID",
                    "id",
                    "OR_CLIENT_SECRET",
                    "secret",
                    "MANAGER_PUBLIC_URL",
                    "https://manager.example.com/")
                ::get);

    assertEquals("https://example.com:8443/manager", proxied.managerPublicUrl());
    assertEquals("https://manager.example.com", elsewhere.managerPublicUrl());
    IllegalArgumentException e =
        assertThrows(
            IllegalArgumentException.class,
            () ->
                Config.from(
                    Map.of(
                            "OR_CLIENT_ID",
                            "id",
                            "OR_CLIENT_SECRET",
                            "secret",
                            "MANAGER_PUBLIC_URL",
                            "https://example.com/manager/?realm=x")
                        ::get));
    assertTrue(e.getMessage().startsWith("MANAGER_PUBLIC_URL must be "), e.getMessage());
  }

  @Test
  void letsThePagesOfTheManagerShowTheInterfaceInAFrame() {
    Config byDefault =
        Config.from(
            Map.of(
                    "OR_CLIENT_ID",
                    "id",
                    "OR_CLIENT_SECRET",
                    "secret",
                    "OR_MANAGER",
                    "https://localhost/")
                ::get);
    Config named =
        Config.from(
            Map.of(
                    "OR_CLIENT_ID",
                    "id",
                    "OR_CLIENT_SECRET",
                    "secret",
                    "FRAME_ANCESTORS",
                    " https://manager.example.com/manager  http://localhost:8080 ")
                ::get);
    Config none =
        Config.from(
            Map.of("OR_CLIENT_ID", "id", "OR_CLIENT_SECRET", "secret", "FRAME_ANCESTORS", "")::get);

    assertEquals(
        List.of("https://localhost"), byDefault.frameAncestors(), "the address of the manager");
    assertEquals(
        List.of("https://manager.example.com", "http://localhost:8080"), named.frameAncestors());
    assertEquals(List.of(), none.frameAncestors(), "only the service's own address");
  }

  @Test
  void refusesAFrameAncestorThatIsNotAWebAddress() {
    for (String value :
        List.of(
            "*",
            "'none'",
            "manager.example.com",
            "https://user@manager.example.com",
            "https://manager.example.com/?a=b",
            "javascript:alert(1)")) {
      IllegalArgumentException e =
          assertThrows(
              IllegalArgumentException.class,
              () ->
                  Config.from(
                      Map.of(
                              "OR_CLIENT_ID",
                              "id",
                              "OR_CLIENT_SECRET",
                              "secret",
                              "FRAME_ANCESTORS",
                              value)
                          ::get),
              value);

      assertTrue(e.getMessage().contains("FRAME_ANCESTORS"), value);
    }
  }

  @Test
  void readsOverrides() {
    Config config =
        Config.from(
            Map.of(
                    "OR_CLIENT_ID", "id",
                    "OR_CLIENT_SECRET", "secret",
                    "OR_MANAGER", "https://localhost",
                    "OR_REALM", "building",
                    "PORT", "6000",
                    "OR_INSECURE_TLS", "TRUE",
                    "REPORTS_DIR", "/var/lib/report-studio")
                ::get);

    assertEquals("https://localhost", config.managerUrl());
    assertEquals("building", config.realm());
    assertEquals(6000, config.port());
    assertTrue(config.insecureTls());
    assertEquals(Path.of("/var/lib/report-studio"), config.reportsDir());
  }

  @Test
  void registersAsAGlobalServiceFromTheMasterRealm() {
    Config config =
        Config.from(
            Map.of("OR_CLIENT_ID", "id", "OR_CLIENT_SECRET", "secret", "OR_GLOBAL_SERVICE", "true")
                ::get);

    assertTrue(config.globalService());
    assertEquals("master", config.realm());
  }

  @Test
  void refusesAGlobalServiceOutsideTheMasterRealm() {
    IllegalArgumentException e =
        assertThrows(
            IllegalArgumentException.class,
            () ->
                Config.from(
                    Map.of(
                            "OR_CLIENT_ID", "id",
                            "OR_CLIENT_SECRET", "secret",
                            "OR_REALM", "building",
                            "OR_GLOBAL_SERVICE", "true")
                        ::get));

    assertTrue(e.getMessage().contains("OR_REALM=master"));
  }

  @Test
  void requiresCredentials() {
    IllegalArgumentException e =
        assertThrows(
            IllegalArgumentException.class, () -> Config.from(Map.of("OR_CLIENT_ID", "id")::get));

    assertTrue(e.getMessage().contains("OR_CLIENT_SECRET"));
  }

  @Test
  void readsTheModelThatWritesTheText() {
    AiSettings ai =
        configWith(
                Map.of(
                    "AI_BASE_URL", " https://api.example.org/v1/ ",
                    "AI_MODEL", " writer-1 ",
                    "AI_API_KEY", " sk-123 ",
                    "AI_TIMEOUT_SECONDS", " 45 "))
            .ai();

    assertEquals(
        "https://api.example.org/v1",
        ai.baseUrl(),
        "without the slash, so that a path can be added");
    assertEquals("writer-1", ai.model());
    assertEquals("sk-123", ai.apiKey());
    assertEquals(Duration.ofSeconds(45), ai.timeout());
    assertEquals("api.example.org", ai.host());
  }

  @Test
  void aLocalModelNeedsNoKeyAndWaitsHalfAMinuteByDefault() {
    AiSettings ai =
        configWith(
                Map.of(
                    "AI_BASE_URL",
                    "http://localhost:11434/v1",
                    "AI_MODEL",
                    "llama3.2",
                    "AI_API_KEY",
                    ""))
            .ai();

    assertEquals("http://localhost:11434/v1", ai.baseUrl());
    assertNull(ai.apiKey());
    assertEquals(Duration.ofSeconds(30), ai.timeout());
    assertEquals("localhost", ai.host());
  }

  @Test
  void aiTextIsNotSetUpWhenItsSettingsAreEmpty() {
    assertNull(configWith(Map.of("AI_BASE_URL", "", "AI_MODEL", " ")).ai());
    // a key and a time limit alone set nothing up, and are not looked at
    assertNull(configWith(Map.of("AI_API_KEY", "sk-123", "AI_TIMEOUT_SECONDS", "soon")).ai());
  }

  @Test
  void refusesAnAddressWithoutAModelAndAModelWithoutAnAddress() {
    String noModel = refusal(Map.of("AI_BASE_URL", "https://api.example.org/v1"));
    String noAddress = refusal(Map.of("AI_MODEL", "writer-1", "AI_BASE_URL", " "));

    assertTrue(noModel.contains("AI_MODEL is missing"), noModel);
    assertTrue(noAddress.contains("AI_BASE_URL is missing"), noAddress);
  }

  @Test
  void refusesAnAddressOfTheModelThatIsNotAWebAddress() {
    for (String address :
        List.of(
            "localhost:11434/v1",
            "api.example.org/v1",
            "ftp://api.example.org/v1",
            "https:///v1",
            "https://api.example.org/v1?key=sk-123",
            "https://api.example.org/v1#top",
            "https://api.example.org/a b",
            "sk-123")) {
      String message = refusal(Map.of("AI_BASE_URL", address, "AI_MODEL", "writer-1"));

      assertTrue(message.contains("AI_BASE_URL must be"), address);
      assertFalse(message.contains("sk-123"), "a key in the wrong setting stays out of the log");
    }
  }

  @Test
  void refusesATimeLimitThatIsNotAWholeNumberOfSeconds() {
    for (String seconds : List.of("0", "-5", "1.5", "30s", "soon")) {
      String message =
          refusal(
              Map.of(
                  "AI_BASE_URL", "https://api.example.org/v1",
                  "AI_MODEL", "writer-1",
                  "AI_TIMEOUT_SECONDS", seconds));

      assertTrue(message.contains("AI_TIMEOUT_SECONDS"), seconds);
    }
  }

  @Test
  void readsTheMailServerWithTheSettingsOfTheManager() {
    MailSettings mail =
        configWith(
                Map.of(
                    "OR_EMAIL_HOST", " smtp.example.com ",
                    "OR_EMAIL_PORT", "2525",
                    "OR_EMAIL_USER", "reports",
                    "OR_EMAIL_PASSWORD", "hunter3",
                    "OR_EMAIL_FROM", "Report Studio <reports@example.com>"))
            .mail();

    assertEquals(
        new MailSettings(
            "smtp.example.com",
            2525,
            "reports",
            "hunter3",
            true,
            "smtp",
            "Report Studio <reports@example.com>"),
        mail);
  }

  @Test
  void aMailServerForTestingNeedsNoLoginAndTheManagersDefaultsApply() {
    MailSettings mail = configWith(Map.of("OR_EMAIL_HOST", "mailpit", "OR_EMAIL_USER", "")).mail();

    assertEquals(
        new MailSettings("mailpit", 587, null, null, true, "smtp", "no-reply@localhost"), mail);
  }

  @Test
  void emailIsNotSetUpWithoutAHost() {
    assertNull(configWith(Map.of("OR_EMAIL_HOST", " ", "OR_EMAIL_PORT", "port")).mail());
  }

  @Test
  void refusesAUserWithoutAPasswordAndAPasswordWithoutAUser() {
    String noPassword = refusal(Map.of("OR_EMAIL_HOST", "mailpit", "OR_EMAIL_USER", "reports"));
    String noUser = refusal(Map.of("OR_EMAIL_HOST", "mailpit", "OR_EMAIL_PASSWORD", "hunter3"));

    assertTrue(noPassword.contains("OR_EMAIL_PASSWORD is missing"), noPassword);
    assertTrue(noUser.contains("OR_EMAIL_USER is missing"), noUser);
    assertFalse(noUser.contains("hunter3"));
  }

  @Test
  void encryptsWithStartTlsUnlessItIsTurnedOffAndThenTakesTheProtocol() {
    assertEquals("smtps", mail("OR_EMAIL_TLS", "false", "OR_EMAIL_PROTOCOL", "smtps").protocol());
    assertEquals("smtp", mail("OR_EMAIL_TLS", "false").protocol());
    assertFalse(mail("OR_EMAIL_TLS", "false").startTls());
    assertEquals(
        "smtp", mail("OR_EMAIL_TLS", "true", "OR_EMAIL_PROTOCOL", "smtps").protocol(), "STARTTLS");
    for (String value : List.of("no", "False", "0")) {
      String message = refusal(Map.of("OR_EMAIL_HOST", "mailpit", "OR_EMAIL_TLS", value));
      assertTrue(message.contains("OR_EMAIL_TLS"), value);
    }
    String message =
        refusal(
            Map.of(
                "OR_EMAIL_HOST", "mailpit", "OR_EMAIL_TLS", "false", "OR_EMAIL_PROTOCOL", "imap"));
    assertTrue(message.contains("OR_EMAIL_PROTOCOL"), message);
  }

  private static MailSettings mail(String... settings) {
    Map<String, String> env = new HashMap<>(Map.of("OR_EMAIL_HOST", "mailpit"));
    for (int i = 0; i < settings.length; i += 2) {
      env.put(settings[i], settings[i + 1]);
    }
    return configWith(env).mail();
  }

  @Test
  void refusesAPortThatIsNotAPortNumberAndAnAddressToSendFromThatIsNotAnEmailAddress() {
    for (String port : List.of("0", "65536", "smtp", "25.0")) {
      String message = refusal(Map.of("OR_EMAIL_HOST", "mailpit", "OR_EMAIL_PORT", port));
      assertTrue(message.contains("OR_EMAIL_PORT"), port);
    }
    for (String from : List.of("reports", "reports@", "Report Studio reports@example.com")) {
      String message = refusal(Map.of("OR_EMAIL_HOST", "mailpit", "OR_EMAIL_FROM", from));
      assertTrue(message.contains("OR_EMAIL_FROM"), from);
    }
  }

  @Test
  void toStringHidesSecrets() {
    Config config =
        Config.from(
            Map.of(
                    "OR_CLIENT_ID", "id",
                    "OR_CLIENT_SECRET", "hunter2",
                    "AI_BASE_URL", "https://api.example.org/v1",
                    "AI_MODEL", "writer-1",
                    "AI_API_KEY", "sk-123",
                    "OR_EMAIL_HOST", "smtp.example.com",
                    "OR_EMAIL_USER", "reports",
                    "OR_EMAIL_PASSWORD", "hunter3")
                ::get);

    assertFalse(config.toString().contains("hunter2"));
    assertFalse(config.toString().contains("sk-123"));
    assertFalse(config.ai().toString().contains("sk-123"));
    assertFalse(config.toString().contains("hunter3"));
    assertFalse(config.mail().toString().contains("hunter3"));
    assertTrue(config.toString().contains("writer-1"), "the model is no secret");
    assertTrue(config.toString().contains("smtp.example.com"), "the mail server is no secret");
  }
}
