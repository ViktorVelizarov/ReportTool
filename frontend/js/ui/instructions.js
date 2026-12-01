/**
 * The dialog in which the author instructs the AI before it writes: what the report shows and what to look out for,
 * and with two switches which figures the AI is given besides what the widgets show. The answers and the switches go
 * into the prompt with the figures of the report, which are read while the author writes. The dialog says which model
 * the prompt is sent to, and where that model is.
 */

import { AiService } from "../data/ai-service.js";
import { h } from "../dom.js";
import "../kit/inputs.js";
import { instructionsComplete, MAX_LENGTH, QUESTIONS, SWITCHES } from "../model/instructions.js";
import { buildReport } from "../model/report.js";
import { icon } from "./icons.js";

/**
 * Opens the dialog for the report that is open. When the author asks the AI to write, the dialog closes and
 * onGenerate({ instructions, report }) is called, with report having the figures of the report.
 */
export function openInstructions(store, onGenerate) {
  const state = store.get();
  const replaces = state.ai?.status === "ready";
  const { model, host } = AiService.status;
  const draft = { ...state.instructions };
  let report = null; // the figures of the report, once they are read
  let failed = false;

  // --- The questions, each in a card ---
  const answers = QUESTIONS.map(({ id, label, hint, placeholder }) =>
    h(
      "div",
      { class: "dialog-card" },
      h("or-vaadin-text-area", {
        label,
        "helper-text": hint,
        placeholder,
        maxlength: MAX_LENGTH,
        "min-rows": 5,
        value: draft[id],
        oninput: (event) => {
          draft[id] = event.target.value;
          refresh();
        },
        onkeydown: (event) => {
          if (event.key === "Enter" && (event.ctrlKey || event.metaKey)) generate();
        },
      })
    )
  );

  // --- The switches, in one card: the toggle of OpenRemote's library, as the schedule has for automatic reports ---
  const switches = h(
    "section",
    { class: "dialog-card" },
    h("h4", null, "Figures for the AI"),
    SWITCHES.map(({ id, label, hint }) =>
      h("or-vaadin-toggle", {
        label,
        "helper-text": hint,
        checked: draft[id],
        onchange: (event) => {
          draft[id] = event.target.checked;
        },
      })
    )
  );

  // --- Shown when the figures of the report cannot be read ---
  const failure = h(
    "p",
    { class: "dialog-error", role: "alert", hidden: true },
    "The figures of the report could not be read. Close this window and try again."
  );

  // --- The dialog ---
  // A disabled button does not react to the pointer, so why it is disabled is the title of the element around it
  const generateButton = h(
    "or-vaadin-button",
    { theme: "primary", onclick: generate },
    replaces ? "Regenerate text" : "Generate text"
  );
  const generateTip = h("span", { class: "tip" }, generateButton);
  const dialog = h(
    "or-vaadin-dialog",
    { "header-title": "Instruct the AI", "no-close-on-outside-click": true },
    h(
      "div",
      { slot: "header-content" },
      h(
        "or-vaadin-button",
        {
          theme: "icon tertiary",
          "aria-label": "Close",
          onclick: () => dialog.close(),
        },
        icon("close")
      )
    ),
    h(
      "div",
      { class: "dialog-body" },
      h(
        "p",
        { class: "dialog-text" },
        "Say what this report shows and what matters in the results. The AI suggests " +
          "text from that, and you decide what goes into the report."
      ),
      answers,
      switches,
      failure,
      h(
        "p",
        { class: "dialog-text" },
        replaces && "Generating again replaces the text on the page, with your edits and approvals. ",
        `Your answers and the figures of the report are sent to the AI model ${model} at ${host}.`
      )
    ),
    h(
      "div",
      { slot: "footer", class: "dialog-footer" },
      h("or-vaadin-button", { theme: "tertiary", onclick: () => dialog.close() }, "Cancel"),
      generateTip
    )
  );

  /** Why the AI cannot be asked yet, or null. */
  function problem() {
    if (failed) return "The figures of the report could not be read.";
    if (!report) return "The figures of the report are being read.";
    return instructionsComplete(draft) ? null : "Answer both questions first.";
  }

  function refresh() {
    failure.hidden = !failed;
    const blocked = problem();
    generateButton.disabled = blocked !== null;
    generateTip.title = blocked ?? "";
  }

  function generate() {
    if (problem() !== null) return;
    dialog.close();
    onGenerate({ instructions: draft, report });
  }

  dialog.addEventListener("closed", () => dialog.remove());
  refresh();
  document.body.append(dialog);
  dialog.open();

  buildReport(state).then(
    (figures) => {
      report = figures;
      refresh();
    },
    (error) => {
      console.error(error);
      failed = true;
      refresh();
    }
  );
}
