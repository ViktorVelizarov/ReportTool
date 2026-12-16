package com.example.reportservice.report;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.example.reportservice.ai.TextWriter;
import com.example.reportservice.config.AiSettings;
import com.example.reportservice.json.Json;
import com.example.reportservice.mail.Email;
import com.example.reportservice.mail.Mailer;
import com.example.reportservice.openremote.ManagerApi;
import com.example.reportservice.support.FakeModel;
import com.example.reportservice.support.FakeRealm;
import com.example.reportservice.web.ApiException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.io.IOException;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Consumer;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.function.Executable;
import org.junit.jupiter.api.io.TempDir;

class ScheduledReportsTest {

  /** 08:00 on Monday 14 December 2026 in Amsterdam: the first moment of the schedules. */
  private static final Instant MONDAY = Instant.parse("2026-12-14T07:00:00Z");

  /** Saturday 12 December 2026, 10:00 in Amsterdam: when the reports are saved. */
  private static final Instant SATURDAY = Instant.parse("2026-12-12T09:00:00Z");

  private static final byte[] PDF = "%PDF-1.7 a report".getBytes(UTF_8);
  private static final String ASSET = "5gONhfos3F5M9v8JcZSUoF";

  /** Every Monday at 08:00 in Amsterdam, without AI text. */
  private static final String SCHEDULE =
      """
      {"enabled":true,
       "event":{"start":1797231600000,"end":1797235200000,"recurrence":"FREQ=WEEKLY;BYDAY=MO"},
       "timeZone":"Europe/Amsterdam","width":1100,"aiText":false,"admin":"",
       "recipients":["ops@example.com"],"subject":"{report}","message":""}""";

  /**
   * Where Report Studio opens in the manager for a user of a realm, which the emails to a report
   * admin link to: followed by the realm.
   */
  private static final String MANAGER = "https://example.com/manager/?realm=";

  /** The text of a report with AI text that was approved, as the web interface sends it. */
  private static final Map<String, String> TEXT =
      Map.of("introduction", "The week was calm.", "desc:w1", "It stayed at 21 degrees.");

  /** A clock that tells the time it was set to. */
  private static final class TestClock extends Clock {
    private volatile Instant now = SATURDAY;

    @Override
    public ZoneId getZone() {
      return ZoneOffset.UTC;
    }

    @Override
    public Clock withZone(ZoneId zone) {
      return this;
    }

    @Override
    public Instant instant() {
      return now;
    }
  }

  @TempDir Path folder;

  private final TestClock clock = new TestClock();

  /** What the PDFs were made of, one line each: realm, width, time zone, token, name and asOf. */
  private final List<String> rendered = new CopyOnWriteArrayList<>();

  /** The requests that the PDFs were made of. */
  private final List<JsonNode> requests = new CopyOnWriteArrayList<>();

  /** What the next PDF does instead of being made, if anything. */
  private Runnable whileRendering = () -> {};

  /** The emails that were sent. */
  private final List<Email> sent = new CopyOnWriteArrayList<>();

  /** What sends the emails of the scheduled reports that are made next; null without email. */
  private Mailer mailer = sent::add;

  /** The manager's API as the service user, for the scheduled reports that are made next. */
  private ManagerApi serviceUser = (method, path, body) -> Json.object().arrayNode();

  /** The model that writes the text of the scheduled reports that are made next; null for none. */
  private AiSettings ai;

  private ReportStore reports;
  private ScheduledReports schedules;

  @BeforeEach
  void setUp() throws IOException {
    reports = new ReportStore(folder, clock);
    schedules = scheduledReports();
  }

  /** The scheduled reports of the folder, as they are when the service starts. */
  private ScheduledReports scheduledReports() throws IOException {
    return new ScheduledReports(
        folder,
        clock,
        serviceUser,
        () -> "service-token",
        (realm, width, timeZone, report, token) -> {
          whileRendering.run();
          requests.add(report);
          rendered.add(
              String.join(
                  " ",
                  realm,
                  "" + width,
                  timeZone,
                  token,
                  report.path("name").asText(),
                  Instant.ofEpochMilli(report.path("asOf").asLong()).toString()));
          return PDF;
        },
        mailer,
        new TextWriter(ai, clock, serviceUser),
        realm -> MANAGER + realm);
  }

  /** Saves a report with the schedule, changed first, at the time of the clock; gives its ID. */
  private String save(String name, Consumer<ObjectNode> change) throws IOException {
    ObjectNode schedule = (ObjectNode) Json.read(SCHEDULE.getBytes(UTF_8));
    change.accept(schedule);
    return reports.create("smartcity", draft(name, schedule)).id();
  }

  private static ReportDraft draft(String name, JsonNode schedule) throws IOException {
    ObjectNode body =
        (ObjectNode)
            Json.read(
                """
                {"periodId":"last7","template":{"widgets":[{"id":"w1","widgetConfig":
                 {"attributeRefs":[{"id":"%s","name":"temperature"}]}}]}}"""
                    .formatted(ASSET)
                    .getBytes(UTF_8));
    body.put("name", name).set("schedule", schedule);
    return ReportDraft.of(body);
  }

  /** Saves a report with AI text, whose report admin is admin@example.com; gives its ID. */
  private String saveWithAiText() throws IOException {
    return save("Weekly", s -> s.put("aiText", true).put("admin", "admin@example.com"));
  }

  /**
   * Saves the report of the tests of the web interface with AI text and the answers of its author,
   * for the scheduled reports that read the realm of those tests as the service user and have the
   * model write their text; gives its ID.
   */
  private String saveForTheAi(FakeModel model, FakeRealm realm, String focus) throws IOException {
    ai = new AiSettings(model.baseUrl(), "writer-1", null, Duration.ofSeconds(10));
    serviceUser = realm;
    schedules = scheduledReports();
    ObjectNode schedule = (ObjectNode) Json.read(SCHEDULE.getBytes(UTF_8));
    schedule.put("aiText", true).put("admin", "admin@example.com");
    ObjectNode body = (ObjectNode) FakeRealm.irrigationReport();
    body.set("schedule", schedule);
    body.putObject("instructions")
        .put("subject", "The irrigation of the greenhouse.")
        .put("focus", focus);
    return reports.create("smartcity", ReportDraft.of(body)).id();
  }

  private long updatedAt(String reportId) {
    return reports.find("smartcity", reportId).orElseThrow().updatedAt();
  }

  private static void assertStatus(int status, Executable call) {
    assertEquals(status, assertThrows(ApiException.class, call).status());
  }

  private void checkAt(String moment) throws InterruptedException {
    clock.now = Instant.parse(moment);
    schedules.check();
  }

  private List<FinishedReport> finished(String reportId) {
    return new FinishedReportStore(folder).list("smartcity", reportId);
  }

  /** The runs that were kept, oldest moment first. */
  private List<Run> runs() throws IOException {
    Path folder = this.folder.resolve("smartcity").resolve("runs");
    List<Run> runs = new ArrayList<>();
    if (Files.isDirectory(folder)) {
      try (DirectoryStream<Path> files = Files.newDirectoryStream(folder)) {
        for (Path file : files) {
          runs.add(Json.convert(Json.read(Files.readAllBytes(file)), new TypeReference<Run>() {}));
        }
      }
    }
    runs.sort((a, b) -> Long.compare(a.at(), b.at()));
    return runs;
  }

  @Test
  void makesTheReportOfAMomentThatHasPassedAsTheServiceUserAndKeepsItWithTheSavedReport()
      throws Exception {
    String id = save("Weekly", s -> {});

    checkAt("2026-12-14T06:59:59Z");
    assertEquals(List.of(), rendered, "not before 08:00");

    checkAt("2026-12-14T07:00:01Z");
    assertEquals(
        List.of("smartcity 1100 Europe/Amsterdam service-token Weekly " + MONDAY), rendered);
    FinishedReport pdf = finished(id).get(0);
    assertEquals("Weekly", pdf.name());
    assertEquals("last7", pdf.periodId());
    assertEquals(MONDAY.toEpochMilli(), pdf.asOf(), "made as of the moment");
    assertNull(pdf.createdBy(), "no user had it made");
    assertEquals(Map.of(ASSET, Set.of("temperature")), pdf.shows());
    Run run = runs().get(0);
    assertEquals(Run.State.SENT, run.state());
    assertEquals(id, run.reportId());
    assertEquals(MONDAY.toEpochMilli(), run.at());
    assertEquals(pdf.id(), run.finishedId());
    assertEquals(run.id(), pdf.runId());
    assertNull(run.error());

    checkAt("2026-12-14T07:01:01Z");
    checkAt("2026-12-21T06:00:00Z");
    assertEquals(1, rendered.size(), "nothing more until the next Monday");
    checkAt("2026-12-21T07:00:01Z");
    assertEquals(2, finished(id).size());
  }

  @Test
  void makesNothingYetForAReportWithAiTextButEmailsItsReportAdminALinkToCheckIt() throws Exception {
    String id = saveWithAiText();

    checkAt("2026-12-14T07:00:01Z");

    assertEquals(List.of(), rendered);
    assertEquals(List.of(), finished(id));
    Run run = runs().get(0);
    assertEquals(Run.State.WAITING, run.state());
    assertTrue(run.aiText());
    assertEquals(MONDAY.toEpochMilli(), run.at());
    assertNull(run.finishedId());
    assertNull(run.error());
    assertNull(run.approvedBy());
    assertNull(run.text(), "AI text is not set up: it is written when the report admin opens it");
    assertNull(run.writtenFor());
    Email email = sent.get(0);
    assertEquals(List.of("admin@example.com"), email.to(), "only the report admin");
    assertEquals(
        "Check \u201cWeekly\u201d for 7 Dec \u2013 14 Dec 2026 before it is sent", email.subject());
    assertTrue(email.text().contains("\n" + MANAGER + "smartcity\n"), email.text());
    assertTrue(email.text().contains("\n" + MANAGER + "master\n"), "and for a super user");
    assertTrue(email.text().contains(" The AI writes its text when you open it: "), email.text());
    assertEquals(List.of(), email.attachments());

    checkAt("2026-12-14T07:01:01Z");
    assertEquals(1, sent.size(), "asked once");
    assertEquals(1, runs().size());
  }

  @Test
  void hasTheAiWriteTheTextWhenTheRunIsMadeSoThatItsReportAdminFindsItReady() throws Exception {
    try (FakeModel model = new FakeModel().answer(FakeModel.text(7))) {
      FakeRealm realm = new FakeRealm();
      String id = saveForTheAi(model, realm, "A tank level below 200 l.");

      checkAt("2026-12-14T07:00:01Z");

      Run run = runs().get(0);
      assertEquals(Run.State.WAITING, run.state());
      assertEquals("This report is about the rooms.", run.text().introduction());
      assertEquals(
          List.of(
              "irrigation-1",
              "irrigation-2",
              "irrigation-3",
              "irrigation-4",
              "irrigation-5",
              "irrigation-6",
              "irrigation-7"),
          List.copyOf(run.text().descriptions().keySet()));
      assertEquals("Widget 7 shows a room.", run.text().descriptions().get("irrigation-7"));
      assertEquals(updatedAt(id), run.writtenFor(), "about the report as it was saved then");
      String prompt = model.requests().getFirst().get("messages").get(1).get("content").asText();
      assertTrue(
          prompt.contains(
              "\nName: Irrigation report\nTime frame: Last 7 days, 7 Dec \u2013 14 Dec 2026\n"),
          "the report as of the moment of the run, in the time zone of its schedule");
      assertTrue(realm.calls().contains("GET /model/assetInfos"), "read as the service user");
      assertTrue(
          realm.calls().stream()
              .anyMatch(
                  call ->
                      call.startsWith("POST /asset/query ")
                          && call.contains("\"realm\":{\"name\":\"smartcity\"}")),
          "the data of the realm of the report");
      Email email = sent.get(0);
      assertTrue(
          email.text().contains(" The AI wrote its text: approve, edit or remove each block of "),
          email.text());
      assertEquals(List.of(), rendered, "nothing is made before the text is checked");

      Map<String, String> text = Map.of("desc:irrigation-1", "The water flowed.");
      Run made = schedules.send("smartcity", run.id(), text, updatedAt(id), "writer");

      assertEquals(Run.State.SENT, made.state());
      assertNull(made.text(), "the report that is made has the text that was approved");
      assertNull(made.writtenFor());
      assertEquals(List.of(made), runs());
    }
  }

  @Test
  void leavesTheTextToTheReportAdminWhenTheAiCannotWriteIt() throws Exception {
    try (FakeModel model = new FakeModel().respond(500, "")) {
      saveForTheAi(model, new FakeRealm(), "A tank level below 200 l.");

      checkAt("2026-12-14T07:00:01Z");

      Run run = runs().get(0);
      assertEquals(Run.State.WAITING, run.state());
      assertFalse(model.requests().isEmpty(), "the model was asked");
      assertNull(run.text());
      assertNull(run.writtenFor());
      assertNull(run.error(), "the report admin is emailed all the same");
      assertTrue(
          sent.get(0).text().contains(" The AI writes its text when you open it: "),
          sent.get(0).text());
    }
  }

  @Test
  void asksTheAiNothingWhenTheQuestionsForItAreNotAnswered() throws Exception {
    try (FakeModel model = new FakeModel().answer(FakeModel.text(7))) {
      FakeRealm realm = new FakeRealm();
      saveForTheAi(model, realm, " ");

      checkAt("2026-12-14T07:00:01Z");

      Run run = runs().get(0);
      assertEquals(Run.State.WAITING, run.state());
      assertNull(run.text(), "the report admin answers them when they open it");
      assertTrue(model.requests().isEmpty());
      assertTrue(realm.calls().isEmpty(), "nor is the data read");
      assertTrue(sent.get(0).text().contains(" The AI writes its text when you open it: "));
    }
  }

  @Test
  void keepsTheRunWaitingWhenItsReportAdminCannotBeEmailed() throws Exception {
    mailer =
        email -> {
          throw new IOException("The email could not be sent: 535 Authentication failed");
        };
    schedules = scheduledReports();
    saveWithAiText();

    checkAt("2026-12-14T07:00:01Z");

    Run run = runs().get(0);
    assertEquals(Run.State.WAITING, run.state());
    assertEquals("The email could not be sent: 535 Authentication failed", run.error());
  }

  @Test
  void keepsTheRunWaitingWithoutAnEmailWhenEmailIsNotSetUp() throws Exception {
    mailer = null;
    schedules = scheduledReports();
    saveWithAiText();

    checkAt("2026-12-14T07:00:01Z");

    Run run = runs().get(0);
    assertEquals(Run.State.WAITING, run.state());
    assertNull(run.error());
  }

  @Test
  void remindsTheReportAdminEachDayUntilTheReportIsSent() throws Exception {
    String id = saveWithAiText();
    checkAt("2026-12-14T07:00:01Z");
    assertEquals(1, sent.size(), "asked to check it");

    checkAt("2026-12-15T07:00:00Z");
    assertEquals(1, sent.size(), "not a day later yet");
    checkAt("2026-12-15T07:00:01Z");
    assertEquals(2, sent.size());
    Email reminder = sent.get(1);
    assertEquals(List.of("admin@example.com"), reminder.to());
    assertEquals(
        "Reminder: check \u201cWeekly\u201d for 7 Dec \u2013 14 Dec 2026 before it is sent",
        reminder.subject());
    assertTrue(
        reminder.text().contains(" has waited since 14 Dec 2026 for its text to be checked, "),
        reminder.text());
    assertTrue(reminder.text().contains("\n" + MANAGER + "smartcity\n"), reminder.text());
    Run run = runs().get(0);
    assertEquals(Run.State.WAITING, run.state());
    assertEquals(Instant.parse("2026-12-15T07:00:01Z").toEpochMilli(), run.remindedAt());

    checkAt("2026-12-15T12:00:00Z");
    assertEquals(2, sent.size(), "once a day");
    checkAt("2026-12-16T07:00:01Z");
    assertEquals(3, sent.size(), "a day after the last reminder");

    schedules.send("smartcity", run.id(), TEXT, updatedAt(id), "writer");
    assertEquals(4, sent.size(), "the report itself");
    checkAt("2026-12-18T07:00:01Z");
    assertEquals(4, sent.size(), "a report that was sent waits no more");
  }

  @Test
  void remindsNobodyOfAReportThatCannotBeSentOrWhenEmailIsNotSetUp() throws Exception {
    String id = saveWithAiText();
    checkAt("2026-12-14T07:00:01Z");
    reports.update(
        "smartcity",
        id,
        draft(
            "Weekly",
            Json.read(
                SCHEDULE
                    .replace("\"enabled\":true", "\"enabled\":false")
                    .replace("\"aiText\":false", "\"aiText\":true")
                    .replace("\"admin\":\"\"", "\"admin\":\"admin@example.com\"")
                    .getBytes(UTF_8))));

    checkAt("2026-12-15T07:00:01Z");
    assertEquals(1, sent.size(), "its schedule is paused, so it cannot be sent");
    assertEquals(List.of(), schedules.waiting("smartcity"), "and it does not wait for approval");

    mailer = null;
    schedules = scheduledReports();
    String other = save("Second", s -> s.put("aiText", true).put("admin", "admin@example.com"));
    checkAt("2026-12-21T07:00:01Z");
    checkAt("2026-12-22T07:00:01Z");
    Run waiting = schedules.waiting("smartcity").get(0).run();
    assertEquals(other, waiting.reportId());
    assertNull(waiting.remindedAt(), "no email without a mail server");
  }

  @Test
  void notesAReminderThatFailsAndTriesAgainTheNextDay() throws Exception {
    mailer =
        email -> {
          if (email.subject().startsWith("Reminder")) {
            throw new IOException("The email could not be sent: 535 Authentication failed");
          }
          sent.add(email);
        };
    schedules = scheduledReports();
    saveWithAiText();
    checkAt("2026-12-14T07:00:01Z");

    checkAt("2026-12-15T07:00:01Z");
    Run run = runs().get(0);
    assertEquals("The email could not be sent: 535 Authentication failed", run.error());
    assertEquals(Instant.parse("2026-12-15T07:00:01Z").toEpochMilli(), run.remindedAt());

    checkAt("2026-12-15T08:00:00Z");
    assertEquals(run, runs().get(0), "not again within the day");
    checkAt("2026-12-16T07:00:01Z");
    assertEquals(Instant.parse("2026-12-16T07:00:01Z").toEpochMilli(), runs().get(0).remindedAt());
  }

  @Test
  void listsTheRunsThatWaitForApprovalOldestFirst() throws Exception {
    String weekly = saveWithAiText();
    String plain = save("Without AI", s -> {});
    checkAt("2026-12-14T07:00:01Z");
    checkAt("2026-12-21T07:00:01Z");

    List<ScheduledReports.Waiting> waiting = schedules.waiting("smartcity");

    assertEquals(
        List.of(MONDAY.toEpochMilli(), Instant.parse("2026-12-21T07:00:00Z").toEpochMilli()),
        waiting.stream().map(w -> w.run().at()).toList());
    assertTrue(waiting.stream().allMatch(w -> w.report().id().equals(weekly)));
    assertTrue(runs().stream().anyMatch(run -> run.reportId().equals(plain)), "made, not waiting");
    assertEquals(List.of(), schedules.waiting("manufacturer"));
  }

  @Test
  void sendsTheReportOfAWaitingRunWithTheApprovedTextAsOfTheMomentOfTheRunOnce() throws Exception {
    String id = saveWithAiText();
    checkAt("2026-12-14T07:00:01Z");
    Run waiting = runs().get(0);
    clock.now = Instant.parse("2026-12-14T09:30:00Z");

    Run run = schedules.send("smartcity", waiting.id(), TEXT, updatedAt(id), "writer");

    assertEquals(
        List.of("smartcity 1100 Europe/Amsterdam service-token Weekly " + MONDAY), rendered);
    assertEquals(
        TEXT,
        Json.convert(requests.get(0).get("text"), new TypeReference<Map<String, String>>() {}));
    assertEquals(Run.State.SENT, run.state());
    assertEquals("writer", run.approvedBy());
    assertNull(run.error());
    assertEquals(List.of(run), runs(), "kept as it is sent");
    FinishedReport pdf = finished(id).get(0);
    assertEquals(pdf.id(), run.finishedId());
    assertEquals(waiting.id(), pdf.runId());
    assertEquals(MONDAY.toEpochMilli(), pdf.asOf());
    Email email = sent.get(1);
    assertEquals(List.of("ops@example.com"), email.to(), "after the email to the report admin");
    assertArrayEquals(PDF, email.attachments().get(0).content());

    assertStatus(409, () -> schedules.send("smartcity", waiting.id(), TEXT, updatedAt(id), "w"));
    assertEquals(1, rendered.size(), "sent once");
  }

  @Test
  void sendsNothingForARunThatIsNotThereOrAReportThatChangedSinceItsTextWasWritten()
      throws Exception {
    String id = saveWithAiText();
    checkAt("2026-12-14T07:00:01Z");
    String run = runs().get(0).id();
    long updatedAt = updatedAt(id);

    assertStatus(404, () -> schedules.send("smartcity", UUID.randomUUID() + "", TEXT, 0, "w"));
    assertStatus(404, () -> schedules.send("manufacturer", run, TEXT, updatedAt, "w"));
    assertStatus(409, () -> schedules.send("smartcity", run, TEXT, updatedAt - 1, "w"));
    assertStatus(
        400,
        () ->
            schedules.send("smartcity", run, Map.of("desc:w9", "No such widget."), updatedAt, "w"));
    // the schedule is paused
    ObjectNode schedule = (ObjectNode) Json.read(SCHEDULE.getBytes(UTF_8));
    schedule.put("enabled", false).put("aiText", true).put("admin", "admin@example.com");
    clock.now = Instant.parse("2026-12-14T09:00:00Z");
    reports.update("smartcity", id, draft("Weekly", schedule));
    assertStatus(409, () -> schedules.send("smartcity", run, TEXT, updatedAt(id), "w"));

    assertEquals(List.of(), rendered);
    assertEquals(Run.State.WAITING, runs().get(0).state(), "it still waits");
    assertEquals(1, sent.size(), "only the email to the report admin");
  }

  @Test
  void keepsTheRunWaitingWhenItsPdfCannotBeMade() throws Exception {
    String id = saveWithAiText();
    checkAt("2026-12-14T07:00:01Z");
    String run = runs().get(0).id();
    whileRendering =
        () -> {
          throw new ApiException(502, "The PDF could not be made: the browser stopped");
        };

    assertStatus(502, () -> schedules.send("smartcity", run, TEXT, updatedAt(id), "writer"));
    assertEquals(Run.State.WAITING, runs().get(0).state());
    assertEquals(List.of(), finished(id));

    whileRendering = () -> {};
    assertEquals(
        Run.State.SENT, schedules.send("smartcity", run, TEXT, updatedAt(id), "writer").state());
  }

  @Test
  void sendsARunOnlyOnceWhenItIsSentTwiceAtATime() throws Exception {
    String id = saveWithAiText();
    checkAt("2026-12-14T07:00:01Z");
    String run = runs().get(0).id();
    long updatedAt = updatedAt(id);
    whileRendering =
        () -> assertStatus(409, () -> schedules.send("smartcity", run, TEXT, updatedAt, "other"));

    assertEquals(
        Run.State.SENT, schedules.send("smartcity", run, TEXT, updatedAt, "writer").state());
    assertEquals(1, rendered.size());
  }

  @Test
  void keepsNothingOfARunWhoseSavedReportWasRemovedWhileItWasSent() throws Exception {
    String id = saveWithAiText();
    checkAt("2026-12-14T07:00:01Z");
    String run = runs().get(0).id();
    long updatedAt = updatedAt(id);
    whileRendering = () -> reports.delete("smartcity", id);

    assertStatus(404, () -> schedules.send("smartcity", run, TEXT, updatedAt, "writer"));

    assertEquals(1, sent.size(), "only the email to the report admin");
    assertEquals(List.of(), runs());
    assertFalse(Files.exists(folder.resolve("smartcity").resolve(id)));
  }

  @Test
  void makesOnlyTheLastOfTheMomentsThatWereMissedAndNoneFromBeforeTheScheduleWasSaved()
      throws Exception {
    clock.now = Instant.parse("2026-12-14T08:00:00Z"); // after 08:00 on Monday
    save("Daily", s -> ((ObjectNode) s.get("event")).put("recurrence", "FREQ=DAILY"));

    checkAt("2026-12-17T11:00:00Z");

    assertEquals(
        List.of("smartcity 1100 Europe/Amsterdam service-token Daily 2026-12-17T07:00:00Z"),
        rendered,
        "Thursday only: not Tuesday or Wednesday, nor Monday, before the schedule was saved");
  }

  @Test
  void makesNoMomentTwiceAlsoAfterARestart() throws Exception {
    String id = save("Weekly", s -> {});
    checkAt("2026-12-14T07:00:01Z");

    schedules = scheduledReports();
    checkAt("2026-12-14T09:00:00Z");
    assertEquals(1, rendered.size());

    checkAt("2026-12-21T07:00:01Z");
    assertEquals(2, finished(id).size());
  }

  @Test
  void makesAMomentThatWasMissedOnceWhenTheServiceIsBack() throws Exception {
    save("Weekly", s -> {});

    checkAt("2026-12-15T12:00:00Z");
    checkAt("2026-12-15T12:01:00Z");

    assertEquals(
        List.of("smartcity 1100 Europe/Amsterdam service-token Weekly " + MONDAY), rendered);
  }

  @Test
  void makesNothingForAPausedScheduleNorForItsMomentsWhenItIsSwitchedOnAgain() throws Exception {
    String id = save("Weekly", s -> s.put("enabled", false));
    reports.create("smartcity", draft("Plain", null));
    checkAt("2026-12-14T07:00:01Z");
    assertEquals(List.of(), rendered);

    clock.now = Instant.parse("2026-12-14T09:00:00Z");
    reports.update("smartcity", id, draft("Weekly", Json.read(SCHEDULE.getBytes(UTF_8))));
    checkAt("2026-12-14T09:01:00Z");
    assertEquals(List.of(), rendered, "not for 08:00, when it was paused");

    checkAt("2026-12-21T07:00:01Z");
    assertEquals(1, rendered.size());
    assertEquals(1, runs().size());
  }

  @Test
  void keepsARunThatFailedAndDoesNotMakeItAgain() throws Exception {
    String id = save("Weekly", s -> {});
    whileRendering =
        () -> {
          throw new ApiException(502, "The PDF could not be made: the browser stopped");
        };

    checkAt("2026-12-14T07:00:01Z");
    checkAt("2026-12-14T07:01:01Z");

    List<Run> runs = runs();
    assertEquals(1, runs.size(), "tried once");
    assertEquals(Run.State.FAILED, runs.get(0).state());
    assertEquals("The PDF could not be made: the browser stopped", runs.get(0).error());
    assertEquals(List.of(), finished(id));
    assertEquals(List.of(), sent);

    whileRendering = () -> {};
    checkAt("2026-12-21T07:00:01Z");
    assertEquals(1, finished(id).size(), "the next moment is made");
  }

  @Test
  void keepsNothingOfASavedReportThatWasRemovedWhileItWasMade() throws Exception {
    String id = save("Weekly", s -> {});
    whileRendering = () -> reports.delete("smartcity", id);

    checkAt("2026-12-14T07:00:01Z");

    assertEquals(1, rendered.size());
    assertEquals(List.of(), sent, "not emailed any more");
    assertEquals(List.of(), runs());
    assertFalse(Files.exists(folder.resolve("smartcity").resolve(id)));
  }

  @Test
  void emailsThePdfToAllTheRecipientsWithTheSubjectAndMessageFilledInAsTheDialogDoes()
      throws Exception {
    save(
        "Weekly grid report",
        s -> {
          s.putArray("recipients").add("ops@example.com").add("anna@example.com");
          s.put("subject", "{report}: {period}");
          s.put("message", "Hello,\n\nattached is the {report} for {period}, of {date}. {other}");
        });

    checkAt("2026-12-14T07:00:01Z");

    Email email = sent.get(0);
    assertEquals(List.of("ops@example.com", "anna@example.com"), email.to());
    assertEquals("Weekly grid report: 7 Dec \u2013 14 Dec 2026", email.subject());
    assertEquals(
        "Hello,\n\nattached is the Weekly grid report for 7 Dec \u2013 14 Dec 2026, of 14 Dec 2026."
            + " {other}",
        email.text(),
        "the days of the time frame and the date in Amsterdam; an unknown placeholder is left");
    Email.Attachment attachment = email.attachments().get(0);
    assertEquals("weekly-grid-report_2026-12-14.pdf", attachment.name(), "as the export names it");
    assertEquals("application/pdf", attachment.type());
    assertArrayEquals(PDF, attachment.content());
    assertEquals(1, email.attachments().size());
    assertEquals(Run.State.SENT, runs().get(0).state());
    assertNull(runs().get(0).error());
  }

  @Test
  void keepsTheReportWhenItsEmailFailsAndDoesNotSendItAgain() throws Exception {
    String id = save("Weekly", s -> {});
    mailer =
        email -> {
          throw new IOException("The email could not be sent: 535 Authentication failed");
        };
    schedules = scheduledReports();

    checkAt("2026-12-14T07:00:01Z");
    checkAt("2026-12-14T07:01:01Z");

    List<Run> runs = runs();
    assertEquals(1, runs.size(), "tried once");
    assertEquals(Run.State.MADE, runs.get(0).state());
    assertEquals("The email could not be sent: 535 Authentication failed", runs.get(0).error());
    assertEquals(runs.get(0).finishedId(), finished(id).get(0).id(), "the PDF is kept");
  }

  @Test
  void keepsTheReportWithoutEmailingItWhenEmailIsNotSetUp() throws Exception {
    String id = save("Weekly", s -> {});
    mailer = null;
    schedules = scheduledReports();

    checkAt("2026-12-14T07:00:01Z");

    Run run = runs().get(0);
    assertEquals(Run.State.MADE, run.state());
    assertNull(run.error());
    assertEquals(run.finishedId(), finished(id).get(0).id());
  }

  @Test
  void checksTheOtherSchedulesWhenOneCannotBeChecked() throws Exception {
    String broken = save("Broken", s -> {});
    save("Weekly", s -> {});
    // a rule that the service never saves, as in a file that was changed by hand
    Path file = folder.resolve("smartcity").resolve(broken + ".json");
    Files.writeString(file, Files.readString(file).replace("FREQ=WEEKLY;BYDAY=MO", "EVERY MONDAY"));

    checkAt("2026-12-14T07:00:01Z");

    assertEquals(
        List.of("smartcity 1100 Europe/Amsterdam service-token Weekly " + MONDAY), rendered);
  }
}
