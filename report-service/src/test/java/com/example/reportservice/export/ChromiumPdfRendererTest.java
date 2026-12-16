package com.example.reportservice.export;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import com.example.reportservice.json.Json;
import com.example.reportservice.support.Pdfs;
import com.example.reportservice.support.TestServer;
import com.example.reportservice.web.ApiException;
import com.fasterxml.jackson.databind.JsonNode;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Drives Playwright's Chromium, so these tests are skipped on a machine where it is not installed
 * ({@code ./gradlew installBrowser}). They open small pages of their own that play the part of
 * {@code render.html}, which is tested together with the real web interface in {@code
 * ReportServiceTest}.
 */
class ChromiumPdfRendererTest {

  private static final boolean INSTALLED = ChromiumPdfRenderer.isInstalled();
  private static final String NOT_INSTALLED =
      "needs Playwright's Chromium: ./gradlew installBrowser";

  private static final JsonNode REPORT = report();

  /**
   * Says what it was given in its error, which is the way for a page to tell a test what it saw.
   */
  private static final String ECHO =
      """
            <!doctype html><title>t</title>
            <script>
              const request = window.reportRenderRequest;
              window.reportRenderResult = { error: JSON.stringify({
                width: request.width,
                innerWidth: window.innerWidth,
                name: request.report.name,
                template: request.report.template.id,
                print: matchMedia('print').matches,
                search: location.search,
                timeZone: Intl.DateTimeFormat().resolvedOptions().timeZone,
                hour: new Date(Date.UTC(2026, 11, 1, 23, 30)).getHours(),
                token: request.token ?? null
              }) };
            </script>""";

  /**
   * A page of 3000 pixels, which is printed at half its size: the paper then holds 1436 pixels of
   * it.
   */
  private static final String TALL =
      """
            <!doctype html><title>t</title>
            <style>@page { size: A4 landscape; margin: 10mm; } body { margin: 0; } div { height: 3000px; }</style>
            <div>tall</div>
            <script>
              document.title = window.reportRenderRequest.report.name;
              window.reportRenderResult = { scale: 0.5 };
            </script>""";

  private static final String NEVER_DRAWN = "<!doctype html><title>t</title><p>no answer";

  private static JsonNode report() {
    try {
      return Json.read(
          "{\"name\":\"Weekly report\",\"template\":{\"id\":\"t-1\"}}"
              .getBytes(StandardCharsets.UTF_8));
    } catch (IOException e) {
      throw new AssertionError(e);
    }
  }

  /** A renderer that opens the page of the test server, and gives up after the seconds. */
  private static ChromiumPdfRenderer renderer(TestServer page, int seconds) {
    return new ChromiumPdfRenderer(page.url(), false, Duration.ofSeconds(seconds), Map.of());
  }

  private static TestServer serving(String html) throws IOException {
    return new TestServer(
        server ->
            server.createContext(
                "/render.html",
                exchange -> {
                  byte[] body = html.getBytes(StandardCharsets.UTF_8);
                  exchange.getResponseHeaders().set("Content-Type", "text/html; charset=utf-8");
                  exchange.sendResponseHeaders(200, body.length);
                  exchange.getResponseBody().write(body);
                  exchange.close();
                }));
  }

  /**
   * The profiles that Playwright makes for its browsers, in the temporary folder of its Node.js
   * driver.
   */
  private static Set<String> profiles() throws IOException {
    boolean windows = System.getProperty("os.name").startsWith("Windows");
    String temp = System.getenv(windows ? "TEMP" : "TMPDIR");
    Set<String> names = new TreeSet<>();
    try (DirectoryStream<Path> found =
        Files.newDirectoryStream(
            Path.of(temp != null ? temp : System.getProperty("java.io.tmpdir")),
            "playwright_chromiumdev_profile-*")) {
      found.forEach(path -> names.add(path.getFileName().toString()));
    }
    return names;
  }

  @Test
  void printsThePageAtTheScaleThatThePageAsksForAndLeavesNothingBehind() throws Exception {
    assumeTrue(INSTALLED, NOT_INSTALLED);
    Set<String> before = profiles();

    try (TestServer page = serving(TALL)) {
      byte[] pdf = renderer(page, 30).render("master", 1280, "UTC", REPORT, null);

      assertTrue(Pdfs.isPdf(pdf));
      assertEquals(3, Pdfs.pageCount(pdf), "2 pages if it were printed at its own size");
      assertEquals("Weekly report", Pdfs.title(pdf));
    }
    assertEquals(before, profiles(), "the profile of the browser is removed");
  }

  @Test
  void opensThePageOfTheRealmWithTheReportInAWindowAsWideAsTheLayoutWithTheRulesForPrint()
      throws Exception {
    assumeTrue(INSTALLED, NOT_INSTALLED);

    try (TestServer page = serving(ECHO)) {
      ApiException e =
          assertThrows(
              ApiException.class,
              () -> renderer(page, 30).render("manufacturer", 1000, "UTC", REPORT, null));

      assertEquals(502, e.status());
      String seen = e.getMessage();
      assertTrue(
          seen.startsWith("The PDF could not be made: The report could not be drawn: "), seen);
      for (String expected :
          new String[] {
            "\"width\":1000",
            "\"innerWidth\":1000",
            "\"name\":\"Weekly report\"",
            "\"template\":\"t-1\"",
            "\"print\":true",
            "\"search\":\"?realm=manufacturer\""
          }) {
        assertTrue(seen.contains(expected), expected + " in " + seen);
      }
    }
  }

  @Test
  void givesThePageTheTokenOfTheUserToSendWithItsCallsWhenThereIsOne() throws Exception {
    assumeTrue(INSTALLED, NOT_INSTALLED);

    try (TestServer page = serving(ECHO)) {
      String withToken =
          assertThrows(
                  ApiException.class,
                  () -> renderer(page, 30).render("master", 1280, "UTC", REPORT, "user-token"))
              .getMessage();
      String without =
          assertThrows(
                  ApiException.class,
                  () -> renderer(page, 30).render("master", 1280, "UTC", REPORT, null))
              .getMessage();

      assertTrue(withToken.contains("\"token\":\"user-token\""), withToken);
      assertTrue(without.contains("\"token\":null"), without);
    }
  }

  @Test
  void opensThePageInTheTimeZoneOfTheReport() throws Exception {
    assumeTrue(INSTALLED, NOT_INSTALLED);

    try (TestServer page = serving(ECHO)) {
      String amsterdam =
          assertThrows(
                  ApiException.class,
                  () -> renderer(page, 30).render("master", 1280, "Europe/Amsterdam", REPORT, null))
              .getMessage();
      String utc =
          assertThrows(
                  ApiException.class,
                  () -> renderer(page, 30).render("master", 1280, "UTC", REPORT, null))
              .getMessage();

      assertTrue(amsterdam.contains("\"timeZone\":\"Europe/Amsterdam\""), amsterdam);
      assertTrue(amsterdam.contains("\"hour\":0"), "23:30 in UTC is 00:30 there: " + amsterdam);
      assertTrue(utc.contains("\"timeZone\":\"UTC\""), utc);
      assertTrue(utc.contains("\"hour\":23"), utc);
    }
  }

  @Test
  void givesUpOnAPageThatIsNeverDrawn() throws Exception {
    assumeTrue(INSTALLED, NOT_INSTALLED);
    Set<String> before = profiles();

    try (TestServer page = serving(NEVER_DRAWN)) {
      ApiException e =
          assertThrows(
              ApiException.class,
              () -> renderer(page, 5).render("master", 1280, "UTC", REPORT, null));

      assertEquals(502, e.status());
      assertTrue(e.getMessage().contains("not drawn in time"), e.getMessage());
    }
    assertEquals(before, profiles(), "the browser is ended and its profile removed");
  }

  @Test
  void saysSoWhenTheBrowserIsNotThere(@TempDir Path folder) throws IOException {
    Path browsers = Files.createDirectory(folder.resolve("browsers"));
    // Playwright makes the profile of the browser before it finds that the browser is missing, and
    // leaves it
    String temp = Files.createDirectory(folder.resolve("temp")).toString();
    ChromiumPdfRenderer renderer =
        new ChromiumPdfRenderer(
            "http://127.0.0.1:1",
            false,
            Duration.ofSeconds(30),
            Map.of(
                "PLAYWRIGHT_BROWSERS_PATH",
                browsers.toString(),
                "TEMP",
                temp,
                "TMP",
                temp,
                "TMPDIR",
                temp));

    ApiException e =
        assertThrows(
            ApiException.class, () -> renderer.render("master", 1280, "UTC", REPORT, null));

    assertEquals(502, e.status());
    assertTrue(
        e.getMessage().startsWith("The PDF could not be made: Executable doesn't exist at "),
        e.getMessage());
    assertFalse(
        e.getMessage().contains("\n"),
        "one line, without Playwright's advice and log: " + e.getMessage());
  }
}
