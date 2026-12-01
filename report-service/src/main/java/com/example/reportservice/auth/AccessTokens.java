package com.example.reportservice.auth;

import com.example.reportservice.json.Json;
import com.example.reportservice.openremote.Ids;
import com.nimbusds.jose.JOSEException;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.KeySourceException;
import com.nimbusds.jose.jwk.source.JWKSource;
import com.nimbusds.jose.jwk.source.JWKSourceBuilder;
import com.nimbusds.jose.jwk.source.RateLimitReachedException;
import com.nimbusds.jose.proc.BadJOSEException;
import com.nimbusds.jose.proc.JWSVerificationKeySelector;
import com.nimbusds.jose.proc.SecurityContext;
import com.nimbusds.jose.util.Resource;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import com.nimbusds.jwt.proc.BadJWTException;
import com.nimbusds.jwt.proc.DefaultJWTClaimsVerifier;
import com.nimbusds.jwt.proc.DefaultJWTProcessor;
import com.nimbusds.jwt.proc.ExpiredJWTException;
import com.nimbusds.jwt.proc.JWTProcessor;
import java.io.IOException;
import java.io.InterruptedIOException;
import java.net.MalformedURLException;
import java.net.URI;
import java.net.URL;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.text.ParseException;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Checks the access tokens that OpenRemote's Keycloak gives its users, as OpenRemote's ml-forecast service checks them.
 * A request has to send one as {@code Authorization: Bearer <token>}, and it is valid when
 *
 * <ul>
 *   <li>it is signed with RS256 by a key of the realm that it says it is from,</li>
 *   <li>its issuer is the one that Keycloak names for that realm,</li>
 *   <li>it is an access token: its {@code typ} is {@code Bearer}, and not that of an ID token or a refresh token,</li>
 *   <li>it was made for the manager's client {@code openremote} (its {@code azp}, or its audience), or for a service
 *       user, as the manager itself asks ({@code TokenVerifierImpl} of OpenRemote), and not for another application of
 *       the realm,</li>
 *   <li>it has not expired, with ten seconds of leeway for clocks that differ.</li>
 * </ul>
 *
 * <p>What Keycloak says of a realm is read from Keycloak ({@code OR_KEYCLOAK}) when the first token of the realm comes
 * in: its OpenID configuration, which names the issuer, and its keys. The keys are kept for five minutes, and read
 * again at most every 30 seconds when a token is signed with a key that is not known, as when Keycloak has new keys.
 * The issuer is the address that the users reach Keycloak at, which behind OpenRemote's proxy is not the address that
 * the service reads from: {@code https://example.com/auth/realms/smartcity}, read from
 * {@code http://keycloak:8080/auth}.
 *
 * <p>The web interface logs in at that address too, with the manager's client {@code openremote}
 * ({@link #pageLogin()}).
 */
public final class AccessTokens implements Authenticator {

    private static final Logger LOG = LoggerFactory.getLogger(AccessTokens.class);
    private static final Pattern BEARER = Pattern.compile("Bearer +(\\S+)", Pattern.CASE_INSENSITIVE);
    private static final String REALMS = "/realms/";
    private static final String MASTER_REALM = "master";
    private static final String SUPER_USER_ROLE = "admin";
    /** The client of the manager, whose roles a token lists under {@code resource_access}. */
    private static final String MANAGER_CLIENT = "openremote";
    /** How Keycloak starts the name of a service user, the user of a client of its own. */
    private static final String SERVICE_ACCOUNT_PREFIX = "service-account-";
    private static final int MAX_CLOCK_SKEW_SECONDS = 10;
    private static final Duration TIMEOUT = Duration.ofSeconds(10);
    private static final String INVALID = "the login is not valid";

    private final String keycloakUrl;
    private final String serviceRealm;
    private final HttpClient http;
    private final Map<String, String> issuers = new ConcurrentHashMap<>();
    private final Map<String, JWTProcessor<SecurityContext>> realms = new ConcurrentHashMap<>();

    /**
     * @param keycloakUrl  the address that the service reaches Keycloak at, with {@code /auth}
     * @param serviceRealm the realm of the service user, which Keycloak has for sure: the issuer of its tokens tells
     *                     the address that the users reach Keycloak at
     * @param http         the client that reads from Keycloak
     */
    public AccessTokens(String keycloakUrl, String serviceRealm, HttpClient http) {
        this.keycloakUrl = keycloakUrl;
        this.serviceRealm = serviceRealm;
        this.http = http;
    }

    /**
     * The page logs in at the address that the users reach Keycloak at, which is that of the issuer of the tokens
     * without {@code /realms/{realm}}, such as {@code https://example.com/auth}.
     *
     * @throws IOException if Keycloak cannot be reached or does not know the realm of the service user
     */
    @Override
    public PageLogin pageLogin() throws IOException, InterruptedException {
        String issuer = issuerOf(serviceRealm);
        String realmPath = REALMS + serviceRealm;
        if (issuer == null || !issuer.endsWith(realmPath)) {
            throw new IOException("Keycloak names no issuer for the realm of the service user, " + serviceRealm);
        }
        return new PageLogin(true, issuer.substring(0, issuer.length() - realmPath.length()), MANAGER_CLIENT);
    }

    @Override
    public User authenticate(String authorization) throws LoginException, IOException, InterruptedException {
        Matcher bearer = BEARER.matcher(authorization == null ? "" : authorization.strip());
        if (!bearer.matches()) {
            throw new LoginException("a login is needed");
        }
        SignedJWT token;
        String issuer;
        try {
            token = SignedJWT.parse(bearer.group(1));
            issuer = token.getJWTClaimsSet().getIssuer();
        } catch (ParseException e) {
            throw new LoginException(INVALID, e);
        }
        String realm = realmOf(issuer);
        try {
            return user(realm, checksOf(realm).process(token, null), bearer.group(1));
        } catch (ExpiredJWTException e) {
            throw new LoginException("the login has expired", e);
        } catch (RateLimitReachedException e) {
            // a key that the realm did not have when its keys were read, less than 30 seconds ago
            throw new LoginException(INVALID, e);
        } catch (KeySourceException e) {
            throw new IOException("The keys of the realm " + realm + " cannot be read from Keycloak", e);
        } catch (BadJOSEException | JOSEException e) {
            throw new LoginException(INVALID, e);
        }
    }

    /** The realm that the issuer of a token names: the last part of {@code .../realms/{realm}}. */
    private static String realmOf(String issuer) throws LoginException {
        int at = issuer == null ? -1 : issuer.lastIndexOf(REALMS);
        String realm = at < 0 ? "" : issuer.substring(at + REALMS.length());
        if (!Ids.REALM.matcher(realm).matches()) {
            throw new LoginException(INVALID + ": it names no realm");
        }
        return realm;
    }

    /** The checks of the tokens of a realm, which are made when the first token of the realm comes in. */
    private JWTProcessor<SecurityContext> checksOf(String realm)
            throws LoginException, IOException, InterruptedException {
        JWTProcessor<SecurityContext> known = realms.get(realm);
        if (known != null) {
            return known;
        }
        String issuer = issuerOf(realm);
        if (issuer == null) {
            throw new LoginException(INVALID + ": Keycloak has no realm " + realm);
        }
        String keys = keycloakUrl + REALMS + realm + "/protocol/openid-connect/certs";
        JWTProcessor<SecurityContext> checks = checks(issuer, keys);
        LOG.info("Checking the logins of the realm {} with the keys at {}", realm, keys);
        JWTProcessor<SecurityContext> raced = realms.putIfAbsent(realm, checks);
        return raced != null ? raced : checks;
    }

    /**
     * The issuer of the tokens of the realm, as Keycloak names it in the OpenID configuration of the realm; null for a
     * realm that Keycloak does not have.
     */
    private String issuerOf(String realm) throws IOException, InterruptedException {
        String known = issuers.get(realm);
        if (known != null) {
            return known;
        }
        HttpResponse<String> response = get(keycloakUrl + REALMS + realm + "/.well-known/openid-configuration");
        if (response.statusCode() == 404) {
            return null;
        }
        if (response.statusCode() != 200) {
            throw new IOException("Keycloak answered " + response.statusCode() + " for the realm " + realm);
        }
        String issuer = Json.read(response.body().getBytes(StandardCharsets.UTF_8)).path("issuer").asText("");
        if (issuer.isEmpty()) {
            throw new IOException("Keycloak names no issuer for the realm " + realm);
        }
        issuers.put(realm, issuer);
        return issuer;
    }

    private JWTProcessor<SecurityContext> checks(String issuer, String keys) {
        JWKSource<SecurityContext> keySource = JWKSourceBuilder.<SecurityContext>create(url(keys), this::retrieve)
                .refreshAheadCache(false)
                .build();
        DefaultJWTProcessor<SecurityContext> processor = new DefaultJWTProcessor<>();
        processor.setJWSKeySelector(new JWSVerificationKeySelector<>(JWSAlgorithm.RS256, keySource));
        DefaultJWTClaimsVerifier<SecurityContext> claims = new DefaultJWTClaimsVerifier<>(
                new JWTClaimsSet.Builder().issuer(issuer).claim("typ", "Bearer").build(), Set.of("exp")) {
            @Override
            public void verify(JWTClaimsSet token, SecurityContext context) throws BadJWTException {
                super.verify(token, context);
                requireManagerClient(token);
            }
        };
        claims.setMaxClockSkew(MAX_CLOCK_SKEW_SECONDS);
        processor.setJWTClaimsSetVerifier(claims);
        return processor;
    }

    /**
     * Refuses a token that Keycloak made for another client of the realm than the manager's, as the manager does: the
     * client is in {@code azp}, or in the audience for another server than Keycloak, and a service user names its own.
     */
    private static void requireManagerClient(JWTClaimsSet token) throws BadJWTException {
        List<String> audience = token.getAudience();
        if (MANAGER_CLIENT.equals(token.getClaim("azp")) || audience != null && audience.contains(MANAGER_CLIENT)) {
            return;
        }
        if (token.getClaim("preferred_username") instanceof String name && name.startsWith(SERVICE_ACCOUNT_PREFIX)) {
            return;
        }
        throw new BadJWTException("The token was made for another client than " + MANAGER_CLIENT);
    }

    /** Reads the keys of a realm from Keycloak, for the key source of the realm. */
    private Resource retrieve(URL url) throws IOException {
        try {
            HttpResponse<String> response = get(url.toString());
            if (response.statusCode() != 200) {
                throw new IOException("Keycloak answered " + response.statusCode() + " for " + url);
            }
            return new Resource(response.body(), response.headers().firstValue("Content-Type").orElse(null));
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new InterruptedIOException("Interrupted while reading " + url);
        }
    }

    private HttpResponse<String> get(String url) throws IOException, InterruptedException {
        HttpRequest request = HttpRequest.newBuilder(URI.create(url)).timeout(TIMEOUT).GET().build();
        return http.send(request, HttpResponse.BodyHandlers.ofString());
    }

    private static URL url(String address) {
        try {
            return URI.create(address).toURL();
        } catch (MalformedURLException e) {
            throw new IllegalArgumentException("Not an address: " + address, e);
        }
    }

    /** The user that the claims of a valid token of the realm describe. */
    private static User user(String realm, JWTClaimsSet claims, String token) {
        boolean superUser =
                MASTER_REALM.equals(realm) && rolesOf(claims.getClaim("realm_access")).contains(SUPER_USER_ROLE);
        Set<String> roles = claims.getClaim("resource_access") instanceof Map<?, ?> clients
                ? rolesOf(clients.get(MANAGER_CLIENT))
                : Set.of();
        String name = claims.getClaim("preferred_username") instanceof String username ? username : claims.getSubject();
        return new User(realm, name, superUser, roles, token);
    }

    /** The roles of a claim like {@code {"roles": ["read:services"]}}; none when the claim has another shape. */
    private static Set<String> rolesOf(Object access) {
        if (access instanceof Map<?, ?> map && map.get("roles") instanceof List<?> roles) {
            return roles.stream().filter(String.class::isInstance).map(String.class::cast).collect(Collectors.toSet());
        }
        return Set.of();
    }
}
