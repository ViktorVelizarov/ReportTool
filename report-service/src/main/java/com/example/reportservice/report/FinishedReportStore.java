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
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Keeps the finished reports: the PDFs that were made of the saved reports. Those of a saved report
 * are in a folder next to its file that is named after its ID, each as its PDF and a JSON file that
 * says what it is: {@code <root>/<realm>/<report id>/<id>.pdf} and {@code <id>.json}. The PDF is
 * written first and the JSON file last, each in one step, so a finished report is there, with all
 * of its PDF, once its JSON file is. They are kept until their saved report is removed.
 *
 * <p>The store does not check that the saved report is there: whoever keeps a PDF does. A failure
 * to read or write a file is an {@link UncheckedIOException}, which the router answers with 500.
 */
final class FinishedReportStore {

  private static final Logger LOG = LoggerFactory.getLogger(FinishedReportStore.class);
  private static final TypeReference<FinishedReport> FINISHED_REPORT = new TypeReference<>() {};
  private static final String JSON = ".json";
  private static final String PDF = ".pdf";
  private static final Comparator<FinishedReport> NEWEST_FIRST =
      Comparator.comparingLong(FinishedReport::createdAt)
          .reversed()
          .thenComparing(FinishedReport::id);

  private final Path root;

  /**
   * @param root the folder of the saved reports, which has a folder for each realm
   */
  FinishedReportStore(Path root) {
    this.root = root;
  }

  /** Keeps the PDF as a finished report of the saved report with the ID. */
  synchronized void keep(String realm, String reportId, FinishedReport report, byte[] pdf) {
    Path folder = folder(realm, reportId);
    try {
      StoredFiles.write(file(folder, report.id(), PDF), pdf);
      StoredFiles.write(file(folder, report.id(), JSON), Json.write(report));
    } catch (IOException e) {
      throw new UncheckedIOException("Cannot keep the PDF in " + folder + ": " + e, e);
    }
    LOG.info("Kept a PDF of the saved report {} of the realm {}", reportId, realm);
  }

  /**
   * The finished reports of the saved report, newest first. A file that is not a finished report is
   * skipped, so that one cannot hide the others.
   */
  synchronized List<FinishedReport> list(String realm, String reportId) {
    Path folder = folder(realm, reportId);
    List<FinishedReport> reports = new ArrayList<>();
    if (!Files.isDirectory(folder)) {
      return reports;
    }
    try (DirectoryStream<Path> files = Files.newDirectoryStream(folder, "*" + JSON)) {
      for (Path file : files) {
        try {
          reports.add(read(folder, file));
        } catch (UncheckedIOException e) {
          LOG.warn("Skipped a finished report that cannot be read: {}", e.getMessage());
        }
      }
    } catch (IOException e) {
      throw new UncheckedIOException("Cannot list the finished reports in " + folder, e);
    }
    reports.sort(NEWEST_FIRST);
    return reports;
  }

  synchronized Optional<FinishedReport> find(String realm, String reportId, String id) {
    Path folder = folder(realm, reportId);
    Path file = file(folder, id, JSON);
    return Files.isRegularFile(file) ? Optional.of(read(folder, file)) : Optional.empty();
  }

  /** The PDF of the finished report, which must be there. */
  synchronized byte[] pdf(String realm, String reportId, String id) {
    Path file = file(folder(realm, reportId), id, PDF);
    try {
      return Files.readAllBytes(file);
    } catch (IOException e) {
      throw new UncheckedIOException("Cannot read " + file + ": " + e, e);
    }
  }

  /**
   * Removes the finished reports of the saved report, with their folder. What cannot be removed is
   * logged and left, as the saved report that they belong to is gone already.
   */
  synchronized void deleteAll(String realm, String reportId) {
    Path folder = folder(realm, reportId);
    if (!Files.isDirectory(folder)) {
      return;
    }
    try {
      try (DirectoryStream<Path> files = Files.newDirectoryStream(folder)) {
        for (Path file : files) {
          Files.deleteIfExists(file);
        }
      }
      Files.deleteIfExists(folder);
      LOG.info(
          "Removed the finished reports of the saved report {} of the realm {}", reportId, realm);
    } catch (IOException e) {
      LOG.warn("Cannot remove all the finished reports in {}: {}", folder, e.toString());
    }
  }

  /**
   * The folder of the finished reports of a saved report. The realm and the ID are checked, because
   * they become part of a path.
   */
  private Path folder(String realm, String reportId) {
    if (!Ids.REALM.matcher(realm).matches()) {
      throw new IllegalArgumentException("invalid realm");
    }
    if (!ReportStore.ID.matcher(reportId).matches()) {
      throw new IllegalArgumentException("invalid report id");
    }
    return root.resolve(realm).resolve(reportId);
  }

  private static Path file(Path folder, String id, String extension) {
    if (!ReportStore.ID.matcher(id).matches()) {
      throw new IllegalArgumentException("invalid finished report id");
    }
    return folder.resolve(id + extension);
  }

  /**
   * The finished report in the file, which must be one: it has the ID that its file is named after,
   * which is an ID that the store gives, what the web interface needs, and its PDF next to it.
   */
  private static FinishedReport read(Path folder, Path file) {
    String name = file.getFileName().toString();
    String id = name.substring(0, name.length() - JSON.length());
    FinishedReport report;
    try {
      report = Json.convert(Json.read(Files.readAllBytes(file)), FINISHED_REPORT);
    } catch (IOException e) {
      throw new UncheckedIOException("Cannot read " + file + ": " + e, e);
    } catch (IllegalArgumentException e) {
      throw new UncheckedIOException(
          "Cannot read " + file + ": " + e.getMessage(), new IOException(e));
    }
    if (report == null
        || !ReportStore.ID.matcher(id).matches()
        || !id.equals(report.id())
        || report.name() == null
        || report.periodId() == null
        || report.shows() == null
        || !Files.isRegularFile(folder.resolve(id + PDF))) {
      throw new UncheckedIOException(
          "Cannot read " + file + ": it is not a finished report",
          new IOException("not a finished report"));
    }
    return report;
  }
}
