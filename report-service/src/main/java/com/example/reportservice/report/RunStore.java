package com.example.reportservice.report;

import com.example.reportservice.json.Json;
import com.example.reportservice.openremote.Ids;
import com.fasterxml.jackson.core.type.TypeReference;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Keeps the runs of the schedules as JSON files, one for each run, in a folder for the runs of each
 * realm: {@code <root>/<realm>/runs/<id>.json}. A run is written in one step, as the report
 * templates are, and kept until its report template is removed.
 *
 * <p>A failure to read or write a file is an {@link UncheckedIOException}.
 */
final class RunStore {

  private static final Logger LOG = LoggerFactory.getLogger(RunStore.class);
  private static final TypeReference<Run> RUN = new TypeReference<>() {};
  private static final String FOLDER = "runs";
  private static final String JSON = ".json";

  private final Path root;

  /**
   * @param root the folder of the report templates, which has a folder for each realm
   */
  RunStore(Path root) {
    this.root = root;
  }

  synchronized void keep(String realm, Run run) {
    Path file = file(realm, run.id());
    try {
      StoredFiles.write(file, Json.write(run));
    } catch (IOException e) {
      throw new UncheckedIOException("Cannot keep the run in " + file.getParent() + ": " + e, e);
    }
  }

  /**
   * Keeps the run only when the run of its ID still waits, so that a run that was sent meanwhile is
   * not put back.
   */
  synchronized void keepIfWaiting(String realm, Run run) {
    if (find(realm, run.id()).filter(kept -> kept.state() == Run.State.WAITING).isPresent()) {
      keep(realm, run);
    }
  }

  /**
   * The run of the realm with the ID; empty when there is none, also for an ID that the scheduler
   * does not give.
   */
  synchronized Optional<Run> find(String realm, String id) {
    if (!ReportStore.ID.matcher(id).matches()) {
      return Optional.empty();
    }
    Path file = file(realm, id);
    return Files.isRegularFile(file) ? Optional.of(read(file)) : Optional.empty();
  }

  /** The runs of the realm, in no particular order. */
  synchronized List<Run> list(String realm) {
    return readAll(realm);
  }

  /** The moment of the last run of each report template of the realm, by the ID of the report. */
  synchronized Map<String, Long> lastRuns(String realm) {
    Map<String, Long> last = new HashMap<>();
    for (Run run : readAll(realm)) {
      last.merge(run.reportId(), run.at(), Math::max);
    }
    return last;
  }

  /** Removes the runs of the report template. What cannot be removed is logged and left. */
  synchronized void deleteAll(String realm, String reportId) {
    for (Run run : readAll(realm)) {
      if (run.reportId().equals(reportId)) {
        StoredFiles.removeQuietly(file(realm, run.id()));
      }
    }
  }

  /**
   * The folder of the runs of a realm. A realm name is checked, because it becomes part of a path.
   */
  private Path folder(String realm) {
    if (!Ids.REALM.matcher(realm).matches()) {
      throw new IllegalArgumentException("invalid realm");
    }
    return root.resolve(realm).resolve(FOLDER);
  }

  private Path file(String realm, String id) {
    if (!ReportStore.ID.matcher(id).matches()) {
      throw new IllegalArgumentException("invalid run id");
    }
    return folder(realm).resolve(id + JSON);
  }

  /**
   * The runs of the realm. A file that is not a run is skipped, so that one cannot hide the others.
   */
  private List<Run> readAll(String realm) {
    Path folder = folder(realm);
    List<Run> runs = new ArrayList<>();
    if (!Files.isDirectory(folder)) {
      return runs;
    }
    try (DirectoryStream<Path> files = Files.newDirectoryStream(folder, "*" + JSON)) {
      for (Path file : files) {
        try {
          runs.add(read(file));
        } catch (UncheckedIOException e) {
          LOG.warn("Skipped a run that cannot be read: {}", e.getMessage());
        }
      }
    } catch (IOException e) {
      throw new UncheckedIOException("Cannot list the runs in " + folder, e);
    }
    return runs;
  }

  /**
   * The run in the file, which must be one: it has the ID that its file is named after, which is an
   * ID that the scheduler gives, and the report template that it is a run of.
   */
  private static Run read(Path file) {
    String name = file.getFileName().toString();
    String id = name.substring(0, name.length() - JSON.length());
    Run run;
    try {
      run = Json.convert(Json.read(Files.readAllBytes(file)), RUN);
    } catch (IOException e) {
      throw new UncheckedIOException("Cannot read " + file + ": " + e, e);
    } catch (IllegalArgumentException e) {
      throw new UncheckedIOException(
          "Cannot read " + file + ": " + e.getMessage(), new IOException(e));
    }
    if (run == null
        || !ReportStore.ID.matcher(id).matches()
        || !id.equals(run.id())
        || run.reportId() == null
        || run.state() == null) {
      throw new UncheckedIOException(
          "Cannot read " + file + ": it is not a run", new IOException("not a run"));
    }
    return run;
  }
}
