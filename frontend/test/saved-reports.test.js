import assert from "node:assert/strict";
import { beforeEach, test } from "node:test";

import { ReportContext } from "../js/data/report-context.js";
import { SavedReports } from "../js/data/saved-reports.js";
import { ServiceClient } from "../js/data/service-client.js";
import { pdfRequest } from "../js/model/exports.js";
import { resolvePeriod } from "../js/model/periods.js";
import { newSchedule } from "../js/model/schedule.js";
import { DAY } from "../js/model/time.js";
import {
  hasUnsavedChanges,
  initialState,
  jsonCopy,
  loadReport,
  removeWidget,
  reportOf,
  reportSaved,
  setInstructions,
  setName,
  setPeriod,
  setSchedule,
  setTemplate,
} from "../js/state.js";
import { REPORT } from "./helpers/report.js";
import { installFakeService, NOW, PDF_TEXT, REALM } from "./helpers/service.js";

process.env.TZ = "UTC";

let calls;

beforeEach(() => {
  calls = installFakeService();
  ReportContext.realm = REALM;
});

/** The state with the test report open, as if the author had built it. */
const withReport = () =>
  setTemplate({ ...initialState(NOW), name: REPORT.name, periodId: REPORT.periodId }, REPORT.template);

/** Saves the state as a new report, opens it again, and gives the state with it open, as the page does. */
async function saveAndOpen(state) {
  const saved = await SavedReports.add(reportOf(state));
  return loadReport(reportSaved(state, saved.id, reportOf(state)), await SavedReports.open(saved.id), state.asOf);
}

test("the report templates of the realm are asked from the service, by the realm of the report", async () => {
  assert.deepEqual(await SavedReports.list(), []);

  ReportContext.realm = undefined;
  await SavedReports.list();

  assert.deepEqual(calls, ["/reports?realm=manufacturer", "/reports"]);
});

// --- AC1: a report is saved under a name, appears in the list, and can be opened ---

test("a report template is in the list by its name, and opens with everything it was saved with", async () => {
  const schedule = { ...newSchedule(), recipients: ["ops@example.com"] };
  const state = setSchedule(
    setInstructions(withReport(), { subject: "The irrigation.", focus: "Low tanks." }),
    schedule
  );

  const saved = await SavedReports.add(reportOf(state));

  assert.deepEqual(calls, ["POST /reports?realm=manufacturer"]);
  assert.equal(saved.name, "Irrigation report");
  assert.deepEqual(await SavedReports.list(), [saved]);
  assert.deepEqual(await SavedReports.open(saved.id), {
    id: saved.id,
    ...jsonCopy(reportOf(state)),
    updatedAt: saved.updatedAt,
  });
});

test("a report that is opened is the report that is open, with its widgets, time frame and name", async () => {
  const state = setPeriod(setName(withReport(), "Quarterly irrigation"), "lastQuarter");

  const opened = await saveAndOpen(state);

  assert.equal(opened.name, "Quarterly irrigation");
  assert.equal(opened.periodId, "lastQuarter");
  assert.deepEqual(opened.template, jsonCopy(state.template));
  assert.ok(opened.reportId);
});

test("the report templates of one realm are not those of another", async () => {
  await SavedReports.add(reportOf(withReport()));

  ReportContext.realm = "smartcity";
  assert.deepEqual(await SavedReports.list(), []);

  assert.deepEqual(calls.slice(1), ["/reports?realm=smartcity"]);
});

// --- AC2: a relative time frame is made for the new days ---

test("a report template keeps its time frame as a relative one and no dates", async () => {
  const opened = await SavedReports.open((await SavedReports.add(reportOf(setPeriod(withReport(), "last30")))).id);

  assert.equal(opened.periodId, "last30");
  assert.deepEqual(
    Object.keys(opened),
    ["id", "name", "periodId", "template", "instructions", "schedule", "updatedAt"],
    "no days: only when it was saved"
  );
});

test("opened a month later, a report with the last 30 days is made for the 30 days before that day", async () => {
  const state = setPeriod(withReport(), "last30");
  const saved = await SavedReports.add(reportOf(state));
  const aMonthLater = NOW + 31 * DAY;

  const opened = loadReport(initialState(NOW), await SavedReports.open(saved.id), aMonthLater);

  const before = resolvePeriod(state.periodId, new Date(state.asOf));
  const after = resolvePeriod(opened.periodId, new Date(opened.asOf));
  assert.equal(after.start.getTime() - before.start.getTime(), 31 * DAY);
  assert.equal(after.end.getTime() - before.end.getTime(), 31 * DAY);
  assert.equal(after.end.getTime() - after.start.getTime(), 30 * DAY, "it is still the last 30 days");
});

test("a calendar month is the one before the day it is opened on", async () => {
  const state = setPeriod(withReport(), "lastMonth");
  const saved = await SavedReports.add(reportOf(state));

  const inOctober = loadReport(state, await SavedReports.open(saved.id), Date.parse("2026-10-15T12:00:00Z"));
  const inNovember = loadReport(state, await SavedReports.open(saved.id), Date.parse("2026-11-15T12:00:00Z"));

  assert.equal(resolvePeriod(inOctober.periodId, new Date(inOctober.asOf)).start.getMonth(), 8, "September");
  assert.equal(resolvePeriod(inNovember.periodId, new Date(inNovember.asOf)).start.getMonth(), 9, "October");
});

// --- AC3: an opened report that is saved again is updated, not duplicated ---

test("a report that is opened and saved again after a change is replaced and not duplicated", async () => {
  const opened = await saveAndOpen(withReport());
  const changed = removeWidget(opened, "irrigation-1");
  calls.length = 0;

  const saved = await SavedReports.replace(changed.reportId, reportOf(changed));

  assert.deepEqual(calls, [`PUT /reports/${opened.reportId}?realm=manufacturer`]);
  assert.equal(saved.id, opened.reportId);
  assert.equal((await SavedReports.list()).length, 1);
  assert.equal((await SavedReports.open(opened.reportId)).template.widgets.length, 6);
});

test("a report that is renamed and saved is the same report template with a new name", async () => {
  const opened = await saveAndOpen(withReport());
  const renamed = setName(opened, "Quarterly irrigation");

  const saved = await SavedReports.replace(renamed.reportId, reportOf(renamed));

  assert.equal(saved.id, opened.reportId);
  assert.deepEqual(
    (await SavedReports.list()).map((report) => report.name),
    ["Quarterly irrigation"]
  );
});

test("a new report with the name of a report template is refused, whatever the case and the spaces", async () => {
  const opened = await saveAndOpen(withReport());

  await assert.rejects(
    SavedReports.add(reportOf(setName(initialState(NOW), "irrigation REPORT"))),
    (error) => error.status === 409
  );
  await assert.rejects(
    SavedReports.add({ ...reportOf(withReport()), name: " Irrigation report " }),
    (error) => error.status === 409
  );
  assert.deepEqual(
    (await SavedReports.list()).map((report) => report.id),
    [opened.reportId]
  );
});

test("a report template that is renamed to the name of another one is refused", async () => {
  const first = await saveAndOpen(withReport());
  const second = await saveAndOpen(setName(withReport(), "Other"));

  await assert.rejects(
    SavedReports.replace(second.reportId, reportOf(setName(second, "IRRIGATION report"))),
    (error) => error.status === 409 && error.message === "a report with this name exists already"
  );
  assert.deepEqual(
    (await SavedReports.list()).map((report) => report.name),
    ["Irrigation report", "Other"]
  );
  assert.notEqual(first.reportId, second.reportId);
});

test("a report template that is not there is an error with the status of the service", async () => {
  await assert.rejects(SavedReports.open("no-such-report"), (error) => error.status === 404);
  await assert.rejects(SavedReports.replace("no-such-report", reportOf(withReport())), (error) => error.status === 404);
  assert.deepEqual(await SavedReports.list(), [], "saving over a report that is not there does not make one");
});

test("the id of a report is a part of the address as it is, also when it holds a slash", async () => {
  await assert.rejects(SavedReports.open("a/b"), (error) => error.status === 404);

  assert.deepEqual(calls, ["/reports/a%2Fb?realm=manufacturer"]);
});

// --- AC4: a report template is deleted from the list and from the service ---

test("a deleted report is no longer in the list, and it cannot be opened any more", async () => {
  const kept = await SavedReports.add(reportOf(setName(withReport(), "Weekly")));
  const removed = await SavedReports.add(reportOf(withReport()));
  calls.length = 0;

  await SavedReports.remove(removed.id);

  assert.deepEqual(calls, [`DELETE /reports/${removed.id}?realm=manufacturer`]);
  assert.deepEqual(
    (await SavedReports.list()).map((report) => report.id),
    [kept.id]
  );
  await assert.rejects(SavedReports.open(removed.id), (error) => error.status === 404);
  assert.equal((await SavedReports.open(kept.id)).name, "Weekly", "the other report is as it was");
});

test("a report that is deleted twice, or was never there, is a 404 that changes nothing", async () => {
  const saved = await SavedReports.add(reportOf(withReport()));
  await SavedReports.remove(saved.id);

  await assert.rejects(SavedReports.remove(saved.id), (error) => error.status === 404);
  await assert.rejects(SavedReports.remove("no-such-report"), (error) => error.status === 404);
  assert.deepEqual(await SavedReports.list(), []);
});

test("only a report of the realm of the page is deleted, and the name of a deleted report is free again", async () => {
  const saved = await SavedReports.add(reportOf(withReport()));

  ReportContext.realm = "smartcity";
  await assert.rejects(SavedReports.remove(saved.id), (error) => error.status === 404);
  ReportContext.realm = REALM;
  assert.equal((await SavedReports.list()).length, 1, "the report of the other realm was not deleted");

  await SavedReports.remove(saved.id);
  await SavedReports.add(reportOf(withReport())); // not a 409: the name is free again

  assert.deepEqual(
    (await SavedReports.list()).map((report) => report.name),
    ["Irrigation report"]
  );
});

test("the id of a report that is deleted is a part of the address as it is, also when it holds a slash", async () => {
  await assert.rejects(SavedReports.remove("a/b"), (error) => error.status === 404);

  assert.deepEqual(calls, ["DELETE /reports/a%2Fb?realm=manufacturer"]);
});

test("a report that the service cannot delete is an error with its message, and is still there", async () => {
  const saved = await SavedReports.add(reportOf(withReport()));
  const fake = ServiceClient.fetch;
  ServiceClient.fetch = async (url, init) =>
    init?.method === "DELETE"
      ? { ok: false, status: 500, json: async () => ({ error: "internal error" }) }
      : fake(url, init);

  await assert.rejects(
    SavedReports.remove(saved.id),
    (error) => error.status === 500 && error.message === "internal error"
  );

  assert.deepEqual(
    (await SavedReports.list()).map((report) => report.id),
    [saved.id]
  );
});

// --- AC5: changes that are not saved are known, so that the author can be warned about them ---

test("an opened report has no unsaved changes until it is changed, and saving it again ends them", async () => {
  const opened = await saveAndOpen(withReport());
  assert.equal(hasUnsavedChanges(opened), false, "what the service gives back is what was saved");

  const changed = removeWidget(opened, "irrigation-1");
  assert.equal(hasUnsavedChanges(changed), true);

  const report = reportOf(changed);
  const saved = await SavedReports.replace(changed.reportId, report);
  assert.equal(hasUnsavedChanges(reportSaved(changed, saved.id, report)), false);
});

// --- what the service gives ---

/** Makes the service answer with the JSON. */
function serviceGives(json) {
  ServiceClient.fetch = async () => ({ ok: true, status: 200, json: async () => structuredClone(json) });
}

const SAVED = { id: "report-1", name: "Weekly", periodId: "last7", template: { widgets: [] }, updatedAt: NOW };

test("a report template that lacks answers for the AI or a schedule gets none, as one of another version", async () => {
  const switchesOn = { beyondWidgets: true, previousPeriod: true };
  serviceGives(SAVED);
  assert.deepEqual(await SavedReports.open("report-1"), {
    ...SAVED,
    instructions: { subject: "", focus: "", ...switchesOn },
    schedule: null,
  });

  serviceGives({ ...SAVED, instructions: { subject: 5, focus: "Low tanks" }, schedule: ["daily"] });
  const opened = await SavedReports.open("report-1");
  assert.deepEqual(
    opened.instructions,
    { subject: "", focus: "Low tanks", ...switchesOn },
    "a report saved before there were switches has them on"
  );
  assert.equal(opened.schedule, null);

  serviceGives({ ...SAVED, instructions: { subject: "Flow", focus: "Drops", beyondWidgets: false } });
  assert.deepEqual((await SavedReports.open("report-1")).instructions, {
    subject: "Flow",
    focus: "Drops",
    beyondWidgets: false,
    previousPeriod: true,
  });

  const schedule = newSchedule();
  serviceGives({ ...SAVED, instructions: null, schedule });
  assert.deepEqual((await SavedReports.open("report-1")).schedule, schedule);
});

test("what is not a report that the page can show is refused, so that it cannot break the page", async () => {
  for (const json of [
    null,
    [],
    {},
    { ...SAVED, id: 1 },
    { ...SAVED, name: undefined },
    { ...SAVED, periodId: "last99" },
    { ...SAVED, periodId: undefined },
    { ...SAVED, template: null },
    { ...SAVED, template: {} },
    { ...SAVED, template: { widgets: {} } },
  ]) {
    serviceGives(json);
    await assert.rejects(SavedReports.open("report-1"), /The report template is not valid/, JSON.stringify(json));
  }
});

// --- Saved reports: the PDFs that were made of a report template ---

test("the PDF of a report template is kept with it, listed newest first and read again as a file", async () => {
  const saved = await SavedReports.add(reportOf(withReport()));
  const request = pdfRequest(withReport(), REALM, 1100);
  calls.length = 0;

  const pdf = await SavedReports.finish(saved.id, request);
  await SavedReports.finish(saved.id, { ...request, name: "Irrigation, again" });
  const finished = await SavedReports.finished(saved.id);
  const again = await SavedReports.finishedPdf(saved.id, finished[1].id);

  assert.equal(await pdf.text(), PDF_TEXT);
  assert.deepEqual(
    finished.map(({ name, periodId, asOf }) => ({ name, periodId, asOf })),
    [
      { name: "Irrigation, again", periodId: REPORT.periodId, asOf: NOW },
      { name: REPORT.name, periodId: REPORT.periodId, asOf: NOW },
    ]
  );
  assert.equal(await again.text(), PDF_TEXT);
  const path = `/reports/${saved.id}/finished`;
  assert.deepEqual(calls, [
    `POST ${path}?realm=manufacturer`,
    `POST ${path}?realm=manufacturer`,
    `${path}?realm=manufacturer`,
    `${path}/${finished[1].id}?realm=manufacturer`,
  ]);
});

test("a saved report that the service does not have is an error with the status of the service", async () => {
  const saved = await SavedReports.add(reportOf(withReport()));

  await assert.rejects(
    SavedReports.finishedPdf(saved.id, "finished-9"),
    (error) => error.message === "saved report not found" && error.status === 404
  );
  await assert.rejects(SavedReports.finished("report-9"), (error) => error.status === 404);
});
