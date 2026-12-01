package com.example.reportservice.support;

import com.nimbusds.jose.JOSEException;
import com.nimbusds.jose.JOSEObjectType;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.JWSSigner;
import com.nimbusds.jose.crypto.MACSigner;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jose.jwk.gen.RSAKeyGenerator;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.PlainJWT;
import com.nimbusds.jwt.SignedJWT;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Date;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * A fake Keycloak that signs the access tokens of the users of its realms, and serves the OpenID configuration and the
 * keys of each realm as Keycloak does, at {@code /auth/realms/{realm}/...}; a realm that it does not have is a 404. The
 * issuer of its tokens is a public address, {@code https://manager.example/auth/realms/{realm}}, as behind
 * OpenRemote's proxy, and not the address that it is reached at. Every request is recorded as {@code "GET path"}.
 */
public final class FakeKeycloak implements AutoCloseable {

    public static final String ISSUER_BASE = "https://manager.example/auth";

    private static final String REALMS = "/auth/realms/";

    private final HttpServer server;
    private final Map<String, RSAKey> keys = new ConcurrentHashMap<>();
    private final List<String> requests = new CopyOnWriteArrayList<>();

    public FakeKeycloak(String... realms) throws IOException {
        for (String realm : realms) {
            keys.put(realm, newKey("key-1"));
        }
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext(REALMS, this::handle);
        server.start();
    }

    /** The address that the service reaches this Keycloak at, with {@code /auth}, as {@code OR_KEYCLOAK} has it. */
    public String url() {
        return "http://127.0.0.1:" + server.getAddress().getPort() + "/auth";
    }

    /** An access token of a user of the realm, valid for 60 seconds, with the role {@code read:services}. */
    public Token token(String realm) {
        return new Token(realm);
    }

    public List<String> requests() {
        return requests;
    }

    /** A new RSA key with the ID. */
    public static RSAKey newKey(String id) {
        try {
            return new RSAKeyGenerator(2048).keyID(id).generate();
        } catch (JOSEException e) {
            throw new IllegalStateException(e);
        }
    }

    @Override
    public void close() {
        server.stop(0);
    }

    private void handle(HttpExchange exchange) throws IOException {
        String path = exchange.getRequestURI().getPath();
        requests.add(exchange.getRequestMethod() + " " + path);
        String[] parts = path.substring(REALMS.length()).split("/", 2);
        RSAKey key = keys.get(parts[0]);
        String body = null;
        if (key != null && parts.length == 2 && parts[1].equals(".well-known/openid-configuration")) {
            body = "{\"issuer\":\"" + issuer(parts[0]) + "\"}";
        } else if (key != null && parts.length == 2 && parts[1].equals("protocol/openid-connect/certs")) {
            body = new JWKSet(key.toPublicJWK()).toString();
        }
        byte[] bytes = (body == null ? "{\"error\":\"Realm does not exist\"}" : body).getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().set("Content-Type", "application/json");
        exchange.sendResponseHeaders(body == null ? 404 : 200, bytes.length);
        exchange.getResponseBody().write(bytes);
        exchange.close();
    }

    private static String issuer(String realm) {
        return ISSUER_BASE + "/realms/" + realm;
    }

    /** An access token as Keycloak makes them for OpenRemote, whose claims a test can change before it is signed. */
    public final class Token {

        private final String realm;
        private final JWTClaimsSet.Builder claims;

        private Token(String realm) {
            this.realm = realm;
            Instant now = Instant.now();
            claims = new JWTClaimsSet.Builder()
                    .issuer(issuer(realm))
                    .subject("4c2a0f3e-0d5b-4f4e-9a49-7b0e3c5d1a22")
                    .issueTime(Date.from(now))
                    .expirationTime(Date.from(now.plusSeconds(60)))
                    .claim("typ", "Bearer")
                    .claim("azp", "openremote")
                    .claim("preferred_username", "jan")
                    .claim("realm_access", Map.of("roles", List.of("default-roles-" + realm)));
            roles("read:services");
        }

        /** Sets a claim; null leaves it out. */
        public Token claim(String name, Object value) {
            claims.claim(name, value);
            return this;
        }

        public Token expiresAt(Instant moment) {
            claims.expirationTime(Date.from(moment));
            return this;
        }

        /** The roles of the user on the manager: of the client {@code openremote}. */
        public Token roles(String... roles) {
            return claim("resource_access", Map.of("openremote", Map.of("roles", List.of(roles))));
        }

        /** The realm roles of the user, such as {@code admin}. */
        public Token realmRoles(String... roles) {
            return claim("realm_access", Map.of("roles", List.of(roles)));
        }

        /** The token, signed with RS256 by the key of its realm. */
        public String signed() {
            return signedWith(keys.get(realm));
        }

        /** The token, signed with RS256 by another key. */
        public String signedWith(RSAKey key) {
            try {
                return sign(JWSAlgorithm.RS256, key.getKeyID(), new RSASSASigner(key));
            } catch (JOSEException e) {
                throw new IllegalStateException(e);
            }
        }

        /** The token, signed with HS256 by a secret of 32 bytes or more instead of with a key of the realm. */
        public String signedWithSecret(byte[] secret) {
            try {
                return sign(JWSAlgorithm.HS256, "key-1", new MACSigner(secret));
            } catch (JOSEException e) {
                throw new IllegalStateException(e);
            }
        }

        /** The token without a signature, with the algorithm {@code none}. */
        public String unsigned() {
            return new PlainJWT(claims.build()).serialize();
        }

        private String sign(JWSAlgorithm algorithm, String keyId, JWSSigner signer) throws JOSEException {
            JWSHeader header = new JWSHeader.Builder(algorithm).keyID(keyId).type(JOSEObjectType.JWT).build();
            SignedJWT jwt = new SignedJWT(header, claims.build());
            jwt.sign(signer);
            return jwt.serialize();
        }
    }
}
