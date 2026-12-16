import { registerWidgetTypes } from "./builder/index.js";
import { AiService } from "./data/ai-service.js";
import { loadAssetModel } from "./data/asset-model.js";
import { loadBranding } from "./data/branding.js";
import { logIn } from "./data/login.js";
import { realmOf } from "./data/realm.js";
import { ReportContext } from "./data/report-context.js";
import { runIdOf } from "./model/review.js";
import { createStore, initialState, setReadOnly } from "./state.js";
import { mountBuilder } from "./ui/builder.js";
import { fitPrintToPage, mountPaper } from "./ui/paper.js";
import { reviewRun } from "./ui/run-review.js";
import { readSaved, saveCurrent, warnBeforeLeaving } from "./ui/saved-reports.js";
import { showStartupError } from "./ui/startup-error.js";
import { mountToolbar } from "./ui/toolbar.js";
import { widgetTools } from "./ui/widget-tools.js";

/** The moment the report is made for. Normally now; ?asOf=2026-10-04T12:00:00Z fixes it, for repeatable screenshots. */
function reportMoment() {
  const raw = new URLSearchParams(location.search).get("asOf");
  const moment = raw && (Date.parse(raw) || Number(raw));
  return Number.isFinite(moment) && moment > 0 ? moment : Date.now();
}

async function start() {
  const store = createStore(initialState(reportMoment()));
  try {
    // The page logs in before it reads anything, when the service asks for a login. A user without the role to change
    // the report templates only looks at them, as Insights is for a user without the role to change its dashboards.
    const mayWrite = await logIn(location);
    store.update((state) => setReadOnly(state, !mayWrite));
    // The builder asks for the asset types without waiting, so the model is read before the report is shown. The look
    // of the realm is read with it, so that the page is not drawn in the colour of OpenRemote first, and so are the
    // report templates, so that the menu of them is complete from the start. The page starts without them if they
    // cannot be read: the menu then offers to try again. Whether a model is set up to write text is read with them too,
    // for a user who may change the reports, as only they may have text written: the toolbar has no button for it
    // otherwise.
    await Promise.all([loadAssetModel(), loadBranding(), readSaved(store), mayWrite && AiService.loadStatus()]);
  } catch (error) {
    console.error(error);
    showStartupError(document.querySelector("main"), error.message);
    return;
  }

  const paper = document.getElementById("paper");
  mountToolbar(document.getElementById("toolbar"), store, reportMoment);
  mountPaper(paper, store);
  fitPrintToPage(paper);
  mountBuilder({
    store,
    preview: document.getElementById("preview"),
    sidebar: document.getElementById("sidebar"),
    toolsFor: widgetTools(store),
    onSave: () => saveCurrent(store),
  });
  warnBeforeLeaving(store);
  // A scheduled report with AI text waits until someone who may change the reports checked its text: the toolbar lists
  // the reports that wait, and an item of that list opens the page for its run, whose text is then checked
  const runId = runIdOf(location);
  if (runId) await reviewRun(store, paper, runId);
}

ReportContext.realm = realmOf(location);

// Before the builder elements draw for the first time: the widget browser lists the types that are registered then
registerWidgetTypes();

start();
