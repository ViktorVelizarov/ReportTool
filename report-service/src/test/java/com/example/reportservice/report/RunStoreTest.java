package com.example.reportservice.report;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class RunStoreTest {

  private static final String REPORT = UUID.randomUUID().toString();
  private static final String OTHER = UUID.randomUUID().toString();

  @TempDir Path folder;

  private static Run run(String reportId, long at, Run.State state) {
    return new Run(
        UUID.randomUUID().toString(),
        reportId,
        at,
        "last7",
        false,
        state,
        at + 5,
        null,
        null,
        null,
        null,
        null,
        null);
  }

  @Test
  void keepsEachRunInAFileOfItsOwnAndKnowsTheLastMomentOfEachReport() throws Exception {
    RunStore store = new RunStore(folder);
    Run made = run(REPORT, 300, Run.State.MADE);
    store.keep("smartcity", run(REPORT, 100, Run.State.FAILED));
    store.keep("smartcity", made);
    store.keep("smartcity", run(OTHER, 200, Run.State.WAITING));

    assertEquals(Map.of(REPORT, 300L, OTHER, 200L), store.lastRuns("smartcity"));
    assertEquals(Map.of(), store.lastRuns("manufacturer"));
    String file =
        Files.readString(folder.resolve("smartcity").resolve("runs").resolve(made.id() + ".json"));
    assertTrue(file.contains("\"state\":\"made\""), file);
  }

  @Test
  void findsARunOfTheRealmByItsId() {
    RunStore store = new RunStore(folder);
    Run waiting = run(REPORT, 100, Run.State.WAITING);
    store.keep("smartcity", waiting);
    Run sent = waiting.with(Run.State.SENT, UUID.randomUUID().toString(), null, "admin");
    store.keep("smartcity", sent);

    assertEquals(Optional.of(sent), store.find("smartcity", waiting.id()), "the run as kept last");
    assertEquals(Optional.empty(), store.find("manufacturer", waiting.id()), "another realm");
    assertEquals(Optional.empty(), store.find("smartcity", UUID.randomUUID().toString()));
    assertEquals(Optional.empty(), store.find("smartcity", "../" + waiting.id()));
  }

  @Test
  void removesTheRunsOfASavedReportAndNoOthers() {
    RunStore store = new RunStore(folder);
    store.keep("smartcity", run(REPORT, 100, Run.State.MADE));
    store.keep("smartcity", run(REPORT, 200, Run.State.MADE));
    store.keep("smartcity", run(OTHER, 300, Run.State.MADE));

    store.deleteAll("smartcity", REPORT);

    assertEquals(Map.of(OTHER, 300L), store.lastRuns("smartcity"));
  }

  @Test
  void skipsFilesThatAreNotRunsSoTheyCannotHideTheOthers() throws Exception {
    RunStore store = new RunStore(folder);
    store.keep("smartcity", run(REPORT, 100, Run.State.MADE));
    Path runs = folder.resolve("smartcity").resolve("runs");
    Files.writeString(runs.resolve(UUID.randomUUID() + ".json"), "not JSON");
    Files.writeString(
        runs.resolve(UUID.randomUUID() + ".json"), "{\"reportId\":\"" + OTHER + "\"}");
    Files.writeString(runs.resolve("notes.txt"), "not a run");

    assertEquals(Map.of(REPORT, 100L), store.lastRuns("smartcity"));
  }

  @Test
  void refusesARealmOrAnIdThatCouldLeaveItsFolder() {
    RunStore store = new RunStore(folder);
    for (String realm : List.of("..", "a/b", "", "../manufacturer")) {
      assertThrows(IllegalArgumentException.class, () -> store.lastRuns(realm), realm);
    }
    Run outside =
        new Run(
            "../x",
            REPORT,
            1,
            "last7",
            false,
            Run.State.MADE,
            1,
            null,
            null,
            null,
            null,
            null,
            null);
    assertThrows(IllegalArgumentException.class, () -> store.keep("smartcity", outside));
  }
}
