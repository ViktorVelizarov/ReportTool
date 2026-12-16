/**
 * The dialog in which the schedule of a report is set up: when it is made (in OpenRemote's scheduler), who gets it as a
 * PDF, with which subject and message, and whether the AI writes its text, which the report admin then checks before
 * the report is sent. Saving keeps the schedule with the report template, which the report service checks, stores and
 * runs (see ui/run-review.js for the check of a report with AI text).
 */

import { INTUITIVE_NOT_APPLICABLE } from "../../vendor/or-vaadin.js";
import { objectsEqual } from "../data/util.js";
import { h, replaceChildren } from "../dom.js";
import "../kit/i18n.js";
import "../kit/inputs.js";
import "../kit/or-icon.js";
import { AiService } from "../data/ai-service.js";
import { formatDateTime, formatRange } from "../model/format.js";
import { instructionsComplete } from "../model/instructions.js";
import { resolvePeriod } from "../model/periods.js";
import {
  addRecipients,
  aiTextProblem,
  chosenEvent,
  defaultEvent,
  describeDelivery,
  describeSchedule,
  fillPlaceholders,
  isEmail,
  MESSAGE_MAX_LENGTH,
  newSchedule,
  nextRuns,
  PLACEHOLDERS,
  savedSchedule,
  scheduleProblem,
  SUBJECT_MAX_LENGTH,
} from "../model/schedule.js";
import { TIME_ZONE } from "../model/time.js";
import { jsonCopy, setSchedule } from "../state.js";
import { icon } from "./icons.js";
import { previewWidth } from "./paper.js";
import { persistReport } from "./saved-reports.js";
import { showToast } from "./toast.js";

/** A report is made every day, week, month or year, not every hour or minute, and the rules stay simple. */
const DISABLED_FREQUENCIES = ["HOURLY", "MINUTELY"];
const DISABLED_RRULE_PARTS = ["bymonth", "byweekno", "byyearday", "byhour", "byminute", "bysecond"];

/**
 * The scheduler keeps its dialog in its own shadow root, out of reach of css/app.css, so that dialog is given here what
 * the page's own dialogs get there: the grey of the design system behind it, the large shadow and 16 px spacing.
 */
const SCHEDULER_STYLES = new CSSStyleSheet();
SCHEDULER_STYLES.replaceSync(`
  or-vaadin-dialog::part(backdrop) { background-color: var(--or-color-contrast-20pct); }
  or-vaadin-dialog::part(overlay) { box-shadow: 0 0 0 1px var(--lumo-shade-5pct), var(--lumo-box-shadow-l); }
  or-vaadin-dialog::part(header), or-vaadin-dialog::part(footer) { padding: var(--lumo-space-m); }
  or-vaadin-dialog::part(title) { margin-inline-start: 0; }
  or-vaadin-dialog::part(content) { padding-inline: var(--lumo-space-m); }
`);

/** A card of the dialog: a section with its own title. */
const card = (title, ...content) => h("section", { class: "dialog-card" }, h("h4", null, title), content);

/** Opens the dialog for the schedule of the report that is open. */
export function openSchedule(store) {
  const state = store.get();
  const now = new Date(state.asOf);
  const reportName = state.name.trim() || "Untitled report";
  const aiProblem = aiTextProblem({
    available: AiService.status.available,
    answered: instructionsComplete(state.instructions),
  });
  const draft = jsonCopy(state.schedule ?? newSchedule(now, { aiText: aiProblem === null }));

  const change = (apply) => {
    apply();
    refresh();
  };

  // --- When: the scheduler of OpenRemote, which has its own dialog, and the switch for automatic reports ---
  const enabled = h("or-vaadin-toggle", {
    label: "Automatic reports",
    checked: draft.enabled,
    onchange: (event) =>
      change(() => {
        draft.enabled = event.target.checked;
      }),
  });
  const whenCard = card(
    "When",
    enabled,
    h(
      "p",
      { class: "dialog-text" },
      `The report is made at the From time of the schedule, in the time zone ${TIME_ZONE}, and covers the time ` +
        `frame of the report: ${resolvePeriod(state.periodId).label}. The To time is not used.`
    )
  );
  let scheduler;

  /** What the scheduler shows: the event of the schedule, or the one that stands for "not scheduled". */
  const shown = () => draft.event ?? defaultEvent(now);

  function mountScheduler() {
    const next = h("or-scheduler", { disableNegativeByPartValues: true });
    Object.assign(next, {
      header: "report.scheduleTitle",
      defaultEventTypeLabel: "report.notScheduled",
      defaultSchedule: defaultEvent(now),
      schedule: jsonCopy(shown()),
      disabledFrequencies: DISABLED_FREQUENCIES,
      disabledRRuleParts: DISABLED_RRULE_PARTS,
      disabledByPartCombinations: INTUITIVE_NOT_APPLICABLE,
    });
    next.addEventListener("or-scheduler-changed", (event) =>
      change(() => {
        draft.event = chosenEvent(jsonCopy(event.detail.value), now);
      })
    );
    if (scheduler) scheduler.replaceWith(next);
    else enabled.after(next);
    scheduler = next;
    next.updateComplete.then(() => {
      next.shadowRoot.adoptedStyleSheets = [...next.shadowRoot.adoptedStyleSheets, SCHEDULER_STYLES];
      // The scheduler keeps what was chosen in its dialog when the dialog is closed without saving: it is made again
      next.shadowRoot.getElementById("scheduler").addEventListener("closed", () => {
        if (!objectsEqual(next.schedule, shown())) mountScheduler();
      });
    });
  }

  // --- AI text: the AI writes the text of every report, and the report admin checks it before the report is sent ---
  const aiText = h("or-vaadin-toggle", {
    label: "Add AI text",
    "helper-text":
      aiProblem ?? "The AI writes the text of every report from your answers. The report admin checks it first.",
    checked: draft.aiText,
    onchange: (event) =>
      change(() => {
        draft.aiText = event.target.checked;
      }),
  });
  const admin = h("or-vaadin-text-field", {
    label: "Report admin",
    required: true,
    placeholder: "name@company.com",
    autocomplete: "off",
    "helper-text": "Gets an email for every report, to check its text before the report is sent",
    value: draft.admin,
    oninput: (event) =>
      change(() => {
        draft.admin = event.currentTarget.value.trim();
      }),
  });

  // --- Recipients: an address that is typed becomes a chip, when Enter is pressed or the field is left ---
  let typed = ""; // the field forgets what was typed when it is left, so it is kept here
  const recipients = h("or-vaadin-multi-select-combo-box", {
    label: "Send to",
    placeholder: "name@company.com",
    "allow-custom-value": true,
    "auto-expand-vertically": true,
    "helper-text": "Press Enter after an address",
    oninput: (event) => {
      typed = event.target.value;
    },
    onblur: () => addTyped(typed),
    "oncustom-value-set": (event) => addTyped(event.detail),
    "onselected-items-changed": (event) => {
      if (!objectsEqual(event.detail.value, draft.recipients))
        change(() => {
          draft.recipients = event.detail.value;
        });
    },
  });
  recipients.items = [];
  recipients.selectedItems = draft.recipients;

  /** Makes recipients of the addresses in the text; the field says which parts are not an address. */
  function addTyped(text) {
    typed = "";
    if (!text.trim()) return;
    const { recipients: added, rejected } = addRecipients(draft.recipients, text);
    recipients.invalid = rejected.length > 0;
    if (rejected.length > 0) {
      recipients.errorMessage = `${rejected.join(", ")} ${
        rejected.length === 1 ? "is not a valid email address" : "are not valid addresses"
      }`;
    }
    change(() => {
      draft.recipients = added;
    });
    recipients.selectedItems = added;
  }

  // --- The email: its subject and message, with placeholders that are filled in for every report ---
  let lastField = "message"; // where an inserted placeholder goes: the field that was used last
  const subject = h("or-vaadin-text-field", {
    label: "Subject",
    maxlength: SUBJECT_MAX_LENGTH,
    value: draft.subject,
    oninput: (event) =>
      change(() => {
        draft.subject = event.currentTarget.value;
      }),
    onfocusin: () => {
      lastField = "subject";
    },
  });
  const message = h("or-vaadin-text-area", {
    label: "Message",
    maxlength: MESSAGE_MAX_LENGTH,
    "min-rows": 5,
    value: draft.message,
    oninput: (event) =>
      change(() => {
        draft.message = event.currentTarget.value;
      }),
    onfocusin: () => {
      lastField = "message";
    },
  });
  const emailFields = { subject, message };

  /** The subject of the email that the report made at run is sent with. */
  const subjectFor = (run) =>
    fillPlaceholders(draft.subject, { name: reportName, period: resolvePeriod(state.periodId, run), run });

  function insertPlaceholder(id) {
    const field = emailFields[lastField];
    const input = field.inputElement;
    input.setRangeText(`{${id}}`, input.selectionStart, input.selectionEnd, "end");
    input.dispatchEvent(new Event("input", { bubbles: true }));
    input.focus();
  }

  const placeholders = h(
    "div",
    { class: "insert-row" },
    h("span", { class: "dialog-text" }, "Insert"),
    PLACEHOLDERS.map(({ id, label }) =>
      h(
        "or-vaadin-button",
        {
          theme: "tertiary small",
          title: `Puts {${id}} where you last typed; it is filled in for every email`,
          onclick: () => insertPlaceholder(id),
        },
        label
      )
    )
  );

  // --- What the schedule will do ---
  const preview = h("div", { class: "schedule-preview", "aria-live": "polite" });

  function drawPreview(problem) {
    if (problem) {
      replaceChildren(preview, h("p", { class: "dialog-error", role: "alert" }, problem));
    } else if (!draft.enabled) {
      replaceChildren(
        preview,
        h("p", { class: "dialog-text" }, "Paused: no report is made or sent until automatic reports are switched on.")
      );
    } else {
      const runs = nextRuns(draft, now);
      replaceChildren(
        preview,
        h("p", null, describeSchedule(draft)),
        h("p", { class: "dialog-text" }, `Sends ${describeDelivery(draft)}.`),
        h(
          "p",
          { class: "dialog-text" },
          draft.aiText
            ? `The AI writes its text, which ${draft.admin} checks before each report is sent.`
            : "Each report is sent as soon as it is made."
        ),
        h("p", { class: "dialog-text" }, `Subject of the next email: ${subjectFor(runs[0])}`),
        h(
          "ol",
          { class: "runs" },
          runs.map((run) => {
            const { start, end } = resolvePeriod(state.periodId, run);
            return h(
              "li",
              null,
              h("span", { class: "run-when" }, formatDateTime(run)),
              h("span", { class: "dialog-text" }, ` covers ${formatRange(start, end)}`)
            );
          })
        )
      );
    }
  }

  // --- The dialog ---
  // A disabled button does not react to the pointer, so why it is disabled is the title of the element around it
  const save = h("or-vaadin-button", { theme: "primary", onclick: saveSchedule }, "Save");
  const saveTip = h("span", { class: "tip" }, save);
  const dialog = h(
    "or-vaadin-dialog",
    { "header-title": "Schedule report", "no-close-on-outside-click": true },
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
      { class: "dialog-body schedule-body" },
      h(
        "p",
        { class: "dialog-text" },
        `“${reportName}” is made and emailed automatically, and kept under Saved reports. ` +
          "Saving also saves the report template."
      ),
      h(
        "div",
        { class: "schedule-columns" },
        h("div", { class: "dialog-column" }, whenCard, card("Recipients", recipients), card("AI text", aiText, admin)),
        h(
          "div",
          { class: "dialog-column" },
          card("Email", subject, message, placeholders),
          card("Next reports", preview)
        )
      )
    ),
    h(
      "div",
      { slot: "footer", class: "dialog-footer" },
      h("or-vaadin-button", { theme: "tertiary", onclick: () => dialog.close() }, "Cancel"),
      h(
        "div",
        { class: "dialog-footer-end" },
        state.schedule &&
          h(
            "or-vaadin-button",
            { theme: "error tertiary", onclick: removeSchedule },
            h("or-icon", { slot: "prefix", icon: "or:trash" }),
            "Remove schedule"
          ),
        saveTip
      )
    )
  );

  /** Sets the schedule of the report and saves the report with it; the author is told if that fails. */
  async function saveSchedule() {
    const saved = savedSchedule(draft, { timeZone: TIME_ZONE, width: previewWidth() });
    store.update((current) => setSchedule(current, saved));
    dialog.close();
    if (!(await persistReport(store))) return;
    showToast(
      draft.enabled
        ? `Scheduled “${reportName}”: ${describeSchedule(draft)}.`
        : `Saved the paused schedule of “${reportName}”.`,
      { tone: "success", durationMs: 6000 }
    );
  }

  async function removeSchedule() {
    store.update((current) => setSchedule(current, null));
    dialog.close();
    if (await persistReport(store)) showToast(`Removed the schedule of “${reportName}”.`);
  }

  function refresh() {
    // AI text that cannot be written can be switched off, but not on
    aiText.disabled = aiProblem !== null && !draft.aiText;
    admin.hidden = !draft.aiText;
    admin.invalid = draft.admin !== "" && !isEmail(draft.admin);
    // a required field that is left empty is marked by the field itself, so it needs a message for that case as well
    admin.errorMessage =
      draft.admin === "" ? "Enter the email address of the report admin" : "This is not a valid email address";
    const problem = scheduleProblem(draft, now, aiProblem);
    drawPreview(problem);
    save.disabled = problem !== null;
    saveTip.title = problem ?? "";
  }

  mountScheduler();
  dialog.addEventListener("closed", () => dialog.remove());
  refresh();
  document.body.append(dialog);
  dialog.open();
}
