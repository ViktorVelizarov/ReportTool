package com.example.reportservice.ai;

import static com.example.reportservice.support.TestServer.json;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.example.reportservice.auth.Access;
import com.example.reportservice.auth.Authenticator;
import com.example.reportservice.auth.LoginException;
import com.example.reportservice.auth.User;
import com.example.reportservice.config.AiSettings;
import com.example.reportservice.figures.FigureReader;
import com.example.reportservice.figures.ReportFigures;
import com.example.reportservice.figures.TimeFrame;
import com.example.reportservice.json.Json;
import com.example.reportservice.model.AssetTypeInfo;
import com.example.reportservice.openremote.ManagerApi;
import com.example.reportservice.openremote.ManagerClient;
import com.example.reportservice.support.FakeManager;
import com.example.reportservice.support.FakeModel;
import com.example.reportservice.support.FakeRealm;
import com.example.reportservice.support.Logins;
import com.example.reportservice.support.TestServer;
import com.example.reportservice.web.Router;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.io.IOException;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class AiEndpointsTest {

  private static final String SUBJECT = "The irrigation of the greenhouse.";
  private static final String FOCUS = "A tank level below 200 l.";
  private static final ZoneId AMSTERDAM = ZoneId.of("Europe/Amsterdam");

  /** An author of the realm of the tests of the web interface. */
  private static final User WRITER =
      new User(
          FakeRealm.REALM,
          "writer",
          false,
          Set.of(Access.READ.role(), Access.WRITE.role()),
          "writer-token");

  private final AtomicReference<Instant> now =
      new AtomicReference<>(Instant.parse("2026-11-16T12:00:00Z"));
  private FakeModel model;
  private FakeRealm realm;
  private FakeRealm serviceUser;
  private TestServer server;

  @BeforeEach
  void setUp() throws Exception {
    model = new FakeModel().answer(FakeModel.text(7));
    realm = new FakeRealm();
    serviceUser = new FakeRealm();
    start(settings());
  }

  @AfterEach
  void tearDown() {
    server.close();
    model.close();
  }

  /** The settings of the fake model. */
  private AiSettings settings() {
    return new AiSettings(model.baseUrl(), "writer-1", "sk-123", Duration.ofSeconds(45));
  }

  /**
   * Starts the service with these settings of the model, null when AI text is not set up, for an
   * author who reads the realm of the tests.
   */
  private void start(AiSettings settings) throws IOException {
    start(settings, Logins.as(WRITER), realm);
  }

  /**
   * Starts the service with these settings of the model and the logins that it lets in, for whom
   * the manager's API is the reader.
   */
  private void start(AiSettings settings, Authenticator logins, ManagerApi reader)
      throws IOException {
    if (server != null) {
      server.close();
    }
    Router router = new Router(logins);
    new AiEndpoints(new TextWriter(settings, now::get, serviceUser), user -> reader)
        .register(router);
    server = new TestServer(router::register);
  }

  /**
   * The report of the tests of the web interface as the web interface sends it to have its text
   * written: with the moment and the time zone that it is made for, and the answers of its author.
   */
  private static ObjectNode report() {
    ObjectNode report = (ObjectNode) FakeRealm.irrigationReport();
    report.put("asOf", FakeRealm.NOW.toEpochMilli());
    report.put("timeZone", AMSTERDAM.getId());
    report.putObject("instructions").put("subject", SUBJECT).put("focus", FOCUS);
    return report;
  }

  /** The report with no widgets. */
  private static ObjectNode emptyReport() {
    ObjectNode report = report();
    report.putObject("template").putArray("widgets");
    return report;
  }

  private HttpResponse<String> write(JsonNode report) throws IOException, InterruptedException {
    return server.post("/ai/text", report.toString());
  }

  @Test
  void saysThatAiTextIsNotSetUp() throws Exception {
    start(null);

    HttpResponse<String> response = server.get("/ai/status");

    assertEquals(200, response.statusCode());
    assertTrue(
        response.headers().firstValue("Content-Type").orElse("").startsWith("application/json"));
    assertEquals("{\"available\":false}", response.body());
  }

  @Test
  void namesTheModelAndTheHostThatTheFiguresAreSentTo() throws Exception {
    HttpResponse<String> response = server.get("/ai/status");

    assertEquals(200, response.statusCode());
    JsonNode status = json(response);
    assertTrue(status.get("available").asBoolean());
    assertEquals("writer-1", status.get("model").asText());
    assertEquals("127.0.0.1", status.get("host").asText());
    assertEquals(45, status.get("timeoutSeconds").asInt());
    assertEquals(4, status.size());
  }

  @Test
  void neverGivesTheKeyOrTheAddressOfTheApi() throws Exception {
    String body = server.get("/ai/status").body();

    assertFalse(body.contains("sk-123"));
    assertFalse(body.contains("/v1"));
  }

  @Test
  void readsNothingAndSendsNothingToTheModelWithoutALogin() throws Exception {
    start(
        settings(),
        authorization -> {
          throw new LoginException("a login is needed");
        },
        realm);

    HttpResponse<String> response = write(report());

    assertEquals(401, response.statusCode());
    assertEquals("a login is needed", json(response).get("error").asText());
    assertEquals(401, server.get("/ai/status").statusCode(), "nor does it say which model it has");
    assertTrue(realm.calls().isEmpty(), "the data is not read");
    assertTrue(model.requests().isEmpty(), "the model got nothing");
  }

  @Test
  void readsNothingAndSendsNothingToTheModelForAUserWhoMayOnlyReadTheReports() throws Exception {
    start(settings(), Logins.as(Logins.CITY_READER), realm);

    HttpResponse<String> response = write(report());

    assertEquals(403, response.statusCode());
    assertEquals("this needs the role write:services", json(response).get("error").asText());
    assertEquals(403, server.get("/ai/status").statusCode());
    assertTrue(realm.calls().isEmpty(), "the data is not read");
    assertTrue(model.requests().isEmpty(), "the model got nothing");
  }

  @Test
  void writesTheTextOfTheReportFromTheFiguresThatTheUserMayRead() throws Exception {
    HttpResponse<String> response = write(report());

    assertEquals(200, response.statusCode(), response.body());
    JsonNode text = json(response);
    assertEquals("This report is about the rooms.", text.get("introduction").asText());
    assertEquals("The rooms were 21.5 degrees on average.", text.get("findings").asText());
    assertEquals("Nothing needs attention.", text.get("conclusion").asText());
    assertEquals(4, text.size());
    JsonNode descriptions = text.get("descriptions");
    assertEquals(
        List.of(
            "irrigation-1",
            "irrigation-2",
            "irrigation-3",
            "irrigation-4",
            "irrigation-5",
            "irrigation-6",
            "irrigation-7"),
        descriptions.properties().stream().map(Map.Entry::getKey).toList(),
        "a description under the ID of each widget, in the order of the report");
    assertEquals("Widget 2 shows a room.", descriptions.get("irrigation-2").asText());

    // the prompt is made from the figures that the user reads, in the time zone of the report
    List<AssetTypeInfo> assetModel =
        ManagerClient.convert(FakeRealm.assetInfos(), new TypeReference<>() {});
    ReportFigures figures =
        FigureReader.read(
            new FakeRealm(),
            assetModel,
            FakeRealm.REALM,
            "Irrigation report",
            "last7",
            FakeRealm.NOW,
            AMSTERDAM,
            FakeRealm.irrigationReport().get("template"));
    Prompt prompt = Prompt.of(figures, new Instructions(SUBJECT, FOCUS, true, true));
    JsonNode messages = model.requests().getFirst().get("messages");
    assertEquals(prompt.system(), messages.get(0).get("content").asText());
    assertEquals(prompt.user(), messages.get(1).get("content").asText());
    assertTrue(prompt.user().contains("\n2. Tank level (Gauge)\n- Tank level, Soil drip 1\n"));
    assertTrue(
        realm.calls().stream()
            .anyMatch(
                call ->
                    call.startsWith("POST /asset/query ")
                        && call.contains("\"realm\":{\"name\":\"manufacturer\"}")),
        "the data of the realm of the user");
    assertEquals(
        List.of("GET /model/assetInfos"),
        serviceUser.calls(),
        "only the asset model, which is the same for everyone, is read as the service");
  }

  @Test
  void writesTheTextOfAReportWithoutWidgets() throws Exception {
    model.answer(FakeModel.text(0));

    HttpResponse<String> response = write(emptyReport());

    assertEquals(200, response.statusCode(), response.body());
    assertEquals("{}", json(response).get("descriptions").toString());
    assertTrue(realm.calls().isEmpty(), "there is no data to read");
  }

  @Test
  void rejectsABodyThatIsNotAReport() throws Exception {
    assertRejected("invalid name", report -> report.put("name", 12));
    assertRejected("invalid periodId", report -> report.remove("periodId"));
    assertRejected("invalid periodId", report -> report.put("periodId", "last8"));
    assertRejected("invalid asOf", report -> report.remove("asOf"));
    assertRejected("invalid asOf", report -> report.put("asOf", 0));
    assertRejected("invalid asOf", report -> report.put("asOf", 1.5));
    assertRejected("invalid asOf", report -> report.put("asOf", "1791100000000"));
    assertRejected("invalid timeZone", report -> report.put("timeZone", "Mars/Olympus"));
    assertRejected("invalid template", report -> report.remove("template"));
    assertRejected("invalid template", report -> report.putObject("template"));
    assertRejected("invalid template", report -> report.putObject("template").putObject("widgets"));
    assertRejected("invalid instructions", report -> report.remove("instructions"));
    assertRejected("invalid instructions", report -> report.put("instructions", "Write it."));
    assertEquals(400, server.post("/ai/text", "[]").statusCode());
    assertTrue(realm.calls().isEmpty(), "the data is not read");
    assertTrue(model.requests().isEmpty(), "the model is not called");
  }

  @Test
  void rejectsAReportWithAWidgetThatTheWebInterfaceDoesNotHave() throws Exception {
    ObjectNode report = report();
    ((ObjectNode) report.get("template").get("widgets").get(0)).put("widgetTypeId", "map");

    HttpResponse<String> response = write(report);

    assertEquals(400, response.statusCode());
    assertEquals("invalid report: unknown widget type: map", json(response).get("error").asText());
    assertTrue(model.requests().isEmpty(), "the model is not called");
  }

  private void assertRejected(String error, Consumer<ObjectNode> change) throws Exception {
    ObjectNode report = report();
    change.accept(report);

    HttpResponse<String> response = write(report);

    assertEquals(400, response.statusCode(), report.toString());
    assertEquals(error, json(response).get("error").asText(), report.toString());
  }

  @Test
  void asksTheModelNothingBeforeBothQuestionsAreAnswered() throws Exception {
    ObjectNode report = report();
    report.putObject("instructions").put("subject", SUBJECT).put("focus", " \n");

    HttpResponse<String> response = write(report);

    assertEquals(400, response.statusCode());
    assertEquals("the questions for the AI are not answered", json(response).get("error").asText());
    assertTrue(realm.calls().isEmpty(), "the data is not read");
    assertTrue(model.requests().isEmpty(), "the model is not called");
  }

  @Test
  void rejectsAReportWithTooManyFiguresForTheAi() throws Exception {
    // the prompt of the report without widgets grows by a character with each one of its name
    Instructions instructions = new Instructions(SUBJECT, FOCUS, true, true);
    TimeFrame frame = TimeFrame.of("last7", FakeRealm.NOW, AMSTERDAM);
    int oneCharacter =
        Prompt.of(new ReportFigures("x", frame, AMSTERDAM, List.of()), instructions).length();
    String longest = "x".repeat(TextWriter.MAX_PROMPT_CHARS - oneCharacter + 1);
    model.answer(FakeModel.text(0));

    assertEquals(200, write(emptyReport().put("name", longest)).statusCode());
    HttpResponse<String> response = write(emptyReport().put("name", longest + "x"));

    assertEquals(413, response.statusCode());
    assertEquals(
        "the report has too many figures for the AI", json(response).get("error").asText());
    assertEquals(1, model.requests().size(), "the model is not called for it");
  }

  @Test
  void saysSoWhenAiTextIsNotSetUp() throws Exception {
    start(null);

    HttpResponse<String> response = write(report());

    assertEquals(503, response.statusCode());
    assertEquals("AI text is not set up", json(response).get("error").asText());
    assertTrue(realm.calls().isEmpty(), "the data is not read");
  }

  @Test
  void saysThatAiTextIsNotSetUpBeforeItLooksAtTheBody() throws Exception {
    start(null);

    HttpResponse<String> response = write(Json.object());

    assertEquals(503, response.statusCode(), "not a 400 for a body that is not a report");
    assertEquals("AI text is not set up", json(response).get("error").asText());
  }

  @Test
  void passesOnWhyTheModelGaveNoText() throws Exception {
    model.respond(401, "{\"error\":{\"message\":\"invalid x-api-key sk-123\"}}");

    HttpResponse<String> response = write(report());

    assertEquals(502, response.statusCode());
    assertEquals(
        "the AI service refused the key (AI_API_KEY)", json(response).get("error").asText());
    assertFalse(response.body().contains("sk-123"));
    assertFalse(response.body().contains("OpenRemote"), "it is not the manager that failed");
  }

  @Test
  void passesOnThatTheManagerCouldNotBeRead() throws Exception {
    start(
        settings(),
        Logins.as(WRITER),
        (method, path, body) -> {
          throw new IOException("Connection refused");
        });

    HttpResponse<String> response = write(report());

    assertEquals(502, response.statusCode());
    assertTrue(
        json(response).get("error").asText().startsWith("OpenRemote request failed"),
        response.body());
    assertTrue(model.requests().isEmpty(), "the model is not called");
  }

  @Test
  void answersInTimeWhenTheModelDoesNot() throws Exception {
    start(new AiSettings(model.baseUrl(), "writer-1", null, Duration.ofMillis(300)));
    model.hold();

    HttpResponse<String> response = write(report());

    assertEquals(504, response.statusCode());
    assertTrue(json(response).get("error").asText().startsWith("the AI did not answer within "));
  }

  @Test
  void letsTwoCallsRunAtATimeAndRefusesTheThirdBeforeItReadsTheData() throws Exception {
    model.hold();
    Callable<HttpResponse<String>> call = () -> write(report());
    try (ExecutorService callers = Executors.newVirtualThreadPerTaskExecutor()) {
      Future<HttpResponse<String>> first = callers.submit(call);
      Future<HttpResponse<String>> second = callers.submit(call);
      FakeManager.await(() -> model.requests().size() == TextWriter.MAX_CALLS_AT_A_TIME);
      int reads = realm.calls().size();

      HttpResponse<String> third = write(report());

      assertEquals(429, third.statusCode());
      assertEquals("the AI is busy: try again in a moment", json(third).get("error").asText());
      assertEquals(2, model.requests().size(), "the model is not called for it");
      assertEquals(reads, realm.calls().size(), "nor is the data read");

      model.release();
      assertEquals(200, first.get().statusCode());
      assertEquals(200, second.get().statusCode());
    }
    assertEquals(200, write(report()).statusCode(), "there is room again");
  }

  @Test
  void letsTenCallsStartInAMinute() throws Exception {
    model.answer(FakeModel.text(0));
    for (int call = 1; call <= TextWriter.MAX_CALLS_PER_MINUTE; call++) {
      assertEquals(200, write(emptyReport()).statusCode(), "call " + call);
    }

    HttpResponse<String> next = write(emptyReport());

    assertEquals(429, next.statusCode());
    assertEquals("the AI is busy: try again in a moment", json(next).get("error").asText());
    assertEquals(10, model.requests().size(), "the model is not called for it");

    now.updateAndGet(instant -> instant.plus(Duration.ofMinutes(1)));
    assertEquals(200, write(emptyReport()).statusCode(), "a minute later");
  }

  @Test
  void aCallThatFailedLeavesRoomForTheNext() throws Exception {
    model.respond(500, "");
    for (int call = 0; call < 3; call++) {
      assertEquals(502, write(report()).statusCode());
    }
    realm.refuse(FakeRealm.DRIP_1, "flowWater", 413);
    for (int call = 0; call < 3; call++) {
      HttpResponse<String> response = write(report());
      assertEquals(413, response.statusCode(), response.body());
      assertEquals(
          "an attribute has too many data points for one query: use a shorter time frame",
          json(response).get("error").asText());
    }

    model.answer(FakeModel.text(0));

    assertEquals(200, write(emptyReport()).statusCode());
  }

  @Test
  void rejectsOtherMethodsAndUnknownPaths() throws Exception {
    HttpResponse<String> post = server.send("POST", "/ai/status");
    assertEquals(405, post.statusCode());
    assertEquals("GET", post.headers().firstValue("Allow").orElse(null));

    HttpResponse<String> get = server.get("/ai/text");
    assertEquals(405, get.statusCode());
    assertEquals("POST", get.headers().firstValue("Allow").orElse(null));

    // not a route: the service leaves this path to the web interface, which opens the realm that is
    // called ai
    assertEquals(404, server.get("/ai").statusCode());
    assertEquals(404, server.get("/ai/status/model").statusCode());
  }
}
