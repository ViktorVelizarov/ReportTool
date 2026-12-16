/**
 * The check of a scheduled report with AI text (see ui/run-review.js): which run the address names, how a run that
 * waits is named and linked to (see ui/waiting-runs.js), whether the page still shows the report of the run, what keeps
 * it from being sent, and what the page says about a run that was made.
 */

import { objectsEqual } from "../data/util.js";
import { countDrafts } from "../state.js";
import { formatRange, plural } from "./format.js";
import { resolvePeriod } from "./periods.js";

/** The id of the run that the address names with ?run=, or undefined when it names none. */
export const runIdOf = ({ search }) => new URLSearchParams(search).get("run") || undefined;

/** The address of this page that opens the run with the id: the same page, with ?run=. */
export function runLink({ href }, id) {
  const url = new URL(href);
  url.searchParams.set("run", id);
  return url.href;
}

/** The address of this page without the run: Report Studio itself, whose toolbar lists the runs that wait. */
export function waitingLink({ href }) {
  const url = new URL(href);
  url.searchParams.delete("run");
  return url.href;
}

/**
 * How the page names the report of a run: the name of the report and the days of its time frame as of the moment of
 * the run, such as “Weekly energy” for 7 Dec – 14 Dec 2026, as the emails to the report admin name it.
 */
export function runTitle({ name, periodId }, at) {
  const period = resolvePeriod(periodId, new Date(at));
  return `“${name}” for ${formatRange(period.start, period.end)}`;
}

/** What the button of the reports that wait for approval says of them: its title, and its name to a screen reader. */
export const waitingSummary = (count) =>
  `${plural(count, "scheduled report")} ${count === 1 ? "waits" : "wait"} for approval: open one to check its text`;

/** Whether two versions of a report template show the same: the same name, time frame and widgets. */
export const sameReport = (a, b) =>
  a.name === b.name && a.periodId === b.periodId && objectsEqual(a.template, b.template);

/**
 * Whether the page shows the report template as it was opened, made for the moment asOf: the report that the service
 * sends is the saved one, so the text must have been checked on that. The answers for the AI may change, as they only
 * lead to other text, which is checked all the same.
 */
export const showsReport = (state, report, asOf) =>
  state.reportId === report.id && state.asOf === asOf && sameReport(state, report);

/**
 * Why the report cannot be sent yet, or null when it can: its text was written (written says whether it was, at any
 * time), and every block of it is approved or removed. When all of it was removed, the report is sent without text.
 */
export function sendProblem(ai, written) {
  if (ai?.status === "loading") return "The text is being written.";
  if (!written) return "The text is not written yet.";
  const drafts = countDrafts(ai);
  return drafts > 0
    ? `Approve, edit or remove ${drafts === 1 ? "the last text block" : plural(drafts, "text block")} first.`
    : null;
}

/** The error of a run as a sentence of its own. */
const sentence = (text) => text.replace(/\.?$/, ".");

/**
 * What the page says about a run that was made, as { tone, text }: whether its report was sent, only kept, or could not
 * be made (a run that failed always has an error), and who approved its text. Null for a run that still waits.
 */
export function runOutcome({ state, error, approvedBy }) {
  const by = approvedBy ? `, after ${approvedBy} approved its text` : "";
  switch (state) {
    case "sent":
      return { tone: "ok", text: `The report was sent to its recipients${by}, and kept under Saved reports.` };
    case "made":
      return {
        tone: "warning",
        text: error
          ? `The report was kept under Saved reports${by}, but not emailed. ${sentence(error)}`
          : `The report was kept under Saved reports${by}, but not emailed, as email is not set up.`,
      };
    case "failed":
      return { tone: "error", text: `The report could not be made. ${sentence(error)}` };
    default:
      return null;
  }
}
