package com.example.reportservice.report;

import static com.example.reportservice.support.TestServer.json;
import static java.nio.charset.StandardCharsets.UTF_8;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.example.reportservice.ai.ReportText;
import com.example.reportservice.ai.TextWriter;
import com.example.reportservice.auth.User;
import com.example.reportservice.json.Json;
import com.example.reportservice.mail.Email;
import com.example.reportservice.openremote.ManagerApi;
import com.example.reportservice.support.Logins;
import com.example.reportservice.support.TestServer;
import com.example.reportservice.web.Router;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.io.IOException;
import java.net.http.HttpResponse;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** The run of a report with AI text, as the web interface opens it and sends it after a check. */
class RunEndpointsTest {

  /** 08:00 on Monday 14 December 2026 in Amsterdam: the moment of the run. */
  private static final long MONDAY = Instant.parse("2026-12-14T07:00:00Z").toEpochMilli();

  private static final byte[] PDF = "%PDF-1.7 a report".getBytes(UTF_8);
  private static final String LAB = "5gONhfos3F5M9v8JcZSUoF";

  /** A report of the temperature of the lab, every Monday at 08:00, with AI text. */
  private static final String REPORT =
      """
      {"name":"Weekly","periodId":"last7","template":{"widgets":[{"id":"w1","widgetConfig":
       {"attributeRefs":[{"id":"%s","name":"temperature"}]}}]},
       "schedule":{"enabled":true,
        "event":{"start":1797231600000,"end":1797235200000,"recurrence":"FREQ=WEEKLY;BYDAY=MO"},
        "timeZone":"Europe/Amsterdam","width":1100,"aiText":true,"admin":"admin@example.com",
        "recipients":["ops@example.com"],"subject":"{report}","message":""}}"""
          .formatted(LAB);

  @TempDir Path folder;

  /** The requests that the PDFs were made of. */
  private final List<JsonNode> rendered = new CopyOnWriteArrayList<>();

  /** The emails that were sent. */
  private final List<Email> sent = new CopyOnWriteArrayList<>();

  private ReportStore reports;
  private ScheduledReports schedules;
  private String reportId;

  /** The run of the report that waits for its text to be checked. */
  private Run run;

  @BeforeEach
  void setUp() throws IOException {
    Clock clock = Clock.fixed(Instant.parse("2026-12-14T09:00:00Z"), ZoneOffset.UTC);
    reports = new ReportStore(folder, clock);
    reportId = reports.create("smartcity", ReportDraft.of(Json.read(REPORT.getBytes(UTF_8)))).id();
    run =
        new Run(
            UUID.randomUUID().toString(),
            reportId,
            MONDAY,
            "last7",
            true,
            Run.State.WAITING,
            MONDAY,
            null,
            null,
            null,
            null,
            null,
            null);
    new RunStore(folder).keep("smartcity", run);
    ManagerApi serviceUser = (method, path, body) -> Json.object().arrayNode();
    schedules =
        new ScheduledReports(
            folder,
            clock,
            serviceUser,
            () -> "service-token",
            (realm, width, timeZone, report, token) -> {
              rendered.add(report);
              return PDF;
            },
            sent::add,
            new TextWriter(null, clock, serviceUser),
            realm -> "https://example.com/manager/?realm=" + realm);
  }

  /**
   * A server of the endpoints of the runs for the user, who may read the temperature of the lab
   * when {@code readsLab}.
   */
  private TestServer serverFor(User user, boolean readsLab) throws IOException {
    Router router = new Router(Logins.as(user));
    new RunEndpoints(schedules, asUser -> manager(readsLab)).register(router);
    return new TestServer(router::register);
  }

  /** The manager's API for a user who may read the temperature of the lab, or nothing. */
  private static ManagerApi manager(boolean readsLab) {
    return (method, path, query) -> {
      ArrayNode assets = Json.object().arrayNode();
      if (readsLab) {
        assets.addObject().put("id", LAB).putObject("attributes").putObject("temperature");
      }
      return assets;
    };
  }

  private long updatedAt() {
    return reports.find("smartcity", reportId).orElseThrow().updatedAt();
  }

  private static String body(Map<String, String> text, long updatedAt) throws IOException {
    ObjectNode body = Json.object().put("updatedAt", updatedAt);
    ObjectNode blocks = body.putObject("text");
    text.forEach(blocks::put);
    return new String(Json.write(body), UTF_8);
  }

  @Test
  void givesTheRunToAWriterWhoMayReadItsReportAndSendsItOnceWithTheApprovedText() throws Exception {
    try (TestServer writer = serverFor(Logins.CITY_WRITER, true)) {
      JsonNode opened = json(writer.get("/runs/" + run.id()));
      assertEquals("waiting", opened.get("state").asText());
      assertEquals(reportId, opened.get("reportId").asText());
      assertEquals(MONDAY, opened.get("at").asLong());

      String send = "/runs/" + run.id() + "/send";
      HttpResponse<String> response =
          writer.post(send, body(Map.of("findings", "Calm."), updatedAt()));

      assertEquals(200, response.statusCode(), response.body());
      JsonNode sentRun = json(response);
      assertEquals("sent", sentRun.get("state").asText());
      assertEquals("writer", sentRun.get("approvedBy").asText());
      assertEquals("Calm.", rendered.get(0).path("text").path("findings").asText());
      assertEquals(List.of("ops@example.com"), sent.get(0).to());
      assertEquals("sent", json(writer.get("/runs/" + run.id())).get("state").asText());

      HttpResponse<String> again = writer.post(send, body(Map.of(), updatedAt()));
      assertEquals(409, again.statusCode());
      assertEquals("the report was made already", json(again).get("error").asText());
      assertEquals(1, rendered.size());
    }
  }

  @Test
  void givesTheTextThatTheAiWroteWhenTheRunWasMadeWithTheRun() throws Exception {
    ReportText text =
        new ReportText(
            "About the lab.", "Calm.", Map.of("w1", "It stayed at 21 degrees."), "All is well.");
    Run written =
        new Run(
            UUID.randomUUID().toString(),
            reportId,
            MONDAY + 1,
            "last7",
            true,
            Run.State.WAITING,
            MONDAY + 1,
            null,
            null,
            null,
            text,
            updatedAt(),
            null);
    new RunStore(folder).keep("smartcity", written);

    try (TestServer writer = serverFor(Logins.CITY_WRITER, true)) {
      JsonNode opened = json(writer.get("/runs/" + written.id()));

      assertEquals("About the lab.", opened.get("text").get("introduction").asText());
      assertEquals(
          "It stayed at 21 degrees.", opened.get("text").get("descriptions").get("w1").asText());
      assertEquals(updatedAt(), opened.get("writtenFor").asLong(), "for the report as it was");
      JsonNode without = json(writer.get("/runs/" + run.id()));
      assertTrue(without.get("text").isNull(), "the page has the AI write it");
      assertTrue(without.get("writtenFor").isNull());
    }
  }

  @Test
  void listsTheRunsThatWaitForApprovalToAWriterWhoMayReadTheirReports() throws Exception {
    try (TestServer writer = serverFor(Logins.CITY_WRITER, true);
        TestServer blind = serverFor(Logins.CITY_WRITER, false);
        TestServer reader = serverFor(Logins.CITY_READER, true);
        TestServer admin = serverFor(Logins.ADMIN, false)) {
      JsonNode waiting = json(writer.get("/runs"));
      assertEquals(1, waiting.size());
      JsonNode listed = waiting.get(0);
      assertEquals(run.id(), listed.get("id").asText());
      assertEquals(reportId, listed.get("reportId").asText());
      assertEquals("Weekly", listed.get("name").asText(), "the name of the report template");
      assertEquals(MONDAY, listed.get("at").asLong());
      assertEquals("last7", listed.get("periodId").asText());
      assertEquals(MONDAY, listed.get("createdAt").asLong());
      assertEquals(6, listed.size(), "and nothing else, such as its text");

      assertEquals(0, json(blind.get("/runs")).size(), "not for a user who may not read its data");
      assertEquals(403, reader.get("/runs").statusCode());
      assertEquals(1, json(admin.get("/runs?realm=smartcity")).size(), "a super user");

      String send = "/runs/" + run.id() + "/send";
      assertEquals(200, writer.post(send, body(Map.of(), updatedAt())).statusCode());
      assertEquals(0, json(writer.get("/runs")).size(), "a report that was sent waits no more");
    }
  }

  @Test
  void hidesTheRunFromAUserWhoMayNotReadItsReportAndRefusesAUserWhoMayNotWrite() throws Exception {
    String send = "/runs/" + run.id() + "/send";
    try (TestServer blind = serverFor(Logins.CITY_WRITER, false);
        TestServer reader = serverFor(Logins.CITY_READER, true)) {
      assertEquals(404, blind.get("/runs/" + run.id()).statusCode());
      assertEquals(404, blind.post(send, body(Map.of(), updatedAt())).statusCode());
      assertEquals(403, reader.get("/runs/" + run.id()).statusCode());
      assertEquals(403, reader.post(send, body(Map.of(), updatedAt())).statusCode());
    }
    try (TestServer admin = serverFor(Logins.ADMIN, false)) {
      assertEquals(
          200, admin.get("/runs/" + run.id() + "?realm=smartcity").statusCode(), "a super user");
    }
    assertEquals(List.of(), rendered);
  }

  @Test
  void refusesARunThatIsNotThereAndABodyThatIsNotTheTextOfTheReport() throws Exception {
    String send = "/runs/" + run.id() + "/send";
    try (TestServer writer = serverFor(Logins.CITY_WRITER, true)) {
      assertEquals(404, writer.get("/runs/" + UUID.randomUUID()).statusCode());
      assertEquals(400, writer.get("/runs/not-a-run").statusCode());
      for (String body :
          List.of(
              "{\"updatedAt\":" + updatedAt() + "}",
              "{\"text\":[],\"updatedAt\":" + updatedAt() + "}",
              "{\"text\":{\"findings\":1},\"updatedAt\":" + updatedAt() + "}",
              "{\"text\":{\"findings\":\" \"},\"updatedAt\":" + updatedAt() + "}",
              "{\"text\":{\"desc:w9\":\"No such widget.\"},\"updatedAt\":" + updatedAt() + "}",
              "{\"text\":{}}",
              "{\"text\":{},\"updatedAt\":\"" + updatedAt() + "\"}")) {
        assertEquals(400, writer.post(send, body).statusCode(), body);
      }
      HttpResponse<String> changed = writer.post(send, body(Map.of(), updatedAt() - 1));
      assertEquals(409, changed.statusCode());
      assertEquals(
          "the report was saved again since its text was written",
          json(changed).get("error").asText());
    }
    assertEquals(List.of(), rendered);
    assertEquals(Run.State.WAITING, schedules.find("smartcity", run.id()).orElseThrow().state());
  }
}
