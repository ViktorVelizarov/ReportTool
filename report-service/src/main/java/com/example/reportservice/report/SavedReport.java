package com.example.reportservice.report;

import com.fasterxml.jackson.databind.JsonNode;

/**
 * A report template, as it is kept in its file and given to the web interface. The service does not
 * look into the template or the instructions: they are what the interface made of them. The
 * schedule it checked when the report was saved (see {@link Schedule}).
 *
 * @param id the ID that the store gave the report when it was first saved
 * @param name the name the report is saved under, which no other report of its realm has
 * @param periodId the time frame of the report, which is relative (such as the last 30 days) and so
 *     is not a date
 * @param template the layout and the widgets, a {@code DashboardTemplate} of OpenRemote's Insights
 * @param instructions what the author told the AI about the report; null if the interface sent none
 * @param schedule when the report is made by itself, and how; null if it has no schedule
 * @param scheduledSince since when the schedule has the moments that it has, Unix milliseconds:
 *     when it was saved new, switched on, or with another event or time zone (see {@link
 *     Schedule#sameMomentsAs}). It makes no report for a moment before. Null without a schedule
 * @param createdAt when the report was first saved, Unix milliseconds
 * @param updatedAt when the report was last saved, Unix milliseconds
 */
record SavedReport(
    String id,
    String name,
    String periodId,
    JsonNode template,
    JsonNode instructions,
    Schedule schedule,
    Long scheduledSince,
    long createdAt,
    long updatedAt) {

  ReportSummary summary() {
    return new ReportSummary(id, name, updatedAt);
  }
}
