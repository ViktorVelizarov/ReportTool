package com.example.reportservice.web;

import static com.example.reportservice.auth.Access.PUBLIC;
import static com.example.reportservice.auth.Access.READ;
import static com.example.reportservice.auth.Access.WRITE;
import static com.example.reportservice.support.TestServer.json;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.example.reportservice.auth.Authenticator;
import com.example.reportservice.auth.LoginException;
import com.example.reportservice.support.Logins;
import com.example.reportservice.support.TestServer;
import com.fasterxml.jackson.databind.JsonNode;
import java.io.IOException;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class RouterTest {

    private static final Pattern LOWERCASE = Pattern.compile("[a-z]+");

    /**
     * The logins of the tests: {@code Bearer admin} is a super user, {@code Bearer reader} a user of smartcity who may
     * only read, and {@code Bearer down} a login that cannot be checked, as when Keycloak is down; no header is no
     * login and any other header an invalid one.
     */
    private static final Authenticator LOGINS = authorization -> switch (String.valueOf(authorization)) {
        case "Bearer admin" -> Logins.ADMIN;
        case "Bearer reader" -> Logins.CITY_READER;
        case "Bearer down" -> throw new IOException("Keycloak cannot be reached");
        case "null" -> throw new LoginException("a login is needed");
        default -> throw new LoginException("the login is not valid");
    };

    private TestServer server;

    @BeforeEach
    void setUp() throws Exception {
        Router router = new Router(LOGINS);
        router.get("/things/{id}", PUBLIC, request -> Map.of("id", request.path("id")));
        router.get("/things/{id}/parts/{part}", PUBLIC,
                request -> Map.of("id", request.path("id"), "part", request.path("part")));
        router.get("/query", PUBLIC, request -> Map.of(
                "a", String.valueOf(request.query("a")),
                "b", String.valueOf(request.query("b")),
                "n", request.nonNegativeIntQuery("n")));
        router.get("/choice", PUBLIC, request -> Map.of("value", request.query("value", LOWERCASE, "value", "home")));
        router.post("/submit", PUBLIC, request -> Map.of("name", request.jsonBody().path("name").asText()));
        router.put("/rename/{id}", PUBLIC, request -> Map.of(
                "id", request.path("id"), "name", request.jsonBody().path("name").asText()));
        router.delete("/remove/{id}", PUBLIC, request -> new NoContent());
        router.post("/file", PUBLIC, request -> new Binary("application/pdf", new byte[] {'%', 'P', 'D', 'F'}));
        router.get("/fail/api", PUBLIC, request -> { throw new ApiException(418, "teapot"); });
        router.get("/fail/io", PUBLIC, request -> { throw new IOException("connection refused"); });
        router.get("/fail/io-without-message", PUBLIC, request -> { throw new IOException(); });
        router.get("/fail/bug", PUBLIC, request -> { throw new IllegalStateException("internal detail"); });
        router.get("/read", READ, request -> Map.of("user", request.user().name()));
        router.delete("/write", WRITE, request -> new NoContent());
        router.get("/realm", READ, request -> Map.of("realm", request.realm()));
        server = new TestServer(router::register);
    }

    @AfterEach
    void tearDown() {
        server.close();
    }

    @Test
    void capturesPathParameters() throws Exception {
        assertEquals("abc", json(server.get("/things/abc")).get("id").asText());

        JsonNode nested = json(server.get("/things/abc/parts/wheel"));
        assertEquals("abc", nested.get("id").asText());
        assertEquals("wheel", nested.get("part").asText());
    }

    @Test
    void decodesPathParametersButNeverLetsASlashIntoOne() throws Exception {
        assertEquals("a b", json(server.get("/things/a%20b")).get("id").asText());
        assertEquals(404, server.get("/things/a%2Fb").statusCode());
    }

    @Test
    void readsQueryParameters() throws Exception {
        JsonNode json = json(server.get("/query?a=x%20y&b=1%2B1&n=3"));

        assertEquals("x y", json.get("a").asText());
        assertEquals("1+1", json.get("b").asText());
        assertEquals(3, json.get("n").asInt());
        assertEquals("null", json(server.get("/query?a=")).get("a").asText()); // an empty parameter counts as absent
        assertEquals(0, json(server.get("/query")).get("n").asInt());
    }

    @Test
    void usesTheFallbackOfAnAbsentParameterAndChecksTheOneThatIsThere() throws Exception {
        assertEquals("home", json(server.get("/choice")).get("value").asText());
        assertEquals("home", json(server.get("/choice?value=")).get("value").asText());
        assertEquals("abc", json(server.get("/choice?value=abc")).get("value").asText());

        HttpResponse<String> invalid = server.get("/choice?value=A1");
        assertEquals(400, invalid.statusCode());
        assertEquals("invalid value", json(invalid).get("error").asText());
    }

    @Test
    void rejectsIntegersThatAreNotNonNegative() throws Exception {
        assertEquals(400, server.get("/query?n=-1").statusCode());
        assertEquals(400, server.get("/query?n=1.5").statusCode());
        assertEquals(400, server.get("/query?n=x").statusCode());
    }

    @Test
    void answersNotFoundAndMethodNotAllowed() throws Exception {
        assertEquals(404, server.get("/things").statusCode());
        assertEquals(404, server.get("/things/").statusCode());
        assertEquals(404, server.get("/things/a/b").statusCode());

        HttpResponse<String> post = server.send("POST", "/things/abc");
        assertEquals(405, post.statusCode());
        assertEquals("GET", post.headers().firstValue("Allow").orElse(null));
    }

    @Test
    void answersAPathThatIsARouteForAnotherMethodWithTheMethodsItAllows() throws Exception {
        HttpResponse<String> get = server.get("/submit");
        assertEquals(405, get.statusCode());
        assertEquals("POST", get.headers().firstValue("Allow").orElse(null));
        assertEquals("method not allowed", json(get).get("error").asText());

        assertEquals(405, server.send("DELETE", "/things/abc").statusCode());
    }

    @Test
    void readsTheJsonBodyOfAPost() throws Exception {
        HttpResponse<String> response = server.post("/submit", "{\"name\":\"wheel\"}");

        assertEquals(200, response.statusCode());
        assertEquals("wheel", json(response).get("name").asText());
    }

    @Test
    void readsThePathAndTheJsonBodyOfAPut() throws Exception {
        HttpResponse<String> response = server.put("/rename/abc", "{\"name\":\"wheel\"}");

        assertEquals(200, response.statusCode());
        assertEquals("abc", json(response).get("id").asText());
        assertEquals("wheel", json(response).get("name").asText());

        HttpResponse<String> get = server.get("/rename/abc");
        assertEquals(405, get.statusCode());
        assertEquals("PUT", get.headers().firstValue("Allow").orElse(null));
    }

    @Test
    void answersNoContentWithoutABodyAndWithoutAContentType() throws Exception {
        HttpResponse<String> response = server.send("DELETE", "/remove/abc");

        assertEquals(204, response.statusCode());
        assertEquals("", response.body());
        assertTrue(response.headers().firstValue("Content-Type").isEmpty());

        HttpResponse<String> get = server.get("/remove/abc");
        assertEquals(405, get.statusCode());
        assertEquals("DELETE", get.headers().firstValue("Allow").orElse(null));
    }

    @Test
    void takesABodyOnlyWhenItIsSentAsJson() throws Exception {
        String body = "{\"name\":\"wheel\"}";
        // what a page of another website can have a browser send without asking the service first
        for (String contentType : new String[] {"text/plain", "text/plain;charset=UTF-8",
                "application/x-www-form-urlencoded", "multipart/form-data; boundary=x", "application/jsonp", null}) {
            HttpResponse<String> response = server.sendWithType(contentType, "POST", "/submit", body);

            assertEquals(415, response.statusCode(), contentType);
            assertEquals("the body must be sent as application/json", json(response).get("error").asText());
        }
        for (String contentType : List.of("application/json", "application/json; charset=utf-8",
                "Application/JSON;charset=UTF-8")) {
            assertEquals(200, server.sendWithType(contentType, "POST", "/submit", body).statusCode(), contentType);
        }
    }

    @Test
    void asksForJsonOnlyWhereABodyIsTaken() throws Exception {
        assertEquals(415, server.sendWithType("text/plain", "PUT", "/rename/abc", "{}").statusCode(), "a PUT has one");
        assertEquals(200, server.get("/things/abc").statusCode(), "a GET has no body");
        assertEquals(204, server.send("DELETE", "/remove/abc").statusCode(), "nor has a DELETE");
        assertEquals(405, server.sendWithType("text/plain", "POST", "/things/abc", "{}").statusCode(),
                "not a POST route");
    }

    @Test
    void rejectsABodyThatIsNotAJsonObject() throws Exception {
        for (String body : List.of("", "{", "[1]", "\"text\"", "null")) {
            HttpResponse<String> response = server.post("/submit", body);

            assertEquals(400, response.statusCode(), body);
            assertTrue(json(response).get("error").asText().startsWith("the body "), body);
        }
    }

    @Test
    void rejectsABodyThatIsTooLarge() throws Exception {
        String large = "{\"name\":\"" + "x".repeat(Router.MAX_BODY_BYTES) + "\"}";

        HttpResponse<String> response = server.post("/submit", large);

        assertEquals(413, response.statusCode());
        assertEquals("the request is too large", json(response).get("error").asText());
    }

    @Test
    void writesABinaryBodyAsItIsWithItsContentType() throws Exception {
        HttpResponse<byte[]> response = server.postForBytes("/file", "{}");

        assertEquals(200, response.statusCode());
        assertEquals("application/pdf", response.headers().firstValue("Content-Type").orElse(null));
        assertEquals("%PDF", new String(response.body(), StandardCharsets.US_ASCII));
    }

    @Test
    void leavesEveryPathThatIsNotARouteToTheFallbackAndMatchesWholeSegments() throws Exception {
        Router router = new Router(exchange -> {
            try (exchange) {
                byte[] body = "fallback".getBytes(StandardCharsets.UTF_8);
                exchange.sendResponseHeaders(200, body.length);
                exchange.getResponseBody().write(body);
            }
        }, LOGINS);
        router.get("/things/{id}", PUBLIC, request -> Map.of("id", request.path("id")));
        router.get("/stuff", PUBLIC, request -> Map.of("stuff", true));

        try (TestServer withFallback = new TestServer(router::register)) {
            assertEquals("abc", json(withFallback.get("/things/abc")).get("id").asText());
            assertEquals("true", json(withFallback.get("/stuff")).get("stuff").asText());
            // none of these is a route, however much of it looks like one
            for (String path : List.of("/", "/other", "/things", "/things/a/b", "/things-abc", "/thingsx/abc",
                    "/stuffed", "/stuff-demo", "/stuff/more")) {
                assertEquals("fallback", withFallback.get(path).body(), path);
            }
        }
    }

    @Test
    void usesTheStatusOfAnApiException() throws Exception {
        HttpResponse<String> response = server.get("/fail/api");

        assertEquals(418, response.statusCode());
        assertEquals("teapot", json(response).get("error").asText());
    }

    @Test
    void reportsIoFailuresAsBadGateway() throws Exception {
        HttpResponse<String> refused = server.get("/fail/io");
        assertEquals(502, refused.statusCode());
        assertEquals("OpenRemote request failed: connection refused", json(refused).get("error").asText());

        HttpResponse<String> silent = server.get("/fail/io-without-message");
        assertEquals(502, silent.statusCode());
        assertEquals("OpenRemote request failed: IOException", json(silent).get("error").asText());
    }

    @Test
    void reportsBugsAsInternalErrorsWithoutDetails() throws Exception {
        HttpResponse<String> response = server.get("/fail/bug");

        assertEquals(500, response.statusCode());
        assertFalse(response.body().contains("internal detail"));
        assertTrue(json(response).get("error").asText().contains("internal error"));
    }

    @Test
    void asksForALoginOnARouteThatNeedsOne() throws Exception {
        HttpResponse<String> none = server.get("/read");
        HttpResponse<String> invalid = server.getAs("Bearer forged", "/read");

        for (HttpResponse<String> response : List.of(none, invalid)) {
            assertEquals(401, response.statusCode());
            assertEquals("Bearer", response.headers().firstValue("WWW-Authenticate").orElse(null));
        }
        assertEquals("a login is needed", json(none).get("error").asText());
        assertEquals("the login is not valid", json(invalid).get("error").asText());
    }

    @Test
    void letsInAUserWithTheRoleOfTheRouteAndRefusesAUserWithout() throws Exception {
        assertEquals("reader", json(server.getAs("Bearer reader", "/read")).get("user").asText());
        assertEquals(204, server.sendAs("Bearer admin", "DELETE", "/write", "").statusCode());

        HttpResponse<String> refused = server.sendAs("Bearer reader", "DELETE", "/write", "");
        assertEquals(403, refused.statusCode());
        assertEquals("this needs the role write:services", json(refused).get("error").asText());
    }

    @Test
    void letsAUserUseTheRealmTheyAreLoggedInToAndASuperUserEveryRealm() throws Exception {
        assertEquals("smartcity", json(server.getAs("Bearer reader", "/realm")).get("realm").asText());
        assertEquals("smartcity", json(server.getAs("Bearer reader", "/realm?realm=smartcity")).get("realm").asText());
        assertEquals("master", json(server.getAs("Bearer admin", "/realm")).get("realm").asText());
        assertEquals("smartcity", json(server.getAs("Bearer admin", "/realm?realm=smartcity")).get("realm").asText());

        HttpResponse<String> refused = server.getAs("Bearer reader", "/realm?realm=manufacturer");
        assertEquals(403, refused.statusCode());
        assertEquals("you may not use the realm manufacturer", json(refused).get("error").asText());
        assertEquals(400, server.getAs("Bearer admin", "/realm?realm=a/b").statusCode());
    }

    @Test
    void answersBadGatewayWhenTheLoginCannotBeChecked() throws Exception {
        HttpResponse<String> response = server.getAs("Bearer down", "/read");

        assertEquals(502, response.statusCode());
        assertEquals("OpenRemote request failed: Keycloak cannot be reached", json(response).get("error").asText());
    }
}
