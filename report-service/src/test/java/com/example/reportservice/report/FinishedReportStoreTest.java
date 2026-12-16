package com.example.reportservice.report;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.example.reportservice.json.Json;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Stream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class FinishedReportStoreTest {

  private static final String REPORT = UUID.randomUUID().toString();

  @TempDir Path folder;

  private FinishedReportStore store;

  @BeforeEach
  void setUp() {
    store = new FinishedReportStore(folder);
  }

  private static FinishedReport made(long createdAt) {
    return new FinishedReport(
        UUID.randomUUID().toString(),
        "Weekly",
        "last7",
        500,
        createdAt,
        "admin",
        null,
        Map.of(
            "5gONhfos3F5M9v8JcZSUoF", Set.of("temperature"), "2bMjSx0iy1usC9KKhT24h9", Set.of()));
  }

  private static byte[] pdf(String text) {
    return ("%PDF-1.7 " + text).getBytes(StandardCharsets.US_ASCII);
  }

  @Test
  void keepsEachPdfNextToWhatItIsAndListsThemNewestFirst() throws Exception {
    FinishedReport older = made(1_000);
    FinishedReport newer = made(2_000);

    store.keep("smartcity", REPORT, older, pdf("older"));
    store.keep("smartcity", REPORT, newer, pdf("newer"));

    assertEquals(List.of(newer, older), store.list("smartcity", REPORT));
    assertEquals(Optional.of(older), store.find("smartcity", REPORT, older.id()));
    assertArrayEquals(pdf("older"), store.pdf("smartcity", REPORT, older.id()));
    Path kept = folder.resolve("smartcity").resolve(REPORT);
    try (Stream<Path> files = Files.list(kept)) {
      assertEquals(
          Set.of(
              older.id() + ".pdf", older.id() + ".json", newer.id() + ".pdf", newer.id() + ".json"),
          Set.copyOf(files.map(file -> file.getFileName().toString()).toList()),
          "a PDF and what it is, and no file that was only written on the way");
    }
  }

  @Test
  void hasNothingForASavedReportWithoutPdfsAndMakesNoFolderForIt() {
    assertEquals(List.of(), store.list("smartcity", REPORT));
    assertEquals(Optional.empty(), store.find("smartcity", REPORT, UUID.randomUUID().toString()));
    store.deleteAll("smartcity", REPORT);

    assertFalse(Files.exists(folder.resolve("smartcity")));
  }

  @Test
  void keepsThePdfsOfEachSavedReportAndRealmApart() {
    String other = UUID.randomUUID().toString();
    FinishedReport city = made(1_000);
    FinishedReport otherReport = made(1_000);
    FinishedReport manufacturer = made(1_000);

    store.keep("smartcity", REPORT, city, pdf("city"));
    store.keep("smartcity", other, otherReport, pdf("other"));
    store.keep("manufacturer", REPORT, manufacturer, pdf("manufacturer"));

    assertEquals(List.of(city), store.list("smartcity", REPORT));
    assertEquals(List.of(otherReport), store.list("smartcity", other));
    assertEquals(List.of(manufacturer), store.list("manufacturer", REPORT));
    assertEquals(Optional.empty(), store.find("smartcity", other, city.id()));
  }

  @Test
  void removesAllThePdfsOfASavedReportAndOnlyThose() {
    String other = UUID.randomUUID().toString();
    store.keep("smartcity", REPORT, made(1_000), pdf("one"));
    store.keep("smartcity", REPORT, made(2_000), pdf("two"));
    FinishedReport kept = made(1_000);
    store.keep("smartcity", other, kept, pdf("other"));

    store.deleteAll("smartcity", REPORT);

    assertFalse(Files.exists(folder.resolve("smartcity").resolve(REPORT)));
    assertEquals(List.of(), store.list("smartcity", REPORT));
    assertEquals(List.of(kept), store.list("smartcity", other));
  }

  @Test
  void skipsFilesThatAreNotFinishedReportsSoTheyCannotHideTheOthers() throws Exception {
    FinishedReport good = made(1_000);
    store.keep("smartcity", REPORT, good, pdf("good"));
    Path kept = folder.resolve("smartcity").resolve(REPORT);
    FinishedReport withoutPdf = made(2_000);
    Files.write(kept.resolve(withoutPdf.id() + ".json"), Json.write(withoutPdf));
    String broken = UUID.randomUUID().toString();
    Files.writeString(kept.resolve(broken + ".json"), "{not json");
    Files.write(kept.resolve(broken + ".pdf"), pdf("broken"));
    String other = UUID.randomUUID().toString();
    Files.write(kept.resolve(other + ".json"), Json.write(made(3_000)));
    Files.write(kept.resolve(other + ".pdf"), pdf("named after another ID"));
    Files.writeString(kept.resolve("notes.json"), "{}");

    assertEquals(List.of(good), store.list("smartcity", REPORT));
  }

  @Test
  void refusesARealmOrAnIdThatCouldLeaveItsFolder() {
    FinishedReport report = made(1_000);
    String id = report.id();

    assertThrows(IllegalArgumentException.class, () -> store.list("..", REPORT));
    assertThrows(IllegalArgumentException.class, () -> store.list("a/b", REPORT));
    assertThrows(IllegalArgumentException.class, () -> store.list("smartcity", "../" + REPORT));
    assertThrows(IllegalArgumentException.class, () -> store.find("smartcity", REPORT, "../x"));
    assertThrows(IllegalArgumentException.class, () -> store.pdf("smartcity", REPORT, ".." + id));
    assertThrows(
        IllegalArgumentException.class,
        () ->
            store.keep(
                "smartcity",
                REPORT,
                new FinishedReport("../" + id, "A", "last7", 1, 1, "admin", null, report.shows()),
                pdf("x")));
    assertTrue(store.list("smartcity", REPORT).isEmpty());
  }

  @Test
  void failsWhenAPdfCannotBeKept() throws Exception {
    Files.writeString(
        folder.resolve("smartcity"), "a file where the folder of the realm should be");

    assertThrows(
        UncheckedIOException.class, () -> store.keep("smartcity", REPORT, made(1_000), pdf("x")));
  }
}
