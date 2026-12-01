package com.example.reportservice.auth;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.example.reportservice.support.FakeKeycloak;
import java.io.IOException;
import java.net.http.HttpClient;
import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class AccessTokensTest {

  private static final String INVALID = "the login is not valid";

  private FakeKeycloak keycloak;
  private AccessTokens tokens;

  @BeforeEach
  void setUp() throws IOException {
    keycloak = new FakeKeycloak("master", "smartcity");
    tokens = new AccessTokens(keycloak.url(), "master", HttpClient.newHttpClient());
  }

  @AfterEach
  void tearDown() {
    keycloak.close();
  }

  private User login(String token) throws Exception {
    return tokens.authenticate("Bearer " + token);
  }

  /** The reason that the header is refused for. */
  private String refusal(String authorization) {
    return assertThrows(LoginException.class, () -> tokens.authenticate(authorization))
        .getMessage();
  }

  @Test
  void letsInAUserOfTheRealmOfTheTokenWithTheRolesThatItHasOnTheManagerAndTheToken()
      throws Exception {
    String token =
        keycloak
            .token("smartcity")
            .roles("read:services", "write:services", "read:assets")
            .signed();

    User user = login(token);

    assertEquals(
        new User(
            "smartcity",
            "jan",
            false,
            Set.of("read:services", "write:services", "read:assets"),
            token),
        user);
    assertFalse(user.toString().contains(token), "the token stays out of logs");
  }

  @Test
  void knowsASuperUserByTheRealmRoleAdminInTheMasterRealmOnly() throws Exception {
    assertTrue(
        login(keycloak.token("master").realmRoles("admin", "default-roles-master").signed())
            .superUser());
    assertFalse(login(keycloak.token("master").signed()).superUser());
    assertFalse(login(keycloak.token("smartcity").realmRoles("admin").signed()).superUser());
  }

  @Test
  void takesTheSchemeBearerInAnyCase() throws Exception {
    assertEquals(
        "smartcity", tokens.authenticate("bearer " + keycloak.token("smartcity").signed()).realm());
  }

  @Test
  void asksForALoginWhenTheRequestHasNoBearerToken() {
    for (String header :
        Arrays.asList(null, "", "Bearer", "Bearer ", "Basic YWRtaW46c2VjcmV0", "token abc")) {
      assertEquals("a login is needed", refusal(header), String.valueOf(header));
    }
  }

  @Test
  void refusesAnExpiredTokenWithTenSecondsOfLeewayForClocksThatDiffer() throws Exception {
    String expired = keycloak.token("smartcity").expiresAt(Instant.now().minusSeconds(20)).signed();
    String justExpired =
        keycloak.token("smartcity").expiresAt(Instant.now().minusSeconds(5)).signed();

    assertEquals("the login has expired", refusal("Bearer " + expired));
    assertEquals("smartcity", login(justExpired).realm());
  }

  @Test
  void refusesATokenThatTheRealmDidNotSign() {
    List<String> forged =
        List.of(
            keycloak
                .token("smartcity")
                .signedWith(FakeKeycloak.newKey("key-1")), // another key, the same ID
            keycloak
                .token("smartcity")
                .signedWith(FakeKeycloak.newKey("key-2")), // a key the realm does not have
            keycloak.token("smartcity").signedWithSecret(new byte[32]), // HS256 instead of RS256
            keycloak.token("smartcity").unsigned(),
            "not.a.token");

    for (String token : forged) {
      assertEquals(INVALID, refusal("Bearer " + token), token);
    }
  }

  @Test
  void refusesATokenOfAnotherIssuerAndOneThatIsNotAnAccessTokenOrDoesNotExpire() {
    List<String> wrong =
        List.of(
            keycloak
                .token("smartcity")
                .claim("iss", "https://other.example/auth/realms/smartcity")
                .signed(),
            keycloak.token("smartcity").claim("typ", "ID").signed(),
            keycloak.token("smartcity").claim("typ", "Refresh").signed(),
            keycloak.token("smartcity").claim("exp", null).signed());

    for (String token : wrong) {
      assertEquals(INVALID, refusal("Bearer " + token), token);
    }
  }

  @Test
  void refusesATokenThatWasMadeForAnotherClientThanTheManagersAsTheManagerDoes() throws Exception {
    String otherApplication =
        keycloak.token("smartcity").claim("azp", "other-application").signed();
    String noClient = keycloak.token("smartcity").claim("azp", null).signed();
    String audience =
        keycloak.token("smartcity").claim("azp", null).claim("aud", List.of("openremote")).signed();
    String serviceUser =
        keycloak
            .token("smartcity")
            .claim("azp", "report-studio")
            .claim("preferred_username", "service-account-report-studio")
            .signed();

    assertEquals(INVALID, refusal("Bearer " + otherApplication));
    assertEquals(INVALID, refusal("Bearer " + noClient));
    assertEquals(
        "jan",
        login(audience).name(),
        "the client in the audience, from another server than Keycloak");
    assertEquals(
        "service-account-report-studio",
        login(serviceUser).name(),
        "a service user names its own client");
  }

  @Test
  void refusesATokenOfARealmThatKeycloakDoesNotHaveOrThatNamesNoRealm() {
    String unknown = keycloak.token("nowhere").signedWith(FakeKeycloak.newKey("key-1"));
    String noRealm = keycloak.token("smartcity").claim("iss", FakeKeycloak.ISSUER_BASE).signed();
    String path =
        keycloak
            .token("smartcity")
            .claim("iss", FakeKeycloak.ISSUER_BASE + "/realms/a/../smartcity")
            .signed();

    assertEquals(INVALID + ": Keycloak has no realm nowhere", refusal("Bearer " + unknown));
    assertEquals(INVALID + ": it names no realm", refusal("Bearer " + noRealm));
    assertEquals(INVALID + ": it names no realm", refusal("Bearer " + path));
  }

  @Test
  void readsWhatKeycloakSaysOfARealmOnceForAllItsTokens() throws Exception {
    for (int i = 0; i < 3; i++) {
      login(keycloak.token("smartcity").signed());
    }
    login(keycloak.token("master").signed());

    assertEquals(
        List.of(
            "GET /auth/realms/smartcity/.well-known/openid-configuration",
            "GET /auth/realms/smartcity/protocol/openid-connect/certs",
            "GET /auth/realms/master/.well-known/openid-configuration",
            "GET /auth/realms/master/protocol/openid-connect/certs"),
        keycloak.requests());
  }

  @Test
  void saysSoWhenKeycloakCannotBeReached() {
    String token = keycloak.token("smartcity").signed();
    keycloak.close();

    assertThrows(IOException.class, () -> login(token));
  }

  @Test
  void tellsThePageToLogInAtTheAddressOfTheIssuerWithTheClientOfTheManager() throws Exception {
    assertEquals(new PageLogin(true, FakeKeycloak.ISSUER_BASE, "openremote"), tokens.pageLogin());
    tokens.pageLogin();
    login(keycloak.token("master").signed());

    assertEquals(
        List.of(
            "GET /auth/realms/master/.well-known/openid-configuration",
            "GET /auth/realms/master/protocol/openid-connect/certs"),
        keycloak.requests(),
        "read once");
  }

  @Test
  void cannotTellThePageWhereToLogInWhenKeycloakDoesNotHaveTheRealmOfTheServiceUser()
      throws IOException {
    try (FakeKeycloak other = new FakeKeycloak("smartcity")) {
      AccessTokens elsewhere = new AccessTokens(other.url(), "master", HttpClient.newHttpClient());

      assertThrows(IOException.class, elsewhere::pageLogin);
    }
  }
}
