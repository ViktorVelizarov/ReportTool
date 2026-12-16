import assert from "node:assert/strict";
import { test } from "node:test";

import { WIDGET_SPECS } from "../js/builder/service/widget-specs.js";
import { exportFileName } from "../js/model/exports.js";
import { formatRange } from "../js/model/format.js";
import {
  instructionsComplete,
  instructionsOf,
  newInstructions,
  QUESTIONS,
  SWITCHES,
} from "../js/model/instructions.js";
import { resolvePeriod } from "../js/model/periods.js";
import { NOW } from "./helpers/service.js";
import { buildTemplate, ref } from "./helpers/templates.js";

process.env.TZ = "UTC";

// --- periods ---

test("rolling periods end at the last full hour", () => {
  const now = new Date(NOW);

  const last7 = resolvePeriod("last7", now);
  assert.equal(last7.label, "Last 7 days");
  assert.equal(last7.end.toISOString(), "2026-10-04T15:00:00.000Z");
  assert.equal(last7.start.toISOString(), "2026-09-27T15:00:00.000Z");
  assert.equal(resolvePeriod("last90", now).start.toISOString(), "2026-07-06T15:00:00.000Z");
});

test("calendar periods cover whole months and quarters", () => {
  const now = new Date(NOW);

  const month = resolvePeriod("lastMonth", now);
  assert.equal(month.start.toISOString(), "2026-09-01T00:00:00.000Z");
  assert.equal(month.end.toISOString(), "2026-09-30T23:59:59.999Z");

  const quarter = resolvePeriod("lastQuarter", now);
  assert.equal(quarter.start.toISOString(), "2026-07-01T00:00:00.000Z");
  assert.equal(quarter.end.toISOString(), "2026-09-30T23:59:59.999Z");
});

test("calendar periods reach back across the new year", () => {
  const january = resolvePeriod("lastMonth", new Date("2026-01-15T12:00:00Z"));
  assert.equal(january.start.toISOString(), "2025-12-01T00:00:00.000Z");
  assert.equal(january.end.toISOString(), "2025-12-31T23:59:59.999Z");

  const february = resolvePeriod("lastQuarter", new Date("2026-02-10T12:00:00Z"));
  assert.equal(february.start.toISOString(), "2025-10-01T00:00:00.000Z");
  assert.equal(february.end.toISOString(), "2025-12-31T23:59:59.999Z");
});

test("an unknown period is rejected", () => {
  assert.throws(() => resolvePeriod("last1000"), /Unknown period/);
});

// --- format ---

test("a range shows the year once, or twice when it spans two years", () => {
  const range = (from, to) => formatRange(new Date(`${from}T00:00:00Z`), new Date(`${to}T00:00:00Z`));

  assert.equal(range("2026-09-28", "2026-10-04"), "28 Sept – 4 Oct 2026");
  assert.equal(range("2025-12-01", "2026-01-31"), "1 Dec 2025 – 31 Jan 2026");
  assert.equal(
    formatRange(new Date("2026-11-21T00:00:00Z"), new Date("2026-11-21T23:59:59.999Z")),
    "21 Nov 2026",
    "a range within a day is that day"
  );
});

// --- export names ---

test("file names are made of the report name and the date; a report without a name is called report", () => {
  assert.equal(exportFileName("Weekly grid report", NOW, "pdf"), "weekly-grid-report_2026-10-04.pdf");
  assert.equal(exportFileName("  ", NOW, "csv"), "report_2026-10-04.csv");
});

test("names lose accents and anything that is not safe in a file name", () => {
  assert.equal(exportFileName('Café – Q3 / "Netherlands"!', NOW, "pdf"), "cafe-q3-netherlands_2026-10-04.pdf");
  assert.equal(exportFileName("../../etc/passwd", NOW, "csv"), "etc-passwd_2026-10-04.csv");
});

// --- templates ---

test("a template is made from a short description, with the default config of each widget type", () => {
  const description = [{ type: "kpi", name: "Load", box: [1, 2, 3, 4], config: { attributeRefs: [ref("a", "b")] } }];
  const template = buildTemplate("t", description);

  assert.equal(template.id, "t");
  assert.equal(template.columns, 12);
  assert.equal(template.screenPresets[0].scalingPreset, "WRAP_TO_SINGLE_COLUMN");
  const [widget] = template.widgets;
  assert.equal(widget.id, "t-1");
  assert.equal(widget.displayName, "Load");
  assert.equal(widget.widgetTypeId, "kpi");
  assert.deepEqual(widget.gridItem, {
    id: "t-1",
    x: 1,
    y: 2,
    w: 3,
    h: 4,
    minW: 1,
    minH: 1,
    noResize: false,
    noMove: false,
    locked: false,
  });
  assert.deepEqual(widget.widgetConfig, {
    ...WIDGET_SPECS.kpi.getDefaultConfig(),
    attributeRefs: [{ id: "a", name: "b" }],
  });

  widget.widgetConfig.attributeRefs[0].id = "changed";
  assert.equal(description[0].config.attributeRefs[0].id, "a", "the template has its own copy of the config");
  assert.deepEqual(buildTemplate("t", description).widgets[0].widgetConfig.attributeRefs, [{ id: "a", name: "b" }]);
});

// --- instructions for the AI ---

test("the AI is asked only when both questions are answered", () => {
  assert.equal(instructionsComplete({ subject: "It shows the flow.", focus: "Drops." }), true);
  assert.equal(instructionsComplete({ subject: "It shows the flow.", focus: " \n" }), false);
  assert.equal(instructionsComplete({ subject: "", focus: "Drops." }), false);
  assert.equal(instructionsComplete(newInstructions()), false);
  assert.deepEqual(
    [...QUESTIONS, ...SWITCHES].map((item) => item.id),
    Object.keys(newInstructions())
  );
});

test("the switches are on unless they are off, and the answers are kept without the spaces around them", () => {
  assert.deepEqual(newInstructions(), { subject: "", focus: "", beyondWidgets: true, previousPeriod: true });
  assert.deepEqual(instructionsOf({ subject: " Flow ", focus: 7, beyondWidgets: false, previousPeriod: "no" }), {
    subject: "Flow",
    focus: "",
    beyondWidgets: false,
    previousPeriod: true,
  });
  assert.deepEqual(
    instructionsOf({ subject: "Flow", focus: "Drops", extra: 1 }),
    { subject: "Flow", focus: "Drops", beyondWidgets: true, previousPeriod: true },
    "nothing else is kept"
  );
});
