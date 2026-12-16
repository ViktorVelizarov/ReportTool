/**
 * Saving the report that is open to the report service, opening a report that was saved, and deleting one, so that an
 * author finds their reports again later and can get rid of the ones they do not need. The service keeps them for the
 * realm; this module says what happened. It also warns the author about changes that are not saved before they are
 * lost, when another report is opened and when the page is left. And it lists the saved reports of the report template
 * that is open, the PDFs that were made of it, which can be downloaded again.
 */

import { SavedReports } from "../data/saved-reports.js";
import { describeFinished, exportFileName } from "../model/exports.js";
import {
  hasUnsavedChanges,
  loadReport,
  newReport,
  reportOf,
  reportSaved,
  setFinishedReports,
  setSavedReports,
} from "../state.js";
import { ask } from "./dialog.js";
import { downloadFinishedPdf } from "./export.js";
import { showToast } from "./toast.js";

const ERROR_MS = 8000;

/**
 * Whether a report is being saved or opened. That is done one at a time: the answer to a save belongs to the report
 * that was saved, and it must not land on a report that the author has started or opened in the meantime.
 */
let busy = false;

/** Does the work, and gives what it gives; gives null without doing it when a report is being saved or opened. */
async function exclusively(work) {
  if (busy) return null;
  busy = true;
  try {
    return await work();
  } finally {
    busy = false;
  }
}

function fail(message) {
  showToast(message, { tone: "error", durationMs: ERROR_MS });
}

/** Reads the report templates of the realm into the state, where they stay null when the service cannot say. */
export async function readSaved(store) {
  let saved = null;
  try {
    saved = await SavedReports.list();
  } catch (error) {
    console.error(error);
    fail(`The report templates could not be read: ${error.message}`);
  }
  store.update((state) => setSavedReports(state, saved));
}

/** The saved reports of the report template with the id, or null when the service cannot say (the author is told). */
async function finishedOf(id) {
  try {
    return await SavedReports.finished(id);
  } catch (error) {
    console.error(error);
    fail(`The saved reports could not be read: ${error.message}`);
    return null;
  }
}

/**
 * Reads the saved reports of the report template with the id into the state, while it is the one that is open: by
 * default the one that is open now.
 */
export async function readFinished(store, id = store.get().reportId) {
  if (!id) return;
  const finished = await finishedOf(id);
  store.update((state) => (state.reportId === id ? setFinishedReports(state, finished) : state));
}

/**
 * Saves the report over the report template that is open, or as a new report template when it is not one, or when the
 * service has no such report any more because it was removed.
 */
async function saveAsOpen(state, report) {
  if (!state.reportId) return SavedReports.add(report);
  try {
    return await SavedReports.replace(state.reportId, report);
  } catch (error) {
    if (error.status !== 404) throw error;
    return SavedReports.add(report);
  }
}

/**
 * Saves the report that is open: the report template it was opened from or saved as before is replaced, and any other
 * report is added to the report templates. Gives the { id, name, updatedAt } of the report template; if it could not be
 * saved it gives null and the author has been told why.
 */
export function persistReport(store) {
  return exclusively(async () => {
    const state = store.get();
    const report = reportOf(state);
    try {
      const saved = await saveAsOpen(state, report);
      store.update((current) => reportSaved(current, saved.id, report));
      await readSaved(store);
      return saved;
    } catch (error) {
      console.error(error);
      fail(
        error.status === 409
          ? `A report template is named “${report.name}” already. Give this report another name.`
          : `“${report.name}” could not be saved: ${error.message}`
      );
      return null;
    }
  });
}

/** Saves the report that is open, and says so. */
export async function saveCurrent(store) {
  if (store.get().readOnly || !store.get().template.widgets.length) return;
  const openId = store.get().reportId;
  const saved = await persistReport(store);
  if (saved) showToast(`${saved.id === openId ? "Updated" : "Saved"} “${saved.name}”`, { tone: "success" });
}

/**
 * Deletes the report template that is open, after the author confirmed it: the service no longer has it and the list no
 * longer shows it, so it cannot be opened again, and a new report takes its place on the page. The service deletes its
 * saved reports with it. The report template is shared by everyone who works in the realm, so the question says so. A
 * report that the service does not have any more is as good as deleted.
 */
export async function deleteCurrent(store) {
  const { reportId, saved, finished } = store.get();
  if (!reportId) return;
  const name = saved?.find((report) => report.id === reportId)?.name ?? reportOf(store.get()).name;
  const withFinished = finished?.length === 0 ? "" : " and all its saved reports";
  const choice = await ask({
    title: "Are you sure?",
    text: `This will delete “${name}”${withFinished} permanently, for everyone who works in this realm.`,
    confirm: "Delete",
    theme: "error",
  });
  if (choice !== "confirm") return;
  await exclusively(async () => {
    try {
      await SavedReports.remove(reportId);
    } catch (error) {
      if (error.status !== 404) {
        console.error(error);
        fail(`“${name}” could not be deleted: ${error.message}`);
        return;
      }
    }
    // the author may have opened another report while the question was open: that one stays
    store.update((state) => (state.reportId === reportId ? newReport(state) : state));
    await readSaved(store);
    showToast(`Deleted “${name}”`, { tone: "success" });
  });
}

/** Opens the report template with the id, made for the moment that moment() gives, with its saved reports. */
function openSaved(store, id, moment) {
  return exclusively(async () => {
    try {
      const report = await SavedReports.open(id);
      const finished = await finishedOf(id);
      store.update((state) => setFinishedReports(loadReport(state, report, moment()), finished));
      showToast(`Opened “${report.name}”`);
    } catch (error) {
      console.error(error);
      fail(`The report could not be opened: ${error.message}`);
    }
  });
}

/** The values in the select of report templates that are not one: starting a new report, and asking again. */
const NEW_REPORT = "new-report";
const READ_AGAIN = "read-again";

/**
 * The items of the select of the report templates: a new report, for a user who may make one, and the saved ones. When
 * the service could not say which there are, the select offers to ask again.
 */
export function savedReportItems(saved, mayWrite = true) {
  const reports =
    saved === null
      ? [{ label: "Report templates could not be read. Try again", value: READ_AGAIN }]
      : saved.map((report) => ({ label: report.name, value: report.id }));
  if (!mayWrite) return reports;
  return [{ label: "New report", value: NEW_REPORT }, ...(reports.length > 0 ? [{ component: "hr" }, ...reports] : [])];
}

/**
 * The items of the select of the saved reports of the report template that is open, newest first. When the service
 * could not say which there are, the select offers to ask again.
 */
export function finishedReportItems(finished) {
  return finished === null
    ? [{ label: "Saved reports could not be read. Try again", value: READ_AGAIN }]
    : finished.map((report) => ({ label: describeFinished(report), value: report.id }));
}

/**
 * Does what was chosen in the select of the saved reports: downloads the PDF of a saved report, under the name
 * that it had when it was exported, or asks the service again which there are.
 */
export async function chooseFinishedReport(store, value) {
  const { reportId, finished } = store.get();
  if (value === READ_AGAIN) return readFinished(store);
  const report = finished?.find((item) => item.id === value);
  if (report) await downloadFinishedPdf(exportFileName(report.name, report.asOf, "pdf"), reportId, report.id);
}

/**
 * Asks the author what to do with the changes of the report that are not saved, before another report takes its place.
 * Gives true when the report may be replaced: it has no such changes, or the author saved them or chose to discard
 * them. Gives false when the author cancelled, or the changes could not be saved (the author has been told why).
 */
async function settleUnsavedChanges(store) {
  if (!hasUnsavedChanges(store.get())) return true;
  const choice = await ask({
    title: "Unsaved changes",
    text:
      `“${reportOf(store.get()).name}” has changes that are not saved. If you go on without saving them, ` +
      "they are lost.",
    confirm: "Save and continue",
    reject: "Discard changes",
  });
  if (choice === "reject") return true;
  return choice === "confirm" && (await persistReport(store)) !== null;
}

/**
 * Does what the author chose in the select of the report templates. The report that is open is only replaced, by a
 * report template or a new one, after the author dealt with its unsaved changes; it gives null when that was not done.
 */
export async function chooseSavedReport(store, value, moment) {
  if (value === READ_AGAIN) return readSaved(store);
  if (!(await settleUnsavedChanges(store))) return null;
  if (value === NEW_REPORT) return exclusively(async () => store.update(newReport));
  return openSaved(store, value, moment);
}

/**
 * Has the browser ask before the page is closed, reloaded or left in another way, while the report has changes that are
 * not saved. The question is the browser's own, which a page cannot change: it offers to stay, so that the author can
 * save, or to leave, which discards the changes.
 */
export function warnBeforeLeaving(store) {
  window.addEventListener("beforeunload", (event) => {
    if (!hasUnsavedChanges(store.get())) return;
    event.preventDefault();
    event.returnValue = ""; // browsers that do not act on the cancelled event ask for this
  });
}
