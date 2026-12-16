package com.example.reportservice.config;

import java.io.IOException;
import java.net.URI;
import java.net.URISyntaxException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.UnaryOperator;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Service settings, read from environment variables and an optional {@code .env} file (environment
 * wins).
 *
 * @param realm the realm of the service user, which is also the realm that is read when a request
 *     names none
 * @param serviceUrl the address that the manager opens the web interface at, without a slash at the
 *     end, such as {@code https://example.com/services/report-studio} behind OpenRemote's proxy
 * @param managerPublicUrl the address at which people open the manager in their browser, without a
 *     slash at the end, such as {@code https://example.com/manager}, which the emails to a report
 *     admin link to
 * @param frameAncestors the addresses besides the service's own that may show the web interface in
 *     a frame, as origins such as {@code https://manager.example.com}: those of the manager
 * @param globalService whether the service registers as a global service, which the manager shows
 *     in every realm
 * @param requireLogin whether a request needs the access token of a user who is logged in to
 *     OpenRemote
 * @param reportsDir the folder in which the report templates are kept
 * @param ai the model that writes the text of a report, or null when AI text is not set up
 * @param mail the mail server that the reports of the schedules are sent through, or null when
 *     email is not set up
 */
public record Config(
    String managerUrl,
    String keycloakUrl,
    String realm,
    String clientId,
    String clientSecret,
    int port,
    String serviceUrl,
    String managerPublicUrl,
    List<String> frameAncestors,
    boolean insecureTls,
    boolean globalService,
    boolean requireLogin,
    Path reportsDir,
    AiSettings ai,
    MailSettings mail) {

  private static final Logger LOG = LoggerFactory.getLogger(Config.class);
  private static final Path ENV_FILE = Path.of(".env");
  private static final String MASTER_REALM = "master";

  /**
   * @throws IllegalArgumentException if a required setting is missing or invalid
   */
  public static Config load() throws IOException {
    Map<String, String> dotenv = readDotEnv();
    return from(
        name -> {
          String value = System.getenv(name);
          return value != null ? value : dotenv.get(name);
        });
  }

  private static Map<String, String> readDotEnv() throws IOException {
    if (!Files.isRegularFile(ENV_FILE)) {
      return Map.of();
    }
    Map<String, String> values = parseDotEnv(Files.readAllLines(ENV_FILE));
    LOG.info("Loaded {} settings from {}", values.size(), ENV_FILE.toAbsolutePath());
    return values;
  }

  static Config from(UnaryOperator<String> env) {
    String realm = optional(env, "OR_REALM", MASTER_REALM);
    boolean globalService = Boolean.parseBoolean(optional(env, "OR_GLOBAL_SERVICE", "false"));
    if (globalService && !realm.equals(MASTER_REALM)) {
      throw new IllegalArgumentException(
          "OR_GLOBAL_SERVICE=true needs OR_REALM="
              + MASTER_REALM
              + ": the manager only accepts global services from a super user of the master realm");
    }
    int port = Integer.parseInt(optional(env, "PORT", "5000"));
    String managerUrl = optional(env, "OR_MANAGER", "http://127.0.0.1:8080");
    String managerOrigin = originOf(managerUrl);
    String serviceUrl =
        webAddress("SERVICE_URL", optional(env, "SERVICE_URL", "http://localhost:" + port));
    return new Config(
        managerUrl,
        optional(env, "OR_KEYCLOAK", "http://127.0.0.1:8081/auth"),
        realm,
        required(env, "OR_CLIENT_ID"),
        required(env, "OR_CLIENT_SECRET"),
        port,
        serviceUrl,
        // OpenRemote's proxy serves the manager at /manager on the host of the services
        webAddress(
            "MANAGER_PUBLIC_URL",
            optional(env, "MANAGER_PUBLIC_URL", originOf(serviceUrl) + "/manager")),
        frameAncestors(
            optional(env, "FRAME_ANCESTORS", managerOrigin == null ? "" : managerOrigin)),
        Boolean.parseBoolean(optional(env, "OR_INSECURE_TLS", "false")),
        globalService,
        requireLogin(optional(env, "REQUIRE_LOGIN", "true")),
        Path.of(optional(env, "REPORTS_DIR", "data/reports")),
        AiSettings.from(env),
        MailSettings.from(env));
  }

  /**
   * Only {@code false} turns the login off, and a value that is neither is refused rather than read
   * as either.
   */
  private static boolean requireLogin(String value) {
    if (!value.equals("true") && !value.equals("false")) {
      throw new IllegalArgumentException("REQUIRE_LOGIN must be true or false, not " + value);
    }
    return value.equals("true");
  }

  /**
   * The path that the service is served under: the path of {@link #serviceUrl}, such as {@code
   * /services/report-studio}, or {@code ""} when the web interface is at the root of its host.
   */
  public String basePath() {
    return URI.create(serviceUrl).getRawPath();
  }

  /**
   * The address of the setting without a slash at the end, after checking that it is an http or
   * https address without a query.
   */
  private static String webAddress(String name, String value) {
    if (!isWebAddress(value)) {
      throw new IllegalArgumentException(
          name
              + " must be an http or https address without a query, such as "
              + (name.equals("SERVICE_URL")
                  ? "https://example.com/services/report-studio"
                  : "https://example.com/manager")
              + ", not "
              + value);
    }
    return value.replaceAll("/+$", "");
  }

  /**
   * The origins of the addresses, separated by spaces, that may show the web interface in a frame:
   * by default that of the manager ({@code OR_MANAGER}), which shows it on its Services page. A
   * path of an address does not count.
   */
  private static List<String> frameAncestors(String value) {
    List<String> origins = new ArrayList<>();
    for (String address : value.strip().split("\\s+")) {
      if (address.isEmpty()) {
        continue;
      }
      String origin = originOf(address);
      if (origin == null) {
        throw new IllegalArgumentException(
            "FRAME_ANCESTORS must be the http or https addresses of the "
                + "manager, separated by spaces, such as https://manager.example.com, not "
                + address);
      }
      origins.add(origin);
    }
    return List.copyOf(origins);
  }

  /**
   * The origin of an http or https address, such as {@code https://example.com:8443}; null for
   * another value.
   */
  private static String originOf(String address) {
    if (!isWebAddress(address)) {
      return null;
    }
    URI uri = URI.create(address);
    return uri.getRawUserInfo() != null
        ? null
        : uri.getScheme() + "://" + uri.getHost() + (uri.getPort() < 0 ? "" : ":" + uri.getPort());
  }

  private static boolean isWebAddress(String value) {
    try {
      URI uri = new URI(value);
      return ("http".equals(uri.getScheme()) || "https".equals(uri.getScheme()))
          && uri.getHost() != null
          && uri.getRawQuery() == null
          && uri.getRawFragment() == null;
    } catch (URISyntaxException e) {
      return false;
    }
  }

  /**
   * Parses {@code NAME=value} lines; blank lines, {@code #} comments, {@code export} and
   * surrounding quotes are handled.
   */
  static Map<String, String> parseDotEnv(List<String> lines) {
    Map<String, String> values = new LinkedHashMap<>();
    for (String raw : lines) {
      String line = raw.replace("\uFEFF", "").strip(); // a byte order mark may start the file
      if (line.startsWith("export ")) line = line.substring(7).stripLeading();
      int eq = line.indexOf('=');
      if (line.startsWith("#") || eq <= 0) continue;

      String value = line.substring(eq + 1).strip();
      if (value.length() >= 2
          && (value.charAt(0) == '"' || value.charAt(0) == '\'')
          && value.charAt(value.length() - 1) == value.charAt(0)) {
        value = value.substring(1, value.length() - 1);
      }
      values.put(line.substring(0, eq).strip(), value);
    }
    return values;
  }

  private static String optional(UnaryOperator<String> env, String name, String fallback) {
    String value = env.apply(name);
    return value != null ? value : fallback;
  }

  private static String required(UnaryOperator<String> env, String name) {
    String value = env.apply(name);
    if (value == null) {
      throw new IllegalArgumentException(
          "Missing required setting " + name + " (set the environment variable or add it to .env)");
    }
    return value;
  }

  /**
   * Keeps the client secret out of logs; the settings of the model and of the mail server keep
   * their key and password out themselves.
   */
  @Override
  public String toString() {
    return "Config[managerUrl="
        + managerUrl
        + ", keycloakUrl="
        + keycloakUrl
        + ", realm="
        + realm
        + ", clientId="
        + clientId
        + ", port="
        + port
        + ", serviceUrl="
        + serviceUrl
        + ", managerPublicUrl="
        + managerPublicUrl
        + ", frameAncestors="
        + frameAncestors
        + ", insecureTls="
        + insecureTls
        + ", globalService="
        + globalService
        + ", requireLogin="
        + requireLogin
        + ", reportsDir="
        + reportsDir
        + ", ai="
        + ai
        + ", mail="
        + mail
        + "]";
  }
}
