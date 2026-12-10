package com.example.reportservice.report;

import java.util.Map;
import java.util.Set;

/**
 * A finished report: a PDF that was made of a saved report and is kept with it, as it is kept in
 * its JSON file next to the PDF. What the web interface needs to name the PDF and to say what it
 * covers is in it; the text of the AI is not, as it is in the PDF.
 *
 * @param id the ID that the PDF got when it was kept
 * @param name the name that the report had when the PDF was made, which the PDF has as its title
 * @param periodId the time frame of the report, which ends at {@code asOf}
 * @param asOf the moment that the report was made for, Unix milliseconds
 * @param createdAt when the PDF was made, Unix milliseconds
 * @param createdBy the name of the user who had it made
 * @param shows the data in the PDF, which decides who may see it: the names of the attributes that
 *     it shows by the ID of their asset, and no names for an asset of which it shows only the name
 *     (see {@link ReportData#shownInPdf})
 */
record FinishedReport(
    String id,
    String name,
    String periodId,
    long asOf,
    long createdAt,
    String createdBy,
    Map<String, Set<String>> shows) {

  /** A finished report as the list of the finished reports shows it: without its data. */
  record Summary(
      String id, String name, String periodId, long asOf, long createdAt, String createdBy) {}

  Summary summary() {
    return new Summary(id, name, periodId, asOf, createdAt, createdBy);
  }
}
