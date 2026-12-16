/**
 * The report templates of the realm of the report, which the report service keeps: the list of them, and the calls to
 * open one, to save a new one, to save an old one again and to remove one. A report is saved with its name, its time
 * frame, its template, the answers and switches for the AI and its schedule. The time frame is relative (the last 30
 * days, say), not two dates, so a report that is opened later is made for the days before that day.
 *
 * The service also keeps the PDFs that were made of a report template, its saved reports, which are listed here and
 * read as files. A saved report is not opened on the page: it is the PDF, made for the moment it was made for.
 */

import { instructionsOf } from "../model/instructions.js";
import { PERIODS } from "../model/periods.js";
import { ReportContext } from "./report-context.js";
import { ServiceClient } from "./service-client.js";

const realm = () => ({ realm: ReportContext.realm });

const isObject = (value) => typeof value === "object" && value !== null && !Array.isArray(value);

/**
 * The report template as the page uses it: what the service gave, with what a report that was saved by another version
 * of the page may lack filled in. A report that the page cannot show, for example one in a time frame it does not
 * know, is an error.
 */
function savedReport(json) {
  const showable =
    typeof json?.id === "string" &&
    typeof json.name === "string" &&
    PERIODS.some((period) => period.id === json.periodId) &&
    Array.isArray(json.template?.widgets);
  if (!showable) throw new Error("The report template is not valid");
  return {
    id: json.id,
    name: json.name,
    periodId: json.periodId,
    template: json.template,
    instructions: instructionsOf(json.instructions),
    schedule: isObject(json.schedule) ? json.schedule : null,
    updatedAt: json.updatedAt,
  };
}

export const SavedReports = {
  /** The report templates of the realm by name, each as { id, name, updatedAt }. */
  list: () => ServiceClient.getJson("/reports", realm()),

  /**
   * The report template with the id: { id, name, periodId, template, instructions, schedule, updatedAt }, with when it
   * was last saved.
   */
  async open(id) {
    return savedReport(await ServiceClient.getJson(`/reports/${encodeURIComponent(id)}`, realm()));
  },

  /** Saves the report (see reportOf in state.js) as a new one; gives its { id, name, updatedAt }. */
  add: (report) => ServiceClient.sendJson("POST", "/reports", report, realm()),

  /** Saves the report over the report template with the id, under its current name; gives { id, name, updatedAt }. */
  replace: (id, report) => ServiceClient.sendJson("PUT", `/reports/${encodeURIComponent(id)}`, report, realm()),

  /**
   * Removes the report template with the id from the service, which then does not have it any more, nor its saved
   * reports.
   */
  remove: (id) => ServiceClient.send("DELETE", `/reports/${encodeURIComponent(id)}`, realm()),

  /**
   * The saved reports of the report template with the id, newest first, each as { id, name, periodId, asOf, createdAt,
   * createdBy, runId }: the name and the time frame that the report had, the moment it was made for, and when and by
   * whom its PDF was made; runId names the run of the schedule that made it, and is null for a PDF that a user had
   * made.
   */
  finished: (id) => ServiceClient.getJson(`/reports/${encodeURIComponent(id)}/finished`, realm()),

  /**
   * Has the service make the PDF of the request (see model/exports.js) and keep it as a saved report of the report
   * template with the id; gives the PDF.
   */
  finish: (id, request) => ServiceClient.postForFile(`/reports/${encodeURIComponent(id)}/finished`, request, realm()),

  /** The PDF of the saved report with finishedId of the report template with the id. */
  finishedPdf: (id, finishedId) =>
    ServiceClient.getFile(`/reports/${encodeURIComponent(id)}/finished/${encodeURIComponent(finishedId)}`, realm()),
};
