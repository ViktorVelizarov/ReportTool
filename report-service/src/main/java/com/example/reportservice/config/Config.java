package com.example.reportservice.config;

import java.io.IOException;
import java.net.URI;
import java.net.URISyntaxException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.UnaryOperator;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Service settings, read from environment variables and an optional {@code .env} file (environment wins).
 *
 * @param realm         the realm of the service user, which is also the realm that is read when a request names none
 * @param serviceUrl    the address that the manager opens the web interface at, without a slash at the end, such as
 *                      {@code https://example.com/services/report-studio} behind OpenRemote's proxy
 * @param globalService whether the service registers as a global service, which the manager shows in every realm
 * @param requireLogin  whether a request needs the access token of a user who is logged in to OpenRemote
 * @param reportsDir    the folder in which the saved reports are kept
 */
public record Config(
        String managerUrl,
        String keycloakUrl,
        String realm,
        String clientId,
        String clientSecret,
        int port,
        String serviceUrl,
        boolean insecureTls,
        boolean globalService,
        boolean requireLogin,
        Path reportsDir) {

    private static final Logger LOG = LoggerFactory.getLogger(Config.class);
    private static final Path ENV_FILE = Path.of(".env");
    private static final String MASTER_REALM = "master";

    /** @throws IllegalArgumentException if a required setting is missing or invalid */
    public static Config load() throws IOException {
        Map<String, String> dotenv = readDotEnv();
        return from(name -> {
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
            throw new IllegalArgumentException("OR_GLOBAL_SERVICE=true needs OR_REALM=" + MASTER_REALM
                    + ": the manager only accepts global services from a super user of the master realm");
        }
        int port = Integer.parseInt(optional(env, "PORT", "5000"));
        return new Config(
                optional(env, "OR_MANAGER", "http://127.0.0.1:8080"),
                optional(env, "OR_KEYCLOAK", "http://127.0.0.1:8081/auth"),
                realm,
                required(env, "OR_CLIENT_ID"),
                required(env, "OR_CLIENT_SECRET"),
                port,
                serviceUrl(optional(env, "SERVICE_URL", "http://localhost:" + port)),
                Boolean.parseBoolean(optional(env, "OR_INSECURE_TLS", "false")),
                globalService,
                requireLogin(optional(env, "REQUIRE_LOGIN", "true")),
                Path.of(optional(env, "REPORTS_DIR", "data/reports")));
    }

    /** Only {@code false} turns the login off, and a value that is neither is refused rather than read as either. */
    private static boolean requireLogin(String value) {
        if (!value.equals("true") && !value.equals("false")) {
            throw new IllegalArgumentException("REQUIRE_LOGIN must be true or false, not " + value);
        }
        return value.equals("true");
    }

    /**
     * The path that the service is served under: the path of {@link #serviceUrl}, such as
     * {@code /services/report-studio}, or {@code ""} when the web interface is at the root of its host.
     */
    public String basePath() {
        return URI.create(serviceUrl).getRawPath();
    }

    /** The address without a slash at the end, after checking that it is an http or https address without a query. */
    private static String serviceUrl(String value) {
        if (!isWebAddress(value)) {
            throw new IllegalArgumentException("SERVICE_URL must be an http or https address without a query, such as "
                    + "https://example.com/services/report-studio, not " + value);
        }
        return value.replaceAll("/+$", "");
    }

    private static boolean isWebAddress(String value) {
        try {
            URI uri = new URI(value);
            return ("http".equals(uri.getScheme()) || "https".equals(uri.getScheme())) && uri.getHost() != null
                    && uri.getRawQuery() == null && uri.getRawFragment() == null;
        } catch (URISyntaxException e) {
            return false;
        }
    }

    /**
     * Parses {@code NAME=value} lines; blank lines, {@code #} comments, {@code export} and surrounding quotes are
     * handled.
     */
    static Map<String, String> parseDotEnv(List<String> lines) {
        Map<String, String> values = new LinkedHashMap<>();
        for (String raw : lines) {
            String line = raw.replace("\uFEFF", "").strip(); // a byte order mark may start the file
            if (line.startsWith("export ")) line = line.substring(7).stripLeading();
            int eq = line.indexOf('=');
            if (line.startsWith("#") || eq <= 0) continue;

            String value = line.substring(eq + 1).strip();
            if (value.length() >= 2 && (value.charAt(0) == '"' || value.charAt(0) == '\'')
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

    /** Keeps the client secret out of logs. */
    @Override
    public String toString() {
        return "Config[managerUrl=" + managerUrl + ", keycloakUrl=" + keycloakUrl + ", realm=" + realm
                + ", clientId=" + clientId + ", port=" + port + ", serviceUrl=" + serviceUrl
                + ", insecureTls=" + insecureTls + ", globalService=" + globalService
                + ", requireLogin=" + requireLogin + ", reportsDir=" + reportsDir + "]";
    }
}
