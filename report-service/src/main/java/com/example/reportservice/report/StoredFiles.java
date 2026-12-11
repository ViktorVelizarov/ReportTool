package com.example.reportservice.report;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** How the stores write their files: in one step, so that a file is never half written. */
final class StoredFiles {

  private static final Logger LOG = LoggerFactory.getLogger(StoredFiles.class);

  private StoredFiles() {}

  /**
   * Writes the content to a file of its own in the folder of the file, which is made if it is not
   * there, and moves that over the file, which replaces it in one step.
   */
  static void write(Path file, byte[] content) throws IOException {
    Path temporary = null;
    try {
      Files.createDirectories(file.getParent());
      temporary = Files.createTempFile(file.getParent(), "report-", ".tmp");
      Files.write(temporary, content);
      Files.move(temporary, file, StandardCopyOption.ATOMIC_MOVE);
    } finally {
      removeQuietly(temporary);
    }
  }

  /** Removes the file if it is there, and logs it when it cannot. */
  static void removeQuietly(Path file) {
    if (file == null) {
      return;
    }
    try {
      Files.deleteIfExists(file);
    } catch (IOException e) {
      LOG.warn("Cannot remove {}: {}", file, e.toString());
    }
  }
}
