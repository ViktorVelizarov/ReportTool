import assert from "node:assert/strict";
import { test } from "node:test";

import { ReportContext } from "../js/data/report-context.js";
import { Runs } from "../js/data/runs.js";
import { ServiceClient } from "../js/data/service-client.js";
import { approvedText } from "../js/model/exports.js";
import { failureReason } from "../js/model/format.js";
import {
  runIdOf,
  runLink,
  runOutcome,
  runTitle,
  sameReport,
  sendProblem,
  showsReport,
  waitingLink,
  waitingSummary,
} from "../js/model/review.js";
import {
  approveAllBlocks,
  approveBlock,
  editBlock,
  finishGenerating,
  initialState,
  jsonCopy,
  loadReport,
  removeAllBlocks,
  removeBlock,
  setInstructions,
  setName,
  setPeriod,
  setTemplate,
  startGenerating,
} from "../js/state.js";
import { REPORT } from "./helpers/report.js";

process.env.TZ = "UTC";

/** When the page is opened from the link, a day after the moment of the run. */
const NOW = Date.parse("2026-10-05T15:30:00Z");

/** The moment of the run: 08:00 on Sunday 4 October 2026 in Amsterdam. */
const RUN_AT = Date.parse("2026-10-04T06:00:00Z");

/** The report template of the run, as the service gives it: JSON. */
const SAVED = jsonCopy({
  id: "report-1",
  name: REPORT.name,
  periodId: REPORT.periodId,
  template: REPORT.template,
  instructions: { subject: "The irrigation.", focus: "Low tanks.", beyondWidgets: true, previousPeriod: true },
  schedule: null,
  updatedAt: Date.parse("2026-10-01T09:00:00Z"),
});

const TEXT = {
  introduction: "Introduction.",
  findings: "Findings.",
  descriptions: { "irrigation-1": "About the flow." },
  conclusion: "Conclusion.",
};

/** The page as the link opens it: the report template of the run, as of the moment of the run. */
const opened = () => loadReport(initialState(NOW), SAVED, RUN_AT);

/** The page with the text written for the report, which is all draft. */
function withText() {
  const writing = startGenerating(opened());
  return finishGenerating(writing, writing.ai.run, TEXT);
}

test("the link in the email names the run to check", () => {
  assert.equal(runIdOf({ search: "?realm=smartcity&run=8a1f6c84" }), "8a1f6c84");
  assert.equal(
    runIdOf({ search: "?run=8a1f6c84" }),
    "8a1f6c84",
    "the link of a super user names the realm in its path"
  );
  assert.equal(runIdOf({ search: "?realm=smartcity" }), undefined);
  assert.equal(runIdOf({ search: "?run=" }), undefined);
});

test("a report that waits for approval opens the page for its run, and the check links back to the page", () => {
  const forTheRealm = { href: "https://example.com/services/report-studio/?realm=smartcity&t=1765" };
  const run = runLink(forTheRealm, "8a1f6c84");
  assert.equal(run, "https://example.com/services/report-studio/?realm=smartcity&t=1765&run=8a1f6c84");
  assert.equal(runIdOf(new URL(run)), "8a1f6c84");
  assert.equal(waitingLink({ href: run }), forTheRealm.href);
  const forASuperUser = { href: "https://example.com/services/report-studio/smartcity?t=1765" };
  assert.equal(
    runLink(forASuperUser, "8a1f6c84"),
    "https://example.com/services/report-studio/smartcity?t=1765&run=8a1f6c84",
    "the realm of a super user is in the path"
  );
});

test("a report that waits is named with the days of its time frame as of the moment of its run", () => {
  assert.equal(
    runTitle({ name: "Weekly energy", periodId: "last7" }, Date.parse("2026-12-14T07:00:00Z")),
    "“Weekly energy” for 7 Dec – 14 Dec 2026"
  );
});

test("the button of the reports that wait for approval says how many wait", () => {
  assert.equal(waitingSummary(1), "1 scheduled report waits for approval: open one to check its text");
  assert.equal(waitingSummary(31), "31 scheduled reports wait for approval: open one to check its text");
});

test("the page shows the report of the run until the report changes or another one is opened", () => {
  assert.ok(showsReport(opened(), SAVED, RUN_AT));
  assert.ok(showsReport(withText(), SAVED, RUN_AT), "with its text");
  const answers = { ...SAVED.instructions, focus: "The tanks of the north field." };
  assert.ok(showsReport(setInstructions(opened(), answers), SAVED, RUN_AT), "other answers only lead to other text");

  const moved = jsonCopy(REPORT.template);
  moved.widgets[0].gridItem.x += 1;
  for (const [changed, what] of [
    [setName(opened(), "Weekly irrigation"), "another name"],
    [setPeriod(opened(), "last30"), "another time frame"],
    [setTemplate(opened(), moved), "a widget that moved"],
    [loadReport(opened(), SAVED, NOW), "made for another moment"],
    [loadReport(opened(), { ...SAVED, id: "report-2" }, RUN_AT), "another report"],
  ]) {
    assert.ok(!showsReport(changed, SAVED, RUN_AT), what);
  }
});

test("a report template that was saved again without changes is the same report", () => {
  assert.ok(sameReport(SAVED, { ...SAVED, updatedAt: NOW, instructions: { subject: "", focus: "" } }));
  assert.ok(!sameReport(SAVED, { ...SAVED, periodId: "last30" }));
});

test("the report can be sent once its text is written and every block is approved, edited or removed", () => {
  assert.equal(sendProblem(null, false), "The text is not written yet.");
  assert.equal(sendProblem(startGenerating(opened()).ai, false), "The text is being written.");
  const written = withText();
  assert.equal(sendProblem(written.ai, true), "Approve, edit or remove 4 text blocks first.");
  assert.equal(sendProblem(startGenerating(written).ai, true), "The text is being written.", "written again");

  const checked = removeBlock(approveBlock(approveBlock(written, "introduction"), "findings"), "desc:irrigation-1");
  assert.equal(sendProblem(checked.ai, true), "Approve, edit or remove the last text block first.");
  const edited = approveBlock(editBlock(checked, "conclusion", "All tanks were full."), "conclusion");
  assert.equal(sendProblem(edited.ai, true), null);
  assert.deepEqual(approvedText(edited.ai), {
    introduction: "Introduction.",
    findings: "Findings.",
    conclusion: "All tanks were full.",
  });
  assert.equal(sendProblem(approveAllBlocks(written).ai, true), null);
  assert.equal(sendProblem(removeAllBlocks(written).ai, true), null, "without text, once it was written");
});

test("the page says how far a run that was made got, and who approved its text", () => {
  assert.deepEqual(runOutcome({ state: "sent", error: null, approvedBy: "anna" }), {
    tone: "ok",
    text: "The report was sent to its recipients, after anna approved its text, and kept under Saved reports.",
  });
  assert.deepEqual(runOutcome({ state: "made", error: "The email could not be sent: 535 Authentication failed" }), {
    tone: "warning",
    text: "The report was kept under Saved reports, but not emailed. The email could not be sent: 535 Authentication failed.",
  });
  assert.deepEqual(runOutcome({ state: "made", error: null, approvedBy: "anna" }), {
    tone: "warning",
    text: "The report was kept under Saved reports, after anna approved its text, but not emailed, as email is not set up.",
  });
  assert.deepEqual(runOutcome({ state: "failed", error: "The PDF could not be made: the browser stopped." }), {
    tone: "error",
    text: "The report could not be made. The PDF could not be made: the browser stopped.",
  });
  assert.equal(runOutcome({ state: "waiting" }), null);
});

test("the runs that wait are listed, and one is opened and sent, for the realm of the report", async () => {
  const calls = [];
  ServiceClient.fetch = async (url, init) => {
    calls.push([init?.method ?? "GET", url, init?.body && JSON.parse(init.body)]);
    return { ok: true, status: 200, json: async () => ({ id: "run-1", state: "sent" }) };
  };
  ReportContext.realm = "smartcity";

  await Runs.waiting();
  await Runs.open("run-1");
  await Runs.send("run-1", { introduction: "Introduction." }, SAVED.updatedAt);

  assert.deepEqual(calls, [
    ["GET", "/runs?realm=smartcity", undefined],
    ["GET", "/runs/run-1?realm=smartcity", undefined],
    [
      "POST",
      "/runs/run-1/send?realm=smartcity",
      { text: { introduction: "Introduction." }, updatedAt: SAVED.updatedAt },
    ],
  ]);
});

test("the reason of a failure follows a colon in lower case", () => {
  assert.equal(
    failureReason(new Error("The report service cannot be reached")),
    "the report service cannot be reached"
  );
  assert.equal(failureReason(new Error("the report was made already")), "the report was made already");
});
