/**
 * The bar above the report: its name, editing or previewing, the time frame, the saved reports and the finished reports
 * of the one that is open, text and export.
 */

import { AiService } from "../data/ai-service.js";
import { ReportContext } from "../data/report-context.js";
import { h, onChange, replaceChildren } from "../dom.js";
import "../kit/inputs.js";
import { exportFileName, pdfRequest } from "../model/exports.js";
import { plural } from "../model/format.js";
import { SWITCHES } from "../model/instructions.js";
import { PERIODS } from "../model/periods.js";
import { craftPrompt, promptMessages, textOfAnswer } from "../model/prompt.js";
import { describeSchedule } from "../model/schedule.js";
import {
  approveAllBlocks,
  countApproved,
  countDrafts,
  failGenerating,
  finishGenerating,
  setEditMode,
  setInstructions,
  setName,
  setPeriod,
  startGenerating,
} from "../state.js";
import { ask } from "./dialog.js";
import { downloadPdf } from "./export.js";
import { icon } from "./icons.js";
import { openInstructions } from "./instructions.js";
import { previewWidth } from "./paper.js";
import {
  chooseFinishedReport,
  chooseSavedReport,
  deleteCurrent,
  finishedReportItems,
  readFinished,
  saveCurrent,
  savedReportItems,
} from "./saved-reports.js";
import { openSchedule } from "./schedule.js";
import { showToast } from "./toast.js";

/** How long the message stays that says why the text could not be written: long enough to read the reason. */
const FAILURE_MS = 10_000;

/** Why something failed, to go after a colon: the message of the error, which the service words for the author. */
const reasonOf = (error) => error.message.replace(/^The /, "the ");

/**
 * Writes the prompt to the console of the browser, as it is sent, so that the author can see what the model is given:
 * a collapsed group with the switches of the instructions and the two messages.
 */
function logPrompt({ system, user }, instructions) {
  const { model, host } = AiService.status;
  console.groupCollapsed(`Prompt sent to the AI model ${model} at ${host} (${system.length + user.length} characters)`);
  console.info(
    `SWITCHES\n\n${SWITCHES.map(({ id, label }) => `${label}: ${instructions[id] ? "on" : "off"}`).join("\n")}`
  );
  console.info(`SYSTEM MESSAGE\n\n${system}`);
  console.info(`USER MESSAGE\n\n${user}`);
  console.groupEnd();
}

/**
 * Has the model write the text for the figures of the report, after the author instructed the AI; the author reviews
 * it. The prompt is made here and sent through the report service. When the text cannot be written, a message says
 * why, and the report is as it was: with the text that it had, and with the answers of the author, to try again.
 */
async function generate(store, { instructions, report }) {
  store.update((state) => startGenerating(setInstructions(state, instructions)));
  const { run } = store.get().ai;
  try {
    const prompt = promptMessages(craftPrompt(report, instructions));
    logPrompt(prompt, store.get().instructions);
    const answer = await AiService.write({ ...prompt, descriptions: report.widgets.length });
    store.update((state) => finishGenerating(state, run, textOfAnswer(answer, report)));
  } catch (error) {
    console.error(error);
    const writing = store.get();
    store.update((state) => failGenerating(state, run));
    // nothing is said about a run that was no longer writing: the report changed, so its text was not wanted any more
    if (store.get() !== writing) {
      showToast(`The text could not be written: ${reasonOf(error)}.`, { tone: "error", durationMs: FAILURE_MS });
    }
  }
}

/** Whether the service is making a PDF, which the page asks for one at a time. */
let makingPdf = false;

/**
 * Exports the report as a PDF; changed() is called when the service starts and when it stops making it. The PDF of a
 * saved report is kept with it as one of its finished reports, also when the report has changes that are not saved.
 * That of a report that is not saved, or of a user who may only look at the reports, is only downloaded.
 */
async function exportPdf(store, changed) {
  const drafts = countDrafts(store.get().ai);
  if (drafts > 0) {
    const choice = await ask({
      title: "Some generated text is not approved",
      text:
        `${plural(drafts, "text block")} still ${drafts === 1 ? "waits" : "wait"} for your approval. ` +
        "Text that is not approved cannot go into the report.",
      confirm: "Approve all and export",
      reject: "Export without it",
    });
    if (choice === "confirm") store.update(approveAllBlocks);
    else if (choice !== "reject") return;
  }
  const state = store.get();
  const keepWith = state.readOnly ? undefined : state.reportId;
  makingPdf = true;
  changed();
  try {
    const made = await downloadPdf(
      exportFileName(state.name, state.asOf, "pdf"),
      pdfRequest(state, ReportContext.realm, previewWidth()),
      {
        detail:
          ` with ${plural(state.template.widgets.length, "widget")} and ` +
          `${plural(countApproved(state.ai), "approved text block")}`,
        keepWith,
      }
    );
    if (made && keepWith) await readFinished(store, keepWith);
  } finally {
    makingPdf = false;
    changed();
  }
}

/**
 * A button of OpenRemote's library, with the explanation as the title of a span around it: a disabled button does not
 * react to the pointer, so it cannot show a title itself.
 */
function libraryButton(props) {
  const button = h("or-vaadin-button", props);
  return { button, tip: h("span", { class: "tip" }, button) };
}

/** moment() gives the moment that a saved report is made for when it is opened. */
export function mountToolbar(root, store, moment) {
  // The field of OpenRemote's library, as the name of an asset is edited in the manager: the label above a filled field
  const name = h("or-vaadin-text-field", {
    class: "name-field",
    label: "Report name",
    maxlength: 80,
    oninput: (event) => store.update((state) => setName(state, event.target.value)),
  });
  // One button for the other mode, as the manager's asset header has one for modify and view
  const modeButton = h("or-vaadin-button", {
    onclick: () => store.update((state) => setEditMode(state, !state.editMode)),
  });
  const periodSelect = h("or-vaadin-select", {
    class: "toolbar-select",
    label: "Time frame",
    title: "Time frame of the report",
    onchange: (event) => store.update((state) => setPeriod(state, event.target.value)),
  });
  periodSelect.items = PERIODS.map((period) => ({ label: period.label, value: period.id }));
  const savedSelect = h("or-vaadin-select", {
    class: "toolbar-select",
    label: "Saved reports",
    placeholder: "View list",
  });
  // The PDFs that were made of the saved report that is open, to download again; with the explanation as the title of
  // a span around it, as a disabled select does not show a title itself
  const finishedSelect = h("or-vaadin-select", { class: "toolbar-select", label: "Finished reports" });
  const finishedTip = h("span", { class: "tip" }, finishedSelect);
  // Save and Delete are only an icon, as the manager's own buttons for saving and deleting are, so that the bar fits in
  // one row: what they do is their label for a screen reader, and their title
  const { button: saveButton, tip: saveTip } = libraryButton({
    theme: "icon",
    "aria-label": "Save",
    onclick: () => saveCurrent(store),
  });
  saveButton.append(icon("content-save-outline"));
  const { button: deleteButton, tip: deleteTip } = libraryButton({
    theme: "error icon",
    "aria-label": "Delete",
    onclick: () => deleteCurrent(store),
  });
  deleteButton.append(icon("delete"));
  const { button: scheduleButton, tip: scheduleTip } = libraryButton({ onclick: () => openSchedule(store) });
  const { button: generateButton, tip: generateTip } = libraryButton({
    theme: "primary",
    onclick: () => openInstructions(store, (input) => generate(store, input)),
  });
  const { button: exportButton, tip: exportTip } = libraryButton({
    onclick: () => exportPdf(store, () => drawExport(store.get())),
  });
  // A user who may only look at the reports, as Insights is for a user without write:insights, gets no button that
  // would change one: no editing, saving, deleting, scheduling or text, and a name they cannot change. Without a
  // model there is no text to generate, so that button is not there either
  const writer = !store.get().readOnly;
  name.readonly = !writer;
  replaceChildren(
    root,
    name,
    h("div", { class: "toolbar-view" }, writer && modeButton, periodSelect, savedSelect, finishedTip),
    h(
      "div",
      { class: "toolbar-actions" },
      writer && [saveTip, deleteTip, scheduleTip, AiService.status.available && generateTip],
      exportTip
    )
  );

  // The select of the saved reports shows the saved report that is open; what is chosen is done, and then it shows
  // again what is open, also when nothing could be done
  const showSaved = (state) => {
    savedSelect.items = savedReportItems(state.saved, writer);
    savedSelect.value = state.reportId ?? "";
  };
  savedSelect.addEventListener("change", async () => {
    await chooseSavedReport(store, savedSelect.value, moment);
    showSaved(store.get());
  });

  // The select of the finished reports downloads the one that is chosen, and then shows its placeholder again
  finishedSelect.addEventListener("change", async () => {
    const chosen = finishedSelect.value;
    finishedSelect.value = "";
    await chooseFinishedReport(store, chosen);
  });

  // The lists are made again only when what they show changes, not at every letter typed in the name
  const savedKey = (state) => `${state.saved?.map((report) => `${report.id}:${report.name}`)}#${state.reportId}`;
  const drawSaved = onChange(savedKey, showSaved);
  const finishedKey = (state) => `${state.reportId}#${state.finished?.map((report) => report.id) ?? "unknown"}`;
  const drawFinished = onChange(finishedKey, ({ reportId, finished }) => {
    const none = !reportId || finished?.length === 0;
    finishedSelect.items = none ? [] : finishedReportItems(finished);
    finishedSelect.value = "";
    finishedSelect.disabled = none;
    finishedSelect.placeholder = none ? "None yet" : "View list";
    finishedTip.title = !reportId
      ? "Only a saved report has finished reports"
      : none
        ? writer
          ? "Every PDF that you export of this report is kept here"
          : "No PDF of this report was kept yet"
        : "Download a PDF that was made of this report";
  });
  // Export PDF waits while the service makes a PDF: the page asks for one at a time
  const exportKey = (state) => `${state.template.widgets.length === 0}|${makingPdf}`;
  const drawExport = onChange(exportKey, (state) => {
    const empty = state.template.widgets.length === 0;
    exportButton.disabled = empty || makingPdf;
    exportTip.title = empty
      ? "Add at least one widget first"
      : makingPdf
        ? "The PDF is being made"
        : "Download the report as a PDF";
    replaceChildren(exportButton, icon("download", 18, "prefix"), makingPdf ? "Exporting…" : "Export PDF");
  });

  const scheduleOf = (state) => (state.schedule?.enabled ? describeSchedule(state.schedule) : "");
  const buttonsKey = (state) =>
    `${state.ai?.status}|${state.template.widgets.length === 0}|${scheduleOf(state)}|${Boolean(state.reportId)}`;
  const drawButtons = onChange(buttonsKey, (state) => {
    const status = state.ai?.status;
    const empty = state.template.widgets.length === 0;
    const scheduled = scheduleOf(state);
    saveButton.disabled = empty;
    saveTip.title = empty ? "Add at least one widget first" : "Save the report (Ctrl+S)";
    deleteButton.disabled = !state.reportId;
    deleteTip.title = state.reportId ? "Delete this saved report" : "Only a saved report can be deleted";
    scheduleButton.disabled = empty;
    scheduleButton.setAttribute("theme", scheduled ? "success" : "");
    scheduleTip.title = empty ? "Add at least one widget first" : scheduled || "Send this report automatically";
    replaceChildren(scheduleButton, icon("calendar-clock", 18, "prefix"), scheduled ? "Scheduled" : "Schedule");
    generateButton.disabled = empty || status === "loading";
    generateTip.title = empty
      ? "Add at least one widget first"
      : "Tell the AI what this report shows and what to look out for";
    generateButton.classList.toggle("busy", status === "loading");
    replaceChildren(
      generateButton,
      icon("creation", 18, "prefix"),
      status === "loading" ? "Writing text…" : status === "ready" ? "Regenerate text" : "Generate text"
    );
  });
  const drawMode = onChange(
    (state) => state.editMode,
    ({ editMode }) => {
      modeButton.setAttribute("theme", editMode ? "primary contrast" : "primary");
      replaceChildren(
        modeButton,
        icon(editMode ? "eye-outline" : "pencil", 18, "prefix"),
        editMode ? "Preview" : "Edit"
      );
    }
  );

  function render(state) {
    if (name.value !== state.name) name.value = state.name;
    if (periodSelect.value !== state.periodId) periodSelect.value = state.periodId;
    drawSaved(state);
    drawFinished(state);
    drawExport(state);
    drawMode(state);
    drawButtons(state);
  }

  render(store.get());
  store.subscribe(render);
}
