package com.example.reportservice.openremote;

import com.example.reportservice.config.Config;
import com.example.reportservice.json.Json;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;
import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Authenticated JSON client for the OpenRemote manager REST API ({@code /api/{realm}/...}).
 *
 * <p>Authenticates as a Keycloak service user (client credentials) and caches the access token
 * until shortly before it expires. It calls the API as that service user, or, with {@link #as}, as
 * a user who is logged in.
 *
 * <p>The manager checks a token against the realm in the path, so a token is only good for the API
 * of its own realm, also when the user is a super user (a user of the master realm with the {@code
 * admin} realm role). A super user reads another realm by naming it in the request, as the
 * manager's own UI does: in an asset query.
 */
public final class ManagerClient implements ManagerApi {

  private static final Logger LOG = LoggerFactory.getLogger(ManagerClient.class);
  private static final Duration TIMEOUT = Duration.ofSeconds(10);
  private static final long TOKEN_REFRESH_MARGIN_SECONDS = 10;

  private final Config config;
  private final HttpClient http;
  private String token;
  private Instant tokenExpiry = Instant.MIN;

  public ManagerClient(Config config) {
    this.config = config;
    if (config.insecureTls()) {
      LOG.warn("OR_INSECURE_TLS=true: TLS certificates are NOT verified");
    }
    this.http = HttpClients.create(config.insecureTls());
  }

  /** The realm of the service user: the one it logs in to. */
  public String realm() {
    return config.realm();
  }

  /** Calls the API as the service user, in its realm. */
  @Override
  public JsonNode request(String method, String path, JsonNode body)
      throws IOException, InterruptedException {
    return call(config.realm(), token(), method, path, body);
  }

  /**
   * The API as a user who is logged in to {@code realm}: the calls go to the API of that realm with
   * the access token of the user, so the manager applies its own rules to them, as to the calls of
   * its own UI: a user reads only their own realm, needs the role {@code read:assets}, and a
   * restricted user reads only the assets that are linked to them, with only the attributes that
   * may be read by restricted users. Without a token (REQUIRE_LOGIN=false) the calls are those of
   * the service user.
   */
  public ManagerApi as(String realm, String token) {
    return token == null ? this : (method, path, body) -> call(realm, token, method, path, body);
  }

  /** Calls {@code /api/{realm}{path}} with the token; a non-null body is sent as JSON. */
  private JsonNode call(String realm, String token, String method, String path, JsonNode body)
      throws IOException, InterruptedException {
    String url = config.managerUrl() + "/api/" + realm + path;
    HttpRequest.Builder request =
        HttpRequest.newBuilder(URI.create(url)).header("Authorization", "Bearer " + token);
    if (body != null) {
      request
          .header("Content-Type", "application/json")
          .method(method, HttpRequest.BodyPublishers.ofByteArray(Json.write(body)));
    } else {
      request.method(method, HttpRequest.BodyPublishers.noBody());
    }
    return send(request);
  }

  /** A file of the manager: its content type, as the manager gives it, and its content. */
  public record ManagerFile(String contentType, byte[] content) {}

  /**
   * The file that the manager serves at {@code path}, such as the image of a logo. It is a file
   * that a browser loads without logging in, so no token is sent.
   *
   * @throws HttpStatusException on a non-2xx response
   */
  public ManagerFile file(String path) throws IOException, InterruptedException {
    URI address;
    try {
      address = URI.create(config.managerUrl() + path);
    } catch (IllegalArgumentException e) {
      throw new IOException("Not an address on the manager: " + path, e);
    }
    HttpResponse<byte[]> response =
        http.send(
            HttpRequest.newBuilder(address).timeout(TIMEOUT).GET().build(),
            HttpResponse.BodyHandlers.ofByteArray());
    if (response.statusCode() < 200 || response.statusCode() >= 300) {
      throw new HttpStatusException(response.statusCode(), response.body());
    }
    return new ManagerFile(
        response.headers().firstValue("Content-Type").orElse(""), response.body());
  }

  /**
   * Maps a manager response to a type. A response of the wrong shape is an {@link IOException},
   * like any other bad answer from the manager.
   */
  public static <T> T convert(JsonNode response, TypeReference<T> type) throws IOException {
    if (response == null) {
      throw new IOException("Empty response from OpenRemote");
    }
    try {
      return Json.convert(response, type);
    } catch (IllegalArgumentException e) {
      throw new IOException("Unexpected response format from OpenRemote", e);
    }
  }

  private synchronized String token() throws IOException, InterruptedException {
    return Instant.now().isBefore(tokenExpiry) ? token : newToken();
  }

  /**
   * A new access token of the service user, which lives as long as Keycloak lets a token live: for
   * a page that calls this service as the service user, as the page that prints a scheduled report
   * does. A token that is kept might expire before such a page is done: Keycloak may let a token
   * live for only a minute.
   */
  public synchronized String newToken() throws IOException, InterruptedException {
    String form =
        "grant_type=client_credentials"
            + "&client_id="
            + URLEncoder.encode(config.clientId(), StandardCharsets.UTF_8)
            + "&client_secret="
            + URLEncoder.encode(config.clientSecret(), StandardCharsets.UTF_8);
    String url =
        config.keycloakUrl() + "/realms/" + config.realm() + "/protocol/openid-connect/token";
    JsonNode response =
        send(
            HttpRequest.newBuilder(URI.create(url))
                .header("Content-Type", "application/x-www-form-urlencoded")
                .POST(HttpRequest.BodyPublishers.ofString(form)));
    if (response == null || !response.hasNonNull("access_token")) {
      throw new IOException("Keycloak response contains no access_token");
    }
    token = response.get("access_token").asText();
    long lifetime = response.path("expires_in").asLong(0);
    tokenExpiry = Instant.now().plusSeconds(Math.max(0, lifetime - TOKEN_REFRESH_MARGIN_SECONDS));
    return token;
  }

  /** Sends the request; returns the parsed JSON body, or null for an empty one. */
  private JsonNode send(HttpRequest.Builder request) throws IOException, InterruptedException {
    HttpResponse<byte[]> response =
        http.send(request.timeout(TIMEOUT).build(), HttpResponse.BodyHandlers.ofByteArray());
    if (response.statusCode() < 200 || response.statusCode() >= 300) {
      throw new HttpStatusException(response.statusCode(), response.body());
    }
    return response.body().length > 0 ? Json.read(response.body()) : null;
  }
}
