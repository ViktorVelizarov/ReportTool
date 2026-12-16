/**
 * The check of a scheduled report with AI text, which the list of the reports that wait for approval opens (?run=<id>,
 * see ui/waiting-runs.js): the page opens the report template as of the moment of the run, with the text that the AI
 * wrote for it when the run was made, and the report admin approves, edits or removes each block of it, as with the
 * text of any report. When the run has no text, or the report was saved again since it was written, the AI writes it
 * now, from the answers that were saved with the report. Approve and send then has the report service make the report
 * as it is saved, with the approved text, keep it and email it to the recipients of its schedule. Nothing is sent
 * before that.
 *
 * A notice between the toolbar and the report says how far the check is and holds the button. What the service sends
 * is the report template, so the check ends when the report on the page changes or another report is opened: the list
 * starts it again, with the report as it is saved then. A check that ended links back to Report Studio, whose toolbar
 * lists the reports that still wait.
 */

import { AiService } from "../data/ai-service.js";
import { Runs } from "../data/runs.js";
import { SavedReports } from "../data/saved-reports.js";
import { h, replaceChildren } from "../dom.js";
import "../kit/inputs.js";
import { approvedText } from "../model/exports.js";
import { failureReason } from "../model/format.js";
import { instructionsComplete } from "../model/instructions.js";
import { runOutcome, runTitle, sameReport, sendProblem, showsReport, waitingLink } from "../model/review.js";
import { loadReport, setText } from "../state.js";
import { ask } from "./dialog.js";
import { generate } from "./generate.js";
import { icon } from "./icons.js";
import { readFinished } from "./saved-reports.js";
import { showToast } from "./toast.js";

/** The icon of the notice for each tone: how far the check is. */
const ICONS = { busy: "calendar-clock", ok: "check", warning: "alert-outline", error: "alert-outline" };

/** How long the message stays that says why the report could not be sent: long enough to read the reason. */
const FAILURE_MS = 10_000;

/**
 * Checks the run with the id, in a notice that goes before the paper. The page has just started, with a new report:
 * opening the report of the run loses no changes. Only a user who may change the reports can check one, as only they
 * may have text written.
 */
export async function reviewRun(store, paper, runId) {
  const notice = h("div", { class: "run-review", role: "status" });
  paper.before(notice);
  let shown;

  /** Shows the text in the tone, with the actions after it; the notice is only drawn again when they changed. */
  function show(tone, text, ...actions) {
    if (shown === `${tone}|${text}`) return;
    shown = `${tone}|${text}`;
    notice.dataset.tone = tone;
    replaceChildren(
      notice,
      icon(ICONS[tone], 18),
      h("p", null, text),
      actions.length > 0 && h("div", { class: "run-review-actions" }, actions)
    );
  }

  /** Shows how the check ended, with the way back to Report Studio, whose toolbar lists the reports that still wait. */
  const ended = (tone, text) => show(tone, text, h("a", { href: waitingLink(location) }, "Back to Report Studio"));

  if (store.get().readOnly) {
    show("error", "Only a user who may change the reports can check the text of a scheduled report and send it.");
    return;
  }
  show("busy", "Opening the scheduled report…");
  let run;
  let report;
  try {
    run = await Runs.open(runId);
    if (run.state === "waiting") report = await SavedReports.open(run.reportId);
  } catch (error) {
    console.error(error);
    ended(
      "error",
      error.status === 404
        ? "This scheduled report is not there: it was deleted, or it shows data that you may not read."
        : `The scheduled report could not be opened: ${failureReason(error)}.`
    );
    return;
  }
  if (!report) {
    const { tone, text } = runOutcome(run);
    ended(tone, text);
    return;
  }

  store.update((state) => loadReport(state, report, run.at));
  await readFinished(store, report.id);
  const title = runTitle(report, run.at);
  const count = report.schedule?.recipients.length ?? 0;
  const recipients = count === 1 ? "its recipient" : `its ${count} recipients`;
  if (!report.schedule?.enabled) {
    ended("error", `The schedule of ${title} is paused or removed, so the report is not sent.`);
    return;
  }
  if (!AiService.status.available) {
    ended("error", `No AI model is set up for Report Studio, so the text of ${title} cannot be written or sent.`);
    return;
  }

  const sendButton = h(
    "or-vaadin-button",
    { theme: "primary", onclick: send },
    icon("send", 18, "prefix"),
    "Approve and send"
  );
  // a disabled button does not react to the pointer, so why it is disabled is the title of the element around it
  const sendTip = h("span", { class: "tip" }, sendButton);
  let written = false; // whether the text was written, at any time: after that, all of it may be removed
  let failure = null; // why the text is not written, when writing it did not work
  let sending = false;
  let done = false;

  function end(tone, text) {
    done = true;
    ended(tone, text);
  }

  function draw(state) {
    if (done || sending) return;
    if (!showsReport(state, report, run.at)) {
      end(
        "warning",
        "You changed the report or opened another one, so this check ended and nothing was sent. Open it again from " +
          "the reports that wait for approval to check it as it is saved."
      );
      return;
    }
    if (state.ai?.status === "ready") written = true;
    if (state.ai?.status === "loading" || (!written && !failure)) {
      show("busy", `The AI is writing the text of ${title}…`);
    } else if (!written) {
      show("warning", failure);
    } else {
      const problem = sendProblem(state.ai, written);
      sendButton.disabled = problem !== null;
      sendTip.title = problem ?? "";
      show(
        problem ? "warning" : "ok",
        state.ai
          ? `Check the text of ${title}: approve, edit or remove each block. Then choose Approve and send to send ` +
              `the report to ${recipients}. Nothing is sent before that.`
          : `All text of ${title} is removed: Approve and send sends the report to ${recipients} without it.`,
        sendTip
      );
    }
  }

  /**
   * Sends the report once the user confirmed it. The service sends the report as it is saved, which must still be the
   * report whose text was checked: one that was saved again with changes is not sent. A report that was made already,
   * or whose schedule was paused since, ends the check; when the service could not be reached, the user can try again.
   */
  async function send() {
    const choice = await ask({
      title: "Send the report?",
      text: `${title} is emailed to ${recipients} now, with the text that you approved. This cannot be undone.`,
      confirm: "Send",
    });
    if (choice !== "confirm" || done || sending || sendProblem(store.get().ai, written) !== null) return;
    sending = true;
    sendButton.disabled = true;
    show("busy", `Sending ${title} to ${recipients}…`);
    try {
      const saved = await SavedReports.open(report.id);
      if (!sameReport(saved, report)) {
        end(
          "warning",
          `${title} was saved with changes since you opened it, so this check ended and nothing was sent. Open it ` +
            "again from the reports that wait for approval to check it as it is saved now."
        );
        return;
      }
      const { tone, text } = runOutcome(await Runs.send(run.id, approvedText(store.get().ai), saved.updatedAt));
      end(tone, text);
      await readFinished(store, report.id);
    } catch (error) {
      console.error(error);
      if (error.status === 404 || error.status === 409) {
        end("error", `${title} could not be sent: ${failureReason(error)}.`);
      } else {
        showToast(`${title} could not be sent: ${failureReason(error)}.`, { tone: "error", durationMs: FAILURE_MS });
      }
    } finally {
      sending = false;
      draw(store.get());
    }
  }

  store.subscribe(draw);
  // the text that the AI wrote when the run was made is about the report as it was saved then
  if (run.text && run.writtenFor === report.updatedAt) {
    store.update((state) => setText(state, run.text));
    return;
  }
  if (!instructionsComplete(store.get().instructions)) {
    failure =
      `The questions for the AI are not answered for ${title}. Choose Generate text to answer them, and the AI ` +
      "writes the text.";
    draw(store.get());
    return;
  }
  if (!(await generate(store, store.get().instructions))) {
    failure = `The text of ${title} could not be written. Choose Generate text to try again.`;
    draw(store.get());
  }
}
