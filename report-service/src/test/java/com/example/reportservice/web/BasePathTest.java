package com.example.reportservice.web;

import static org.junit.jupiter.api.Assertions.assertEquals;

import com.example.reportservice.support.TestServer;
import com.sun.net.httpserver.HttpContext;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

class BasePathTest {

  private TestServer server;

  /** A server under the base path that answers with the path and query that it was asked for. */
  private void serveUnder(String basePath) throws Exception {
    server =
        new TestServer(
            http -> {
              HttpContext context =
                  http.createContext(
                      "/",
                      exchange -> {
                        try (exchange) {
                          byte[] body =
                              exchange.getRequestURI().toString().getBytes(StandardCharsets.UTF_8);
                          exchange.sendResponseHeaders(200, body.length);
                          exchange.getResponseBody().write(body);
                        }
                      });
              BasePath.serveUnder(context, basePath);
            });
  }

  @AfterEach
  void tearDown() {
    server.close();
  }

  @Test
  void handlesARequestUnderTheBasePathAsIfThePathWereNotThere() throws Exception {
    serveUnder("/services/report-studio");

    assertEquals(
        "/assets?realm=smartcity",
        server.get("/services/report-studio/assets?realm=smartcity").body());
    assertEquals("/", server.get("/services/report-studio/").body());
    assertEquals(
        "/a%2Fb",
        server.get("/services/report-studio/a%2Fb").body(), "encoded characters stay encoded");
  }

  @Test
  void handlesARequestWithoutTheBasePathAsItIs() throws Exception {
    serveUnder("/services/report-studio");

    assertEquals("/render.html?realm=smartcity", server.get("/render.html?realm=smartcity").body());
    assertEquals(
        "/services/report-studio-demo/x", server.get("/services/report-studio-demo/x").body());
  }

  @Test
  void redirectsTheBasePathToThePathWithASlash() throws Exception {
    serveUnder("/services/report-studio");

    HttpResponse<String> response = server.get("/services/report-studio?realm=smartcity");

    assertEquals(302, response.statusCode());
    assertEquals(
        "/services/report-studio/?realm=smartcity",
        response.headers().firstValue("Location").orElse(""));
  }

  @Test
  void changesNothingWithoutABasePath() throws Exception {
    serveUnder("");

    assertEquals(
        "/services/report-studio/assets", server.get("/services/report-studio/assets").body());
  }
}
