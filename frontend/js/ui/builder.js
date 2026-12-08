/**
 * Puts the dashboard builder of builder/ on the page: the grid with the widgets of the report and the sidebar with the
 * widget types to drag onto it or to click, and the settings. The report in the store is the only truth. The builder
 * elements get copies of its template, and what the user does in them comes back as events that change the store.
 */

import { html } from "lit";
import { getConfirmDialogContent, showConfirmDialog } from "../../vendor/or-vaadin.js";
import { DashboardKeyEmitter } from "../builder/or-dashboard-keyhandler.js";
import { WidgetService } from "../builder/service/widget-service.js";
import { ReportContext } from "../data/report-context.js";
import { objectsEqual } from "../data/util.js";
import { resolvePeriod } from "../model/periods.js";
import { addWidget, jsonCopy, removeWidget, selectWidget, setTemplate, updateWidget } from "../state.js";

/**
 * preview is the <or-dashboard-preview> and sidebar the <or-dashboard-sidebar> of the page. toolsFor(widget) gives the
 * buttons of a widget while the report is not edited, and onSave is called when the user presses Ctrl+S.
 */
export function mountBuilder({ store, preview, sidebar, toolsFor, onSave }) {
  let shownId; // the widget that the sidebar shows the settings of
  let shownTimeFrame; // the time frame and the moment that the widgets were told about

  // The settings change the widget they are given, so they get a copy; the change comes back as an event.
  function showSelection(widget) {
    shownId = widget?.id;
    sidebar.selectedWidget = widget && jsonCopy(widget);
    if (preview.selectedWidget?.id !== shownId) preview.selectedWidget = widget && jsonCopy(widget);
  }

  function render(state) {
    // The widgets read the time frame of the report when they fetch their data. A report that is opened later has the
    // same time frame, but the days it covers are other ones.
    const timeFrame = `${state.periodId}|${state.asOf}`;
    const timeFrameChanged = timeFrame !== shownTimeFrame;
    if (timeFrameChanged) {
      shownTimeFrame = timeFrame;
      ReportContext.asOf = state.asOf;
      ReportContext.period = resolvePeriod(state.periodId, new Date(state.asOf));
    }
    preview.editMode = state.editMode;
    preview.template = state.template; // the preview ignores a template that is the same as the one it has
    if (timeFrameChanged) preview.refreshWidgets(true);
    if (!objectsEqual(sidebar.template, state.template)) sidebar.template = jsonCopy(state.template);
    sidebar.hidden = !state.editMode;
    const selected = state.template.widgets.find((widget) => widget.id === state.selectedId);
    if (selected?.id !== shownId) showSelection(selected);
  }

  preview.toolsFor = toolsFor;
  preview.addEventListener("created", (event) => store.update((state) => addWidget(state, event.detail)));
  preview.addEventListener("changed", (event) => store.update((state) => setTemplate(state, event.detail.template)));
  preview.addEventListener("selected", (event) => store.update((state) => selectWidget(state, event.detail.id)));
  // Moving from one widget to another is a deselection followed by a selection
  preview.addEventListener("deselected", () => {
    if (!preview.selectedWidget) store.update((state) => selectWidget(state, undefined));
  });

  // A widget is removed after "Are you sure?", whether the button of the sidebar or the Delete key asks for it
  function askToDelete(widget) {
    showConfirmDialog(
      document.body,
      html`
        <or-vaadin-confirm-dialog @confirm=${() => store.update((state) => removeWidget(state, widget.id))}>
          ${getConfirmDialogContent("error", "areYouSure", "dashboard.deleteWidgetWarning", "delete", "cancel")}
        </or-vaadin-confirm-dialog>
      `
    );
  }

  // A widget type that is chosen without dragging (a click, or Enter or Space on its card) goes to the first free place
  sidebar.addEventListener("add-widget", async (event) => {
    const widget = await WidgetService.placeNew(event.detail, 0, 0);
    store.update((state) => addWidget(state, WidgetService.atFirstFreePlace(widget, state.template)));
  });
  sidebar.addEventListener("deselect", () => store.update((state) => selectWidget(state, undefined)));
  sidebar.addEventListener("delete-widget", (event) => askToDelete(event.detail));
  sidebar.addEventListener("widget-update", (event) => store.update((state) => updateWidget(state, event.detail)));
  sidebar.addEventListener("board-update", (event) => {
    store.update((state) => setTemplate(state, event.detail.template));
    if (event.detail.force) preview.refreshPreview();
  });

  const keys = new DashboardKeyEmitter();
  keys.addListener("delete", () => {
    const { selectedId, template } = store.get();
    const selected = template.widgets.find((widget) => widget.id === selectedId);
    if (selected) askToDelete(selected);
  });
  keys.addListener("deselect", () => store.update((state) => selectWidget(state, undefined)));
  keys.addListener("save", onSave);

  render(store.get());
  store.subscribe(render);
}
