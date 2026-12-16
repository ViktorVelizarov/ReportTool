/**
 * The runs of the schedules of the report templates, which the report service makes at the moments of the schedules.
 * The run of a report with AI text waits until someone who may change the reports checked its text: the page lists the
 * runs that wait (see ui/waiting-runs.js), opens one with ?run=<id> (see ui/run-review.js), and has the service send
 * the report with the text that was approved.
 */

import { ReportContext } from "./report-context.js";
import { ServiceClient } from "./service-client.js";

const realm = () => ({ realm: ReportContext.realm });

const pathOf = (id) => `/runs/${encodeURIComponent(id)}`;

export const Runs = {
  /**
   * The runs of the realm that wait for approval and whose report the user may see, oldest first: [{ id, reportId,
   * name, at, periodId, createdAt }], with the name and the time frame of the report template as it is saved now.
   */
  waiting: () => ServiceClient.getJson("/runs", realm()),

  /**
   * The run with the id: { id, reportId, at, periodId, aiText, state, createdAt, finishedId, error, approvedBy }, made
   * for the moment at. Its state is "waiting" until its text is checked, and then "sent", or "made" when the report was
   * kept but not emailed (error says why, when email is set up); "failed" when the report could not be made.
   */
  open: (id) => ServiceClient.getJson(pathOf(id), realm()),

  /**
   * Has the service make the report of the run that waits as the report is saved, with the approved text ({ block id:
   * text }, see approvedText in model/exports.js), keep it and email it to the recipients of its schedule. updatedAt is
   * that of the report template whose text was checked: one that was saved again since is not sent. Gives the run as it
   * is then.
   */
  send: (id, text, updatedAt) => ServiceClient.sendJson("POST", `${pathOf(id)}/send`, { text, updatedAt }, realm()),
};
