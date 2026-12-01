# Report Studio web interface

The interface of the report service. An author builds a report the way a dashboard is built in OpenRemote's Insights:
drag widgets onto the page and set them up in the sidebar, choose the time frame of the report, tell the AI what the
report shows and what to look out for, review the text it suggests, and export.

**This is a prototype.** The assets, attributes and data points in it are the live data of a realm of OpenRemote, which
the page reads through the [report service](../report-service), and the PDF of a report is made by that service, which
also keeps the saved reports and has a language model write the text of a report. The CSV and PNG exports and the
schedules are still mock behaviour; the table [below](#what-is-real-and-what-is-mock) says what is what. It is a static
site (plain ES modules, no build step, nothing to install) that the report service serves.

## Run

The page needs the report service, which serves this folder and answers the calls of the page. In OpenRemote's Docker
stack the page is at `https://localhost/services/report-studio/`, behind the proxy of the stack, where it logs in (see
"Run in Docker" in the [service README](../report-service/README.md#run-in-docker)). On a development machine, with
`REQUIRE_LOGIN=false` in the `.env` of the service (see the login below):

```
cd ../report-service
./gradlew run --console=plain      # http://localhost:5000/
```

The build copies this folder into the service, so a change here needs a restart of the service, or a new image in
Docker. The service needs a running OpenRemote manager; see its README for the settings.

**The login.** The service lets in only the calls of users who are logged in to OpenRemote, so the page logs in first
(`js/data/login.js`), as the page of OpenRemote's ml-forecast service does: it asks the service whether a login is
needed and where Keycloak is (`GET /login`), and then logs in with Keycloak's own adapter (`vendor/keycloak.js`, in the
version that the manager uses) and the manager's client `openremote`. A user who is logged in to OpenRemote already, as
in the manager around the page, gets in without seeing a login; any other user is sent to OpenRemote's login first and
comes back to the page. Every call of the page then has the access token of the user, which the page renews when it
has less than 20 seconds left and every 10 seconds while the page is open, as the manager does. When the login has
ended the user is sent to log in again. The login only works with the page on the manager's own host, behind
OpenRemote's proxy, because Keycloak sends users back only to the addresses of that host; for development without the
proxy the service runs with `REQUIRE_LOGIN=false`, and the page then does not log in.

**The realm.** A report is about the assets of one realm of OpenRemote, which the page reads from its address. When the
manager shows the service in its Services page, it opens `http://localhost:5000/manufacturer` for a super user and
`http://localhost:5000/?realm=smartcity` for any other user, and the page then shows the data of that realm. The user
logs in to the realm in `?realm=`, or to master, the realm of the super users, when the address has none. An address
without a realm shows the realm that the user is logged in to. Behind OpenRemote's proxy the address has a path of its
own (`https://localhost/services/report-studio/manufacturer`): the realm is the last segment of the path, and the page
makes its calls to the service under that path (`js/data/service-client.js`). The page asks the service for the asset
model first; if that fails it says so, with a button to try again.

`?asOf=2026-10-04T12:00:00Z` fixes the moment the report is made for, which makes the pages repeatable (for example
for screenshots). Otherwise it is the current time.

## The dashboard builder of Insights

The widgets are OpenRemote's. `js/builder/` is the dashboard builder of the manager's Insights page
(`ui/component/or-dashboard-builder` in the [openremote](https://github.com/openremote/openremote) repository),
ported from TypeScript to plain JavaScript so that it runs here without the manager and without a build:

- The same elements, working the same way. `or-dashboard-preview` is the grid, made with GridStack;
  `or-dashboard-browser` holds the widget types that are dragged onto it; `or-dashboard-widgetsettings` has the
  settings of the selected widget and `or-dashboard-boardsettings` those of the layout. `widgets/` and `settings/`
  have a widget and its settings for every type, registered by their manifests as in Insights.
- The same data. The layout of a report is a `DashboardTemplate` of `DashboardWidget`s (`widgetTypeId`, `gridItem`,
  `widgetConfig`), and every widget type has the config of Insights.
- The same library for the grid: GridStack. The line chart, the bar chart, the KPI and the gauge are OpenRemote's own
  `or-chart`, `or-attribute-barchart`, `or-attribute-card` and `or-gauge` from their npm packages, with the same data
  as in Insights (see [vendor](vendor/README.md)).

The widget types are line chart, bar chart, KPI, gauge, table and image. The differences with Insights:

- A line chart or bar chart follows the time frame of the report. Its setting "Use the report time frame" can be
  switched off; then it has a time window of its own, as in Insights. Neither chart has time controls or a "from" and
  "to", nor the setting "Allow time range selection": the toolbar of the report chooses the time frame, and the
  interval of the bar chart is a setting of the widget.
- The legend of the line chart and the bar chart is a compact one under the chart, one line per attribute (a mark in
  its colour, the asset and the attribute, the methods of the bars, the right axis), as Report Studio had before it
  used `or-chart` and `or-attribute-barchart` (`js/builder/util/report-chart.js`). It never scrolls, because a report
  is printed. Insights has an icon and three lines per attribute beside the chart, or under it with a scroll bar, so
  that a small widget showed little more than its legend.
- The line chart has no predicted data points: the report service has no forecasts of attributes.
- There is no map widget, which Insights has.
- The KPI has no period menu (the "Day" button) and not the setting "Allow time range selection": its period is a
  setting of the widget.
- A long widget title wraps onto more lines, where Insights cuts it off with "...", as a report is printed.
- In preview mode, a chart, gauge or table has its download buttons (PNG or CSV) in its header.
- Not ported: the attribute input and gateway widgets (they change things or open tunnels, which a report does not),
  the list of dashboards, who can see a dashboard and how often it
  refreshes, and the preview sizes for phones and tablets.

The builder is made of the components of Insights, which are bundled here. The tabs of the sidebar, the table of the
table widget, the dialogs, the messages, the asset tree, the attribute picker, the loading indicator and the colour
input are OpenRemote's Material components (`or-mwc-tabs`, `or-mwc-table`, `or-mwc-dialog`, `or-mwc-snackbar`,
`or-asset-tree`, `or-asset-attribute-picker`, `or-loading-indicator` and `or-mwc-input`), in `vendor/or-mwc.js`, as are
the line chart (`or-chart`), the bar chart (`or-attribute-barchart`), the KPI (`or-attribute-card`) and the gauge
(`or-gauge`). So they
look and work as in Insights: the table shows its pages only when there are more rows than the smallest page, the
picker is the tree of the assets of the realm with a filter and a sort, and the sidebar is 300 px wide with a line at
its left, as high as the window and at the edge of the page. A widget is deleted after "Are you sure?", from the
button of the sidebar and from the Delete key, as there. The builder, its dialogs and its messages have the
colours, the text size and the line height that the app of the manager gives them (`css/app.css`). The components ask
OpenRemote's core and its model for the manager and for the assets; the import map of `index.html` points those to
`js/kit/core.js` and `js/kit/model.js`, which answer from the report service, through `js/data/asset-service.js` and
`js/data/asset-query.js` (the queries of the tree). The rest of the library is the form fields and the dialogs of the
page: the text field, number field, text area, select, toggle, checkbox, radio button, button,
multi-select combo box, menu bar, badge, dialog and confirm dialog are OpenRemote's own `or-vaadin-*` components, and
so are the scheduler (`or-scheduler`), `<or-translate>` and the `i18next` that it uses: all of them are bundled in
`vendor/or-vaadin.js`. The settings of the builder, the review blocks and the dialogs are made of them, and the page
takes its colours, font and radii from OpenRemote's theme, `vendor/or-theme.css`. As in the manager, the page, its bars
and its cards are flat: only menus, dialogs and messages have a shadow. The library has no component
for a message, a card or a progress bar, which the design system of OpenRemote has: a message (saved, exported, failed)
is a notification of Vaadin, a block of generated text and the page that cannot start are cards of Vaadin, and text
that is being written shows a progress bar of Vaadin, all in the colours of that theme. `js/kit/i18n.js` gives
`i18next` the texts of the page, and `js/kit/or-icon.js` draws the icons of `js/kit/mdi-icons.js` as OpenRemote's
`<or-icon>` does.

The top of the page is the page's own: one toolbar with the name of the report, the switch between editing and
previewing, the time frame, the saved reports, and the buttons for saving, deleting, scheduling, writing text and
exporting. Its fields, buttons and menus are those of OpenRemote's library (`or-vaadin-*`), placed by `css/app.css`.
Save and Delete are only icons, with a title and a label for screen readers, and the time frames and the empty list of
saved reports have short texts ("Last quarter", "View list"), so that the bar is one row from a width of about 1080 px,
as it is in the manager on a screen of 1920 px. The name, the switch, the time frame and the saved reports make one
group and the buttons another; on a narrower page the buttons take a row of their own, so that the name does not
stretch across a row alone.

### License

The files in `js/builder/`, `js/data/util.js`, `js/data/time-window.js` and `js/data/units.js`, and the texts in
`js/kit/texts.js`, are ported from OpenRemote, which is licensed under the **GNU Affero General Public License v3.0 or
later**. Each of those files says so in its header. `vendor/or-vaadin.js` and `vendor/or-theme.css` are OpenRemote's
own components and theme, under the same license, bundled with Vaadin components (Apache-2.0). **The web interface as
a whole is therefore a work based on OpenRemote, and it can only be distributed under AGPL-3.0-or-later**: anyone who
uses it, also over a network, must be able to get its source code. That has to be decided before this code goes into a
closed repository. The alternative is a builder of our own that is written without OpenRemote's code.

## What is real and what is mock

| Part | In the prototype |
|------|------------------|
| Assets, attributes and values | The assets of the realm and their current values, from the service (`GET /assets`, `GET /assets/{id}`), in OpenRemote's format (`js/data/asset-service.js`). The service reads them as the user, so they are the ones that the manager shows the user: a restricted user has only the assets that are linked to them |
| Look of the realm | The primary colour and the logo that the realm has in the manager's configuration (`GET /branding`, `js/data/branding.js`), read when the page starts. The colour goes on the whole theme, as the manager does for a realm; the logo is on the cover. A realm that sets none looks like OpenRemote, in green and without a logo |
| Asset types and attributes | The asset model of the manager (`GET /model/assetInfos`): the types with their icons and colours, and the attributes with their value types and units. It is read once, when the page starts (`js/data/asset-model.js`) |
| Data points | The stored history of an attribute, from the service. The service gives every point of a range, so the downsampling of a line chart is done in the browser. The data points per interval (one value per hour, day, week or month, for the bar chart) are made by the manager, through the service; the days, weeks and months are those of the clock of the manager's time zone. The newest point at or before a time (the line that carries the latest value on) is looked for backwards from the end of the history |
| Widgets | OpenRemote's, see above, with that data |
| Time frames | Presets only: last 7, 30 and 90 days, last month and last quarter (the calendar month and quarter before the day the report is made) |
| Instructions for the AI | "Generate text" first opens a dialog with two questions, which have to be answered: what the report shows, and what the AI should look out for. Below them are two switches, both on unless the author turns them off: "Add insights beyond the widgets" and "Compare with the previous period". The answers and the switches are kept with the saved report; a report saved before there were switches opens with both on. The dialog says which model the prompt goes to, and at which host. `js/model/prompt.js` makes the prompt, as the two messages that the model is sent: the fixed rules, and the data (the two answers, the report and the figures of every widget, each between markers) with the task after it. The page does the arithmetic, so that the model only words the figures: every figure is computed by `js/model/report.js` and `js/model/stats.js` from the stored data points that the widgets read. Without the switches the AI gets what each widget shows: a line chart the lowest and the highest value with their time and the last measurement, and the kinds of what else the data says that can be seen on its line (below); a bar chart its bars as the chart fetches them (`js/model/shown.js` chooses the interval as OpenRemote's bar chart does, a bar per day for a week; a line per method, such as daily averages; more than 60 bars by the highest, the lowest and the last), their average over the time frame, so that the AI need not work it out, and the kinds that can be seen on the bars (below); a KPI the current value and the change that its card shows; a gauge the current value, the coloured zone that its needle points into (or that it is beyond an end of the scale) and its scale with the zones; an image the current value. A current value that the attribute got more than an hour after the time of the figures ended is left out, and the prompt says so, as it would read as one of that time: the time frame of the report for a gauge or an image (as with last month), the period of the KPI, which ends at the report moment, for a KPI (as when the report is made for an earlier moment). The kinds of what else the data says: the biggest rise and drop between two measurements in a row, a moment from which the value stayed at another level (a level change, with the averages before and after it), the trend (first half against second half of the time frame, only when the value rises or falls without a level change; the trend of the time before only next to one), the whole days whose average stands out from a normal day (the range of the middle half of the days), with a note when such a day has few measurements (the model is asked to name such days by their dates), and the longest time without measurements and the longest time in which the value did not change, each when it is at least three times as long as on a normal day (the median of each day's longest; a time without measurements also three times the usual pause, and without four whole days only that), each only when there is enough data for it. A line chart shows the rises and drops, the level change, the trend and the value that stood still; a bar chart the level change and the trend, and with bars of daily averages the days that stand out. With "beyond the widgets" every attribute, whatever its widget, gets every figure that its widget does not show: the average, the lowest, the highest, the last measurement and every kind, for a gauge or an image over the time frame of the report, for a KPI over its period. With "previous period" every attribute gets the average, the lowest and the highest value of now and of the time just before, with the change of the average; the time before is as long, or the month or quarter before for "Last month" and "Last quarter". With both switches on, the time before gives only what changed notably, so that the comparison does not crowd out the rest: its average when the average moved by half a standard deviation or more, its lowest or highest when this time went that far beyond it, and its trend next to a trend; an attribute without data points now but with some before gets the figures of before. The rules of the prompt always say what the kinds of figures mean, as the charts show some of them without the switches. Days are those of the browser's time zone |
| Generated text | Written by a language model, through the service (`POST /ai/text`, `js/data/ai-service.js`): the page sends the prompt, and the service adds the key, calls the model and checks the shape of the answer. Four kinds: an introduction and the key findings above the widgets, a description of each widget below them, and a conclusion at the end. Which model writes is a setting of the service (`GET /ai/status`); without one the toolbar has no "Generate text", and neither has it for a user without the role `write:services`, who may not have text written (the page does not ask the status then). When the text cannot be written (the model does not answer in time, refuses, or cannot be reached) a message says why, and the report is as it was, with the text that it had. The page does not check yet whether every number of the text is a figure of the report: the author does, in the review. Every prompt that is sent is written to the console of the browser (a collapsed group, "Prompt sent to the AI model ..."), so that it can be read |
| Review | Generated text starts as a draft. Each block is a card with badges for its state (Draft, Approved or Editing) and the buttons Approve, Edit and Remove below the text; a notice above the blocks counts what is left to approve and approves or discards all of it at once. A block that is being written shows a progress bar. A PDF only includes approved text. The "AI" badge marks drafts only: an approved block, the preview and the printed report do not show it, nor the badges and buttons |
| PDF export | Export, PDF report has the service make the PDF and saves it as `report-name_2026-10-04.pdf`, see [below](#the-pdf-export). The report and its approved text are posted to `POST /export/pdf`; the file looks as the report does in Preview, with the real data, and has no widget cut by a page break |
| CSV and PNG export | The buttons show progress and the name of the file, but create nothing |
| Saved reports | Kept by the service (`GET`, `POST`, `PUT` and `DELETE /reports`, `js/data/saved-reports.js`), so they are there after a reload and for everyone who works in the realm, see [below](#saved-reports). The studio opens with an empty report. A saved report keeps its time frame, widgets, answers to the two questions and schedule, but not the generated text. Opening or starting another report, or leaving the page, with changes that are not saved asks first. Delete removes the saved report that is open, after a question |
| Schedule | A dialog sets when the report is made by itself, in OpenRemote's own scheduler (`or-scheduler`: once, or repeating every so many days, weeks, months or years, on days of the week or of the month, until a date or for a number of times), the report admin, whose email address is required and who gets a reminder on every day the report is made, to check it first, who gets the report by email, with which subject and message (with the placeholders `{report}`, `{period}` and `{date}`, filled in for every report) and as which files, and shows the next reports with the subject of the next email. When is an event of OpenRemote's calendar (`start`, `end` and a recurrence rule), the format that the manager uses. It is kept with the saved report, by the service; nothing is made or sent |

What the live data looks like on the page:

- An attribute without a value shows a dash in a table and an image. A KPI and a gauge show "NaN", as in Insights.
- OpenRemote only stores the history of attributes that have the `storeDataPoints` meta item, and some have stored
  nothing yet. A chart of attributes without data points in the time frame says so.
- Units are those of the attribute, or else those of its type in the asset model, written with OpenRemote's symbols
  (`js/data/units.js`): the parts `litre`, `per` and `hour` give `l/h`.
- The attribute picker and the asset selector show the asset tree of the realm. They read all assets of the realm when
  they open, which is what the tree does when a realm has fewer than 1,000 assets.

Printing the page (Ctrl+P) prints the report on A4 landscape, scaled to the width of the page, as it is in Preview: the
cover, the introduction and the findings, the widgets, their descriptions and the conclusion one after the other. It
leaves out the controls (the toolbar, the sidebar, the download buttons of the widgets and the buttons of a table) and
the text that is not approved. The grid puts every widget at a fixed place, so a page break can still cut through a
widget when you print the page yourself; the PDF export does not.

## The PDF export

Export, PDF report posts the report to the service (`POST /export/pdf`, see the [service
README](../report-service/README.md#pdf-export)) and saves what comes back. `pdfRequest` in `js/model/exports.js` makes
the request: the report as it is on the page, with only the generated text that is approved (the author is asked about
drafts first), and the width that the report has in Preview (`previewWidth` in `js/ui/paper.js`: the inside of the
paper, which is the same when the report is being edited and the sidebar takes room). The file is named by
`exportFileName`, from the name of the report and the moment it is made for.

The service has a headless browser open `render.html`, which is this page again without the toolbar and the sidebar;
`js/render.js` starts it. Before the page starts, the browser sets `window.reportRenderRequest` to
`{ width, report, token }`: the request, the width in pixels that the report has in Preview, which is also the width
of its window, and the access token of the user, which the page sends with its calls to the service, as this page does
(there is none when the service needs no login). The export asks for the PDF with a token that is valid for at least
70 seconds, longer than the service may take to make it (`postForFile` in `js/data/service-client.js`). The page turns
the request into the state of a report (`stateOfPdfRequest`), shows it as in Preview, and waits until the widgets have
their data and are drawn: nothing was fetched or loading for 300 ms. Then it puts the report on the pages and sets
`window.reportRenderResult = { scale }`, or `{ error }` when it cannot draw the report. The browser prints the page at
that scale, which makes the layout as wide as the paper. The PDF therefore looks as the report does in Preview, with the
same proportions between the text, the charts and the widgets, and with 2 pixels to every pixel of a chart so that it
stays sharp. What is left out is what cannot be used on paper: the toolbar, the download buttons of the widgets and the
buttons of a table (its count of rows stays).

The report is printed as one flow, as it is in Preview, and only where a page break would cut a part is that part moved
to the next page. `placeOnPages` in `js/model/pages.js` decides where the parts go, and `placeOnPaper` in `js/render.js`
moves them: the cover, each block of text (the introduction and the findings above the widgets, the conclusion at the
end), each widget, and each description (the heading goes with the first one). A
part that would cross the bottom of a page goes to the top of the next page, together with every part below it in its
column, and a part never goes to an earlier page than the one before it in reading order, so the report reads in the
order it was built. A part that is taller than a page cannot be kept whole; it starts on a page of its own. The line at
the end of the report is not left alone on a page: the lowest parts keep room for it. If a part is cut all the same, the
page logs it, and the service logs that as a warning.

The print rules of `css/app.css` decide what is on the paper, for the PDF and for Ctrl+P alike: the page has margins of
10 mm instead of the padding of the paper, the controls are left out, and generated text that is not approved is left
out. Everything else is styled as it is on the screen.

## Saved reports

Save (also Ctrl+S, and Save in the schedule dialog) sends the setup of the report to the service (`reportOf` in
`js/state.js`: name, time frame, template, answers for the AI and schedule), and the Saved reports menu lists what the
service has for the realm and opens a report from it, and Delete removes the saved report that is open
(`js/ui/saved-reports.js`).

- A saved report is the report with an ID that the service gave it, not a name. The page remembers which saved report is
  open (`state.reportId`), so Save puts the report over that one, also after it was renamed, and never adds a copy. A
  report that was never saved is added, and so is one whose saved report was removed from the service in the meantime.
  Names are unique within a realm, ignoring case: a name that is taken is refused with a message and nothing is saved,
  so the author gives the report another name.
- The time frame is saved as what it is, such as the last 30 days, and not as dates. Opening a report makes it for the
  moment of that day (`loadReport` in `js/state.js`, also when the page has been open for a month), and the widgets read
  their data again. `?asOf=` still fixes the moment.
- Generated text is not saved: it is about the figures of the day it was written for, so the author writes it again for
  the new days. Nor is the selection of a widget or the mode (Edit or Preview).
- Saving and opening are done one at a time, so that the answer of one cannot land on a report that was started or
  opened in the meantime. A message says what happened, also when the service refuses or cannot be reached; a report
  that was not saved stays as it is on the page. When the list of saved reports cannot be read as the page starts, the
  menu says so and offers to try again.
- What the service gives is checked before it is shown (`savedReport` in `js/data/saved-reports.js`): a report in a time
  frame that this version does not know is refused, and answers or a schedule that are missing are filled in.
- Changes that are not saved: the state keeps the report as it was last saved, opened or started, and
  `hasUnsavedChanges` in `js/state.js` says whether the report differs from it in what Save keeps (name, time frame,
  widgets and their settings, answers for the AI, schedule). The generated text, the selection and the mode are not
  part of it, and a report without a widget has nothing that Save could keep, so it is never warned about. What counts
  as saved is what was sent to the service, so a change made while the report is being saved is still not saved.
  Opening a saved report or starting a new one asks first when the report has such changes (`chooseSavedReport` in
  `js/ui/saved-reports.js`): Save and continue saves it and then goes on, and does not go on when the save fails, for
  example because the name is taken; Discard changes goes on without saving; Cancel, or Escape, stays.
- Leaving the page (closing the tab, reloading it, going to another address) with such changes makes the browser ask
  whether to stay or to leave (`warnBeforeLeaving`), in its own words, which a page cannot change: the author stays and
  saves, or leaves and loses the changes. Inside the manager the studio is a frame that the manager takes away when the
  author goes to another tab or to another realm, and a page cannot ask anything then, so nothing is asked in that case.
- Delete (next to Save) removes the saved report that is open. It asks first, in OpenRemote's confirm dialog in its
  error theme, as the manager does for an Insights dashboard: "Are you sure?", and that this will delete the report
  permanently, for everyone who works in the realm. On Delete the page calls `DELETE /reports/{id}` (`deleteCurrent`),
  reads the list again, so that the report is gone from it and cannot be opened, and puts a new report in its place on
  the page. A report that the service does not have any more is as good as deleted; any other failure is a message, and
  the report stays. A report that was never saved has nothing to delete, so the button is disabled. It is done one at a
  time with saving and opening, like those.
- A saved report has no author: it is shared by everyone in the realm, as OpenRemote decided, and anyone who may save
  reports (the role `write:services`) can change or delete it for all the others. The menu lists only the reports whose
  data the user may read in full; the service decides that (see "Who sees a report" in the
  [service README](../report-service/README.md#saved-reports)).

**Who may change the reports.** As Insights for a user without the role `write:insights`, a user without the role
`write:services` only looks at the reports: the page knows it from the login (`logIn` in `js/data/login.js` gives
whether the user has the role of the manager's client) and keeps the report in Preview (`setReadOnly` in
`js/state.js`). The toolbar then has no Edit, Save, Delete, Schedule or Generate text, the name cannot be changed, the
menu of the saved reports has no New report, and Ctrl+S does nothing; the time frame can still be chosen and the report
exported as a PDF. What changes on the page then cannot be saved, so it is never warned about. The service refuses the
changes of such a user too (`403`), whatever the page shows.

## Layout

- `index.html`, `render.html`, `css/app.css` - the page, the page that the service prints to make a PDF, and their
  styles. `css/app.css` is read after `vendor/or-theme.css` and gets its colours, font and radii from that theme.
  The import map points `lit` to `vendor/lit.js`, and the components of OpenRemote to the files that stand in for its
  core, model and icons and to the bundle of the library.
- `js/main.js` - starts the page; `js/render.js` starts the page that is printed. `js/state.js` - the report (its name,
  time frame and template, the generated text, which saved report is open, what the saved reports are called and what
  the report was when it was last saved) and the actions that change it, as pure functions.
- `js/builder/` - the dashboard builder, see above. `js/ui/builder.js` connects it to the state: the builder elements
  get copies of the template, and their events change the state.
- `js/data/` - what the page knows of OpenRemote: the realm of the address (`realm.js`), the login (`login.js`), the
  calls to the report service (`service-client.js`), the assets and data points that the widgets ask for
  (`asset-service.js`), the asset model (`asset-model.js`), the colour and logo of the realm (`branding.js`), the saved
  reports (`saved-reports.js`), the model that writes the text and the call that has it written (`ai-service.js`), the
  unit symbols, the time windows, and the context of the report (its realm, moment and time frame) that the widgets
  read when they fetch data.
- `js/model/` - the report apart from the page: time frames, statistics, the figures of the widgets for the text
  (`report.js`), the questions and switches for the AI (`instructions.js`), the prompt they make (`prompt.js`),
  the schedule (`schedule.js`, which finds the dates of a repeat with `vendor/rrule.js`), formatting, the file names and
  the request for a PDF (`exports.js`), and the pages of a printed report (`pages.js`).
- `js/ui/` - the page around the builder: the toolbar, the paper (the cover, the introduction and the findings above
  the widgets, the widget descriptions and the conclusion below them), the review blocks, saving and opening reports
  (`saved-reports.js`), menus, dialogs (a question, the schedule, and the instructions for the AI), messages and icons,
  and the message for a page that cannot start. `js/dom.js` has the helpers they build the page with; nothing is built
  with `innerHTML`.
- `js/kit/` - what the components of OpenRemote find in the page: its core and its model (`core.js`, `model.js`), its
  element and its icon (`or-element.js`, `or-icon.js`), the texts (`texts.js`, `i18n.js`) and the icons
  (`mdi-icons.js`) of the page. An icon that the page does not have shows as the icon of an unknown type.
- `vendor/` - third-party libraries, OpenRemote's components, theme and font included. `test/` - the tests.

## Test

```
npm test
```

Uses the built-in test runner of Node.js (developed with Node 24); there is nothing to install. The tests cover the
state, the report model, the prompt and what becomes of its answer, the schedule, the request for a PDF, the placing
of widgets on pages, the data layer (also the asset queries of the tree, the core that the components of OpenRemote
ask, and the call that has the text written), the login (with a fake of Keycloak's adapter), the saved reports
(saving, opening, a time frame that moves on, a report that is saved again, deleting one, changes that are not
saved), and the parts of the builder that need no browser: time windows, the
keys, and the widget types with their default configs.
The data layer is tested against a fake of the service (`test/helpers/service.js`) that has the asset model, the look of
the realm and a few assets in the JSON that the service gives, with generated data points, saved reports that it
keeps in memory with the rules of the service, and a model that writes the same text for every prompt; it records
every call. `test/helpers/` also
has the report that the tests of the report and the state use. The modules that need a browser are checked for valid
syntax only. That includes `js/ui/saved-reports.js` (one thing at a time, the messages, the menu of saved reports, the
questions about unsaved changes and about deleting), so a change there has to be tried in a browser against the
service.

## Towards the real thing

- The numbers of a generated text are checked against the figures of the prompt, and a text with a number that is
  not among them is marked in the review. Until then the author checks them.
- The CSV and PNG buttons (`mockExport` in `js/ui/export.js`) become real exports; the charts are components of
  OpenRemote that keep their ECharts and Chart.js charts to themselves, so an image of one is a picture of the canvas.
- The saved reports are a file for each report on the machine of the service. They are not tied to a user, although
  the service knows who saves them now. A template is the same JSON as an Insights
  dashboard.
- A schedule is stored by the service with its report already. A job in the service makes the report when it is due and
  mails it and the reminder to the report admin, which needs a mail server and a time zone for the schedule (the
  dialog uses the one of the browser, and the rule is about the wall clock of that zone, also when summer time
  starts). The start of the event is when the first report is made; its end is not used. Whether the report waits for
  the admin before it goes out is still to be decided. Generated text has nobody to approve it when nobody is there, so
  it has to stay out of a scheduled report or go out marked as a draft; that is still to be decided.
- The service gives every point of a range, at most 100,000, to the line chart, which thins them out itself. The
  manager could do that as well (it has a query for it), which would send far less for a long time frame of an
  attribute that changes often.
- The asset tree reads all assets of a realm at once, which the manager's tree does as well below 1,000 assets. For a
  larger realm the service would need to answer queries by parent, with an offset and a limit.
- If Report Studio becomes part of the manager's own UI, it can use `@openremote/or-dashboard-builder` itself instead
  of this port.
