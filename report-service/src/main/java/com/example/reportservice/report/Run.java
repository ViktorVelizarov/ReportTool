package com.example.reportservice.report;

import com.example.reportservice.ai.ReportText;
import com.fasterxml.jackson.annotation.JsonProperty;

/**
 * A run of the schedule of a report template: what the schedule did at one of its moments. It is
 * kept in a JSON file of its own ({@link RunStore}), also when it failed, so that no moment is made
 * twice.
 *
 * @param id the ID that the run got when it was made
 * @param reportId the ID of the report template whose schedule it is
 * @param at the moment of the schedule, which the report is made for, Unix milliseconds
 * @param periodId the time frame that the report had then
 * @param aiText whether the AI writes the text of the report, which the report admin checks first
 * @param state how far the run got
 * @param createdAt when the run was made, Unix milliseconds
 * @param finishedId the ID of the saved report that the run made; null when it made none
 * @param error why the run failed, why its PDF was not emailed, or, while it waits, why the report
 *     admin could not be emailed; null when nothing went wrong
 * @param approvedBy the user who approved the AI text of the report and had it sent; null for a
 *     report without AI text, and while it waits
 * @param text the text that the AI wrote for the report when the run was made, for the report admin
 *     to check; null when it could not be written then, and once the report is made
 * @param writtenFor when the report template was last saved before the text was written ({@link
 *     SavedReport#updatedAt}), as the text is about the report as it was then; null without text
 * @param remindedAt when the report admin was last reminded to check the text, Unix milliseconds;
 *     null before the first reminder
 */
record Run(
    String id,
    String reportId,
    long at,
    String periodId,
    boolean aiText,
    State state,
    long createdAt,
    String finishedId,
    String error,
    String approvedBy,
    ReportText text,
    Long writtenFor,
    Long remindedAt) {

  /**
   * The run in another state, with what it has then. Only a run that waits keeps its text: the
   * report that is made has the text that was approved.
   */
  Run with(State state, String finishedId, String error, String approvedBy) {
    boolean waiting = state == State.WAITING;
    return new Run(
        id,
        reportId,
        at,
        periodId,
        aiText,
        state,
        createdAt,
        finishedId,
        error,
        approvedBy,
        waiting ? text : null,
        waiting ? writtenFor : null,
        remindedAt);
  }

  /**
   * The run after its report admin was reminded to check its text at the moment: why that email
   * failed is its error, and null when it was sent.
   */
  Run reminded(long at, String error) {
    return new Run(
        id,
        reportId,
        this.at,
        periodId,
        aiText,
        state,
        createdAt,
        finishedId,
        error,
        approvedBy,
        text,
        writtenFor,
        at);
  }

  /**
   * When the report admin was last emailed about the run: reminded, or else asked when it was made.
   */
  long lastAskedAt() {
    return remindedAt != null ? remindedAt : createdAt;
  }

  /** How far a run got. */
  enum State {
    /**
     * The report has AI text, which someone who may change the reports checks first: the report
     * admin got an email that asks for it, and a reminder each day after that, and the web
     * interface lists the run as one that waits for approval. Nothing is made or sent until then
     * ({@link ScheduledReports#send}).
     */
    @JsonProperty("waiting")
    WAITING,

    /**
     * The PDF is made and kept as a saved report of the report template, but not emailed: email is
     * not set up, or the email failed, which the error says. It is not tried again.
     */
    @JsonProperty("made")
    MADE,

    /** The PDF is made, kept as a saved report and emailed to the recipients. */
    @JsonProperty("sent")
    SENT,

    /** No PDF could be made: the error says why. The run is not tried again. */
    @JsonProperty("failed")
    FAILED
  }
}
