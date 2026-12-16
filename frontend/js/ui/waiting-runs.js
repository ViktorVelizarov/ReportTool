/**
 * The scheduled reports that wait for approval: a scheduled report with AI text is sent once someone who may change the
 * reports checked its text (see ui/run-review.js). For such a user the toolbar has a button with the number of the
 * reports of the realm that wait, whose list opens the check of one, so that they are found without the email to the
 * report admin. The button takes no room while none waits, and its list scrolls when many do.
 */

import { Runs } from "../data/runs.js";
import { h } from "../dom.js";
import "../kit/inputs.js";
import { runLink, runTitle, waitingSummary } from "../model/review.js";
import { icon } from "./icons.js";

/**
 * The button of the reports that wait for approval, the menu bar of OpenRemote's library: hidden until the service says
 * that at least one waits. It stays hidden when the service cannot say, as the page works without it.
 */
export function waitingRunsMenu() {
  const menu = h("or-vaadin-menu-bar", { class: "waiting-runs", hidden: true });
  menu.addEventListener("item-selected", (event) => {
    const { runId } = event.detail.value;
    if (runId) location.assign(runLink(location, runId));
  });
  Runs.waiting().then(
    (runs) => runs.length > 0 && show(menu, runs),
    // the email to the report admin still names each report that waits
    (error) => console.error(error)
  );
  return menu;
}

/** Shows the button with the number of the runs, whose list names each and opens its check. */
function show(menu, runs) {
  const summary = waitingSummary(runs.length);
  menu.title = summary;
  menu.items = [
    {
      component: h(
        "span",
        { class: "waiting-runs-button", "aria-label": summary },
        icon("file-clock-outline", 18),
        h("or-vaadin-badge", { theme: "warning primary small pill" }, runs.length)
      ),
      children: runs.map((run) => ({ text: runTitle(run, run.at), runId: run.id })),
    },
  ];
  menu.hidden = false;
}
