package com.example.reportservice.report;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.example.reportservice.json.Json;
import com.example.reportservice.web.ApiException;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.function.Consumer;
import java.util.function.LongSupplier;
import java.util.stream.Stream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class ReportStoreTest {

  /**
   * "Zurich - water report" with an umlaut, a dash and Japanese characters; the sources of the
   * service are ASCII.
   */
  private static final String UNICODE_NAME = "Z\u00fcrich \u2013 \u6c34\u306e\u5831\u544a";

  /** A clock that tells the time it was set to. */
  private static final class TestClock extends Clock {
    private volatile long millis = 1_000;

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
      return Instant.ofEpochMilli(millis);
    }
  }

  @TempDir Path folder;

  private final TestClock clock = new TestClock();
  private Path root;
  private ReportStore store;

  @BeforeEach
  void setUp() throws IOException {
    root = folder.resolve("reports");
    store = new ReportStore(root, clock);
  }

  private static ReportDraft draft(String name) throws IOException {
    return draft(name, "last7");
  }

  private static ReportDraft draft(String name, String periodId) throws IOException {
    String body =
        """
                {"name":"%s","periodId":"%s","template":{"id":"t","widgets":[{"id":"w1"}]},
                 "instructions":{"subject":"The irrigation","focus":"Low tanks"},"schedule":null}"""
            .formatted(name, periodId);
    return ReportDraft.of(Json.read(body.getBytes(StandardCharsets.UTF_8)));
  }

  /** A report with a schedule of every Monday at 08:00 in Amsterdam, which is changed first. */
  private static ReportDraft scheduled(Consumer<ObjectNode> change) throws IOException {
    ObjectNode body =
        (ObjectNode)
            Json.read(
                """
                {"name":"Weekly","periodId":"last7","template":{"widgets":[]},
                 "schedule":{"enabled":true,
                  "event":{"start":1797231600000,"end":1797235200000,"recurrence":"FREQ=WEEKLY;BYDAY=MO"},
                  "timeZone":"Europe/Amsterdam","width":1280,"aiText":false,"admin":"",
                  "recipients":["ops@example.com"],"subject":"{report}","message":""}}"""
                    .getBytes(StandardCharsets.UTF_8));
    change.accept((ObjectNode) body.get("schedule"));
    return ReportDraft.of(body);
  }

  private static List<String> names(List<SavedReport> reports) {
    return reports.stream().map(SavedReport::name).toList();
  }

  @Test
  void makesItsFolderAndKeepsEachReportInAFileOfItsOwn() throws Exception {
    assertTrue(Files.isDirectory(root));

    ReportSummary saved = store.create("manufacturer", draft("Weekly"));

    assertTrue(ReportStore.ID.matcher(saved.id()).matches(), saved.id());
    assertEquals("Weekly", saved.name());
    assertEquals(1_000, saved.updatedAt());
    Path file = root.resolve("manufacturer").resolve(saved.id() + ".json");
    assertTrue(Files.isRegularFile(file));
    assertTrue(Json.read(Files.readAllBytes(file)).get("schedule").isNull());
  }

  @Test
  void givesBackEverythingThatWasSaved() throws Exception {
    ReportSummary saved = store.create("manufacturer", draft("Weekly", "last30"));

    SavedReport report = store.find("manufacturer", saved.id()).orElseThrow();

    assertEquals(saved.id(), report.id());
    assertEquals("Weekly", report.name());
    assertEquals("last30", report.periodId());
    assertEquals("w1", report.template().get("widgets").get(0).get("id").asText());
    assertEquals("Low tanks", report.instructions().get("focus").asText());
    assertEquals(1_000, report.createdAt());
    assertEquals(1_000, report.updatedAt());
  }

  @Test
  void failsToStartWhenItsFolderCannotBeMade() throws Exception {
    Path file = Files.writeString(folder.resolve("a-file"), "not a folder");

    IOException e = assertThrows(IOException.class, () -> new ReportStore(file, clock));

    assertTrue(e.getMessage().contains("for the report templates"), e.getMessage());
  }

  @Test
  void listsTheReportsOfARealmByNameWhateverTheCase() throws Exception {
    store.create("manufacturer", draft("beta"));
    store.create("manufacturer", draft("Alpha"));
    store.create("manufacturer", draft("Charlie"));

    assertEquals(List.of("Alpha", "beta", "Charlie"), names(store.list("manufacturer")));
  }

  @Test
  void keepsTheReportsOfEachRealmApart() throws Exception {
    ReportSummary weekly = store.create("manufacturer", draft("Weekly"));
    store.create("smartcity", draft("Weekly"));
    store.create("smartcity", draft("Monthly"));

    assertEquals(List.of("Weekly"), names(store.list("manufacturer")));
    assertEquals(List.of("Monthly", "Weekly"), names(store.list("smartcity")));
    assertEquals(List.of(), store.list("building"));
    assertTrue(store.find("smartcity", weekly.id()).isEmpty());
  }

  @Test
  void saysThatThereIsNoSuchReportInsteadOfFailing() throws Exception {
    assertTrue(store.find("manufacturer", UUID.randomUUID().toString()).isEmpty());

    ApiException e =
        assertThrows(
            ApiException.class,
            () -> store.update("manufacturer", UUID.randomUUID().toString(), draft("Weekly")));

    assertEquals(404, e.status());
    assertEquals(List.of(), store.list("manufacturer"));
  }

  @Test
  void removesAReportAndOnlyThatReport() throws Exception {
    ReportSummary weekly = store.create("manufacturer", draft("Weekly"));
    ReportSummary monthly = store.create("manufacturer", draft("Monthly"));
    store.create("smartcity", draft("Weekly"));

    store.delete("manufacturer", weekly.id());

    assertEquals(List.of("Monthly"), names(store.list("manufacturer")));
    assertEquals(List.of("Weekly"), names(store.list("smartcity")));
    assertTrue(store.find("manufacturer", weekly.id()).isEmpty());
    assertTrue(store.find("manufacturer", monthly.id()).isPresent());
    assertFalse(Files.exists(root.resolve("manufacturer").resolve(weekly.id() + ".json")));
    try (Stream<Path> files = Files.list(root.resolve("manufacturer"))) {
      assertEquals(1, files.count(), "no file is left over");
    }
  }

  @Test
  void freesTheNameOfARemovedReport() throws Exception {
    ReportSummary weekly = store.create("manufacturer", draft("Weekly"));
    store.delete("manufacturer", weekly.id());

    ReportSummary again = store.create("manufacturer", draft("WEEKLY"));

    assertNotEquals(weekly.id(), again.id(), "it is another report");
    assertEquals(List.of("WEEKLY"), names(store.list("manufacturer")));
  }

  @Test
  void saysThatThereIsNoSuchReportToRemoveWhenItIsInAnotherRealmOrGone() throws Exception {
    ReportSummary weekly = store.create("manufacturer", draft("Weekly"));

    ApiException otherRealm =
        assertThrows(ApiException.class, () -> store.delete("smartcity", weekly.id()));
    assertEquals(404, otherRealm.status());
    assertEquals(
        1, store.list("manufacturer").size(), "the report of the other realm was not removed");

    store.delete("manufacturer", weekly.id());
    ApiException gone =
        assertThrows(ApiException.class, () -> store.delete("manufacturer", weekly.id()));
    ApiException unknown =
        assertThrows(
            ApiException.class, () -> store.delete("manufacturer", UUID.randomUUID().toString()));

    assertEquals(404, gone.status());
    assertEquals("report template not found", gone.getMessage());
    assertEquals(404, unknown.status());
  }

  @Test
  void removesAFileThatCannotBeReadAsAReportButNothingThatIsNotAFile() throws Exception {
    Path realm = Files.createDirectories(root.resolve("manufacturer"));
    String damaged = UUID.randomUUID().toString();
    Files.writeString(realm.resolve(damaged + ".json"), "{ this is not JSON");
    String folderId = UUID.randomUUID().toString();
    Path folderLikeAReport = Files.createDirectories(realm.resolve(folderId + ".json"));
    Files.writeString(folderLikeAReport.resolve("notes.txt"), "kept");

    store.delete("manufacturer", damaged);
    ApiException notAFile =
        assertThrows(ApiException.class, () -> store.delete("manufacturer", folderId));

    assertFalse(Files.exists(realm.resolve(damaged + ".json")));
    assertEquals(404, notAFile.status());
    assertTrue(Files.exists(folderLikeAReport.resolve("notes.txt")));
  }

  @Test
  void savesAReportAgainWhereItIsEvenWhenItsNameChanges() throws Exception {
    ReportSummary saved = store.create("manufacturer", draft("Weekly", "last7"));
    clock.millis = 5_000;

    ReportSummary updated = store.update("manufacturer", saved.id(), draft("Monthly", "last30"));

    assertEquals(saved.id(), updated.id());
    assertEquals("Monthly", updated.name());
    assertEquals(5_000, updated.updatedAt());
    assertEquals(List.of("Monthly"), names(store.list("manufacturer")));
    SavedReport report = store.find("manufacturer", saved.id()).orElseThrow();
    assertEquals("last30", report.periodId());
    assertEquals(1_000, report.createdAt(), "it was first saved when it was first saved");
    assertEquals(5_000, report.updatedAt());
    try (Stream<Path> files = Files.list(root.resolve("manufacturer"))) {
      assertEquals(1, files.count(), "no file is left over");
    }
  }

  @Test
  void letsAReportKeepItsNameWhenItIsSavedAgain() throws Exception {
    ReportSummary saved = store.create("manufacturer", draft("Weekly"));

    ReportSummary updated = store.update("manufacturer", saved.id(), draft("WEEKLY", "last30"));

    assertEquals("WEEKLY", updated.name());
    assertEquals(1, store.list("manufacturer").size());
  }

  @Test
  void refusesANameThatAnotherReportOfTheRealmHas() throws Exception {
    store.create("manufacturer", draft("Weekly"));
    ReportSummary monthly = store.create("manufacturer", draft("Monthly"));

    ApiException added =
        assertThrows(ApiException.class, () -> store.create("manufacturer", draft(" weekly ")));
    ApiException renamed =
        assertThrows(
            ApiException.class, () -> store.update("manufacturer", monthly.id(), draft("WEEKLY")));

    assertEquals(409, added.status());
    assertEquals(409, renamed.status());
    assertEquals(List.of("Monthly", "Weekly"), names(store.list("manufacturer")));
    store.create("smartcity", draft("Weekly")); // another realm has its own names
  }

  @Test
  void savesOneOfManyReportsThatAreSavedUnderTheSameNameAtOnce() throws Exception {
    int callers = 12;
    CountDownLatch start = new CountDownLatch(1);
    ExecutorService pool = Executors.newFixedThreadPool(callers);
    try {
      List<Future<Boolean>> results = new ArrayList<>();
      for (int i = 0; i < callers; i++) {
        results.add(
            pool.submit(
                () -> {
                  start.await();
                  try {
                    store.create("manufacturer", draft("Weekly"));
                    return true;
                  } catch (ApiException e) {
                    assertEquals(409, e.status());
                    return false;
                  }
                }));
      }
      start.countDown();
      int saved = 0;
      for (Future<Boolean> result : results) {
        saved += result.get() ? 1 : 0;
      }
      assertEquals(1, saved);
    } finally {
      pool.shutdownNow();
    }
    assertEquals(List.of("Weekly"), names(store.list("manufacturer")));
  }

  @Test
  void skipsFilesThatAreNotSavedReportsSoTheyCannotHideTheOthers() throws Exception {
    ReportSummary saved = store.create("manufacturer", draft("Weekly"));
    Path realm = root.resolve("manufacturer");
    String broken = UUID.randomUUID().toString();
    Files.writeString(realm.resolve(broken + ".json"), "{ this is not JSON");
    Files.writeString(realm.resolve(UUID.randomUUID() + ".json"), "null");
    Files.writeString(realm.resolve(UUID.randomUUID() + ".json"), "{}");
    Files.writeString(realm.resolve(UUID.randomUUID() + ".json"), "[]");
    String copy =
        "{\"id\":\""
            + saved.id()
            + "\",\"name\":\"Copy\"}"; // in a file that is named after another ID
    Files.writeString(realm.resolve(UUID.randomUUID() + ".json"), copy);
    Files.writeString(realm.resolve("notes.json"), "{\"id\":\"notes\",\"name\":\"Notes\"}");
    Files.writeString(realm.resolve("readme.txt"), "hello");

    assertEquals(List.of("Weekly"), names(store.list("manufacturer")));
    assertThrows(UncheckedIOException.class, () -> store.find("manufacturer", broken));
  }

  @Test
  void refusesARealmOrAnIdThatCouldLeaveItsFolder() {
    for (String realm : List.of("..", "a/b", "a\\b", "", "a b", "../manufacturer")) {
      assertThrows(IllegalArgumentException.class, () -> store.list(realm), realm);
      String id = UUID.randomUUID().toString();
      assertThrows(IllegalArgumentException.class, () -> store.delete(realm, id), realm);
    }
    for (String id : List.of("..", "../x", "x", "", UUID.randomUUID().toString().toUpperCase())) {
      assertThrows(IllegalArgumentException.class, () -> store.find("manufacturer", id), id);
      assertThrows(IllegalArgumentException.class, () -> store.delete("manufacturer", id), id);
    }
    assertFalse(Files.exists(folder.resolve("x")));
  }

  @Test
  void keepsNamesInAnyScriptAsTheyAre() throws Exception {
    ReportSummary saved = store.create("manufacturer", draft(UNICODE_NAME));

    assertEquals(UNICODE_NAME, store.find("manufacturer", saved.id()).orElseThrow().name());
    assertTrue(
        Files.readString(root.resolve("manufacturer").resolve(saved.id() + ".json"))
            .contains(UNICODE_NAME),
        "the file is UTF-8");
  }

  @Test
  void listsTheRealmsThatHaveAFolder() throws Exception {
    assertEquals(List.of(), store.realms());
    store.create("smartcity", draft("Weekly"));
    store.create("manufacturer", draft("Weekly"));
    Files.createDirectories(root.resolve("not a realm"));
    Files.writeString(root.resolve("building"), "a file, not a folder");

    assertEquals(List.of("manufacturer", "smartcity"), store.realms().stream().sorted().toList());
  }

  @Test
  void notesSinceWhenTheScheduleOfAReportHasItsMoments() throws Exception {
    String id = store.create("manufacturer", scheduled(s -> {})).id();
    String plain = store.create("manufacturer", draft("Plain")).id();
    LongSupplier since = () -> store.find("manufacturer", id).orElseThrow().scheduledSince();

    assertEquals(1_000, since.getAsLong(), "a new schedule: from when it was saved");
    assertNull(store.find("manufacturer", plain).orElseThrow().scheduledSince());

    clock.millis = 2_000;
    store.update(
        "manufacturer", id, scheduled(s -> s.putArray("recipients").add("other@example.com")));
    assertEquals(1_000, since.getAsLong(), "to whom it is sent does not move its moments");

    clock.millis = 3_000;
    store.update("manufacturer", id, scheduled(s -> s.put("timeZone", "Europe/London")));
    assertEquals(3_000, since.getAsLong(), "another time zone");

    clock.millis = 4_000;
    store.update("manufacturer", id, scheduled(s -> s.put("enabled", false)));
    clock.millis = 5_000;
    store.update("manufacturer", id, scheduled(s -> s.put("timeZone", "Europe/London")));
    assertEquals(5_000, since.getAsLong(), "switched on again: not for the moments while paused");

    clock.millis = 6_000;
    store.update("manufacturer", id, draft("Weekly"));
    assertNull(store.find("manufacturer", id).orElseThrow().scheduledSince(), "no schedule");
  }
}
