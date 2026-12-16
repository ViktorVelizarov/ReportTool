/**
 * A fake of the report service for the tests: the asset model, the look and a few assets of a realm in the JSON that
 * the service gives, data points that are generated from the time (one every full hour), report templates that it keeps
 * in memory, and a model that is set up and writes the same text for every report. Every call that the page makes is
 * recorded: the address, and for a call that sends something the method in front of it. It answers like the service
 * does, also with the errors, but it checks little: the tests look at the calls.
 */

import { ServiceClient } from "../../js/data/service-client.js";
import { readingOrder } from "../../js/model/pages.js";

const HOUR = 3_600_000;
const DAY = 24 * HOUR;

/** The moment of the current values of the assets; the history reaches back 100 days from it. */
export const NOW = Date.parse("2026-10-04T15:30:00Z");
const HISTORY_START = NOW - 100 * DAY;

export const REALM = "manufacturer";

export const IDS = {
  drip1: "5xl65BMWEKtRiEchVBkANS",
  drip2: "6PH7Ti0yKO9iQG8xeRMtSZ",
  sensor: "29ztI1P1kkwTJnLeMdsFL4",
  simulator: "56IumZ2fW9eSYOy3MQs8y2",
};

/** The model of the manager, as the service gives it (without the lists of meta items and value types). */
const ASSET_INFOS = [
  {
    assetDescriptor: { descriptorType: "asset", name: "IrrigationAsset", icon: "water-pump", colour: "3d85c6" },
    attributeDescriptors: [
      { name: "notes", type: "text" },
      { name: "flowWater", type: "positiveNumber", units: ["litre", "per", "hour"] },
      { name: "flowNutrients", type: "positiveNumber", units: ["litre", "per", "hour"] },
      { name: "tankLevel", type: "positiveNumber", units: ["litre"] },
      { name: "online", type: "boolean" },
      { name: "status", type: "text" },
      { name: "location", type: "GEO_JSONPoint" },
    ],
  },
  {
    assetDescriptor: { descriptorType: "asset", name: "SoilSensorAsset", icon: "water-percent", colour: "993333" },
    attributeDescriptors: [
      { name: "salinity", type: "number" },
      { name: "temperature", type: "number", units: ["celsius"] },
      { name: "location", type: "GEO_JSONPoint" },
    ],
  },
  {
    assetDescriptor: { descriptorType: "asset", name: "ElectricityProducerSolarAsset", icon: "white-balance-sunny" },
    attributeDescriptors: [{ name: "power", type: "number", units: ["kilo", "watt"] }],
  },
  {
    assetDescriptor: { descriptorType: "agent", name: "SimulatorAgent", icon: "cogs", colour: "000000" },
    attributeDescriptors: [{ name: "agentStatus", type: "connectionStatus" }],
  },
];

/** The look of the realm of the report, as the service gives it: the logo is an address of the service. */
export const BRANDING = { primaryColour: "#29ABE2", logo: "branding/logo?realm=manufacturer" };

/** The model that is set up to write the text of a report, as the service says it. */
export const AI_STATUS = { available: true, model: "writer-1", host: "ai.example.org", timeoutSeconds: 30 };

/**
 * The text that the model writes for a template: the four kinds, with a description of each widget under its id, in
 * the order that the report is read.
 */
export const writtenText = (template) => ({
  introduction: "An introduction.",
  findings: "The findings.",
  descriptions: Object.fromEntries(
    readingOrder(template.widgets).map((widget, index) => [widget.id, `Description ${index + 1}.`])
  ),
  conclusion: "A conclusion.",
});

const attribute = (name, type, value, meta = {}) => ({ name, type, value, timestamp: NOW - HOUR, meta });
const stored = { storeDataPoints: true };
const point = (lng, lat) => ({ type: "Point", coordinates: [lng, lat] });

/**
 * The assets of the realm. An attribute that stores data points has history, unless it has no value yet. The
 * temperature of the sensor has units of its own, which are those that count.
 */
const ASSETS = [
  {
    id: IDS.simulator,
    name: "Simulator",
    type: "SimulatorAgent",
    realm: REALM,
    parentId: null,
    path: [IDS.simulator],
    createdOn: 1000,
    version: 0,
    accessPublicRead: false,
    attributes: { agentStatus: attribute("agentStatus", "connectionStatus", "CONNECTED", { readOnly: true }) },
  },
  {
    id: IDS.drip1,
    name: "Soil drip 1",
    type: "IrrigationAsset",
    realm: REALM,
    parentId: IDS.simulator,
    path: [IDS.simulator, IDS.drip1],
    createdOn: 2000,
    version: 0,
    accessPublicRead: false,
    attributes: {
      notes: attribute("notes", "text", null),
      flowWater: attribute("flowWater", "positiveNumber", 9.6, stored),
      flowNutrients: attribute("flowNutrients", "positiveNumber", 0.5, stored),
      tankLevel: attribute("tankLevel", "positiveNumber", 936, stored),
      online: attribute("online", "boolean", true, stored),
      location: attribute("location", "GEO_JSONPoint", point(4.311493, 51.961554)),
    },
  },
  {
    id: IDS.drip2,
    name: "Soil drip 2",
    type: "IrrigationAsset",
    realm: REALM,
    parentId: IDS.simulator,
    path: [IDS.simulator, IDS.drip2],
    createdOn: 3000,
    version: 0,
    accessPublicRead: false,
    attributes: {
      flowWater: attribute("flowWater", "positiveNumber", 11.6, stored),
      flowNutrients: attribute("flowNutrients", "positiveNumber", 0.7, stored),
      tankLevel: attribute("tankLevel", "positiveNumber", null, stored),
      status: attribute("status", "text", "filling", stored),
      location: attribute("location", "GEO_JSONPoint", point(4.3125, 51.9618)),
    },
  },
  {
    id: IDS.sensor,
    name: "Soil sensor",
    type: "SoilSensorAsset",
    realm: REALM,
    parentId: IDS.simulator,
    path: [IDS.simulator, IDS.sensor],
    createdOn: 4000,
    version: 0,
    accessPublicRead: false,
    attributes: {
      salinity: attribute("salinity", "number", 28, stored),
      temperature: attribute("temperature", "number", null, { ...stored, units: ["fahrenheit"] }),
      location: attribute("location", "GEO_JSONPoint", point(4.310436, 51.961354)),
    },
  },
];

const hasHistory = ({ meta, value }) => Boolean(meta.storeDataPoints) && value !== null;

/** The value of the data point of an attribute at a full hour: the same every time. */
function datapointValue(assetId, { name, type }, timestamp) {
  const seed = [...`${assetId}.${name}`].reduce((sum, char) => sum + char.charCodeAt(0), 0);
  if (type === "boolean") return Math.floor(timestamp / (6 * HOUR) + seed) % 4 !== 0;
  if (type === "text") return "filling";
  const wave = Math.sin((timestamp / (12 * HOUR)) * Math.PI + seed);
  return Math.round((20 + (seed % 7) + 8 * wave) * 100) / 100;
}

/** The first and the last data point of the fake history are at a full hour. */
const firstPointAt = (from) => Math.ceil(Math.max(from, HISTORY_START) / HOUR) * HOUR;
const lastPointAt = (to) => Math.floor(Math.min(to, NOW) / HOUR) * HOUR;

/** The data points of an attribute from from to to (both included), newest first, as the service gives them. */
function datapointsOf(asset, attr, from, to) {
  const points = [];
  for (let t = firstPointAt(from); t <= lastPointAt(to); t += HOUR) {
    points.push({ timestamp: t, value: datapointValue(asset.id, attr, t) });
  }
  return points.reverse();
}

const INTERVAL_UNITS = { MINUTE: 60_000, HOUR, DAY };
const FORMULAS = {
  AVG: (values) => values.reduce((sum, value) => sum + value, 0) / values.length,
  MIN: (values) => Math.min(...values),
  MAX: (values) => Math.max(...values),
  SUM: (values) => values.reduce((sum, value) => sum + value, 0),
  COUNT: (values) => values.length,
};

/**
 * The data points of an attribute per interval, as the manager's interval query gives them, oldest first: one for each
 * interval from the one with from in it to the one with to in it, with the formula of the values in it, or null for an
 * interval without data points (the fake always fills the gaps). Only minutes, hours and days in UTC, and the formulas
 * above: the tests ask for no others.
 */
function intervalsOf(asset, attr, searchParams) {
  const [from, to] = ["from", "to"].map((key) => Number(searchParams.get(key)));
  const [steps, unit] = searchParams.get("interval").split(" ");
  const length = Number(steps) * INTERVAL_UNITS[unit];
  const points = datapointsOf(asset, attr, from, to);
  const intervals = [];
  for (let start = Math.floor(from / length) * length; start <= to; start += length) {
    const values = points
      .filter((point) => point.timestamp >= start && point.timestamp < start + length)
      .map((point) => point.value);
    intervals.push({ timestamp: start, value: values.length ? FORMULAS[searchParams.get("formula")](values) : null });
  }
  return intervals;
}

/** The asset with the attributes that the query asks for: none without a selection, all for a star. */
function selected(asset, selection) {
  const { attributes, ...rest } = asset;
  if (selection === null) return rest;
  const names = (selection === "*" ? Object.keys(attributes) : selection.split(",")).filter((name) => attributes[name]);
  return { ...rest, attributes: Object.fromEntries(names.map((name) => [name, attributes[name]])) };
}

const answer = (status, body) => ({ ok: status < 400, status, json: async () => structuredClone(body) });

/** The report templates of each realm by id, as the service keeps them. A report that nobody named is in this realm. */
const SERVICE_USER_REALM = "master";
let savedReports = new Map();

/** The saved reports of each report template by its realm and id, newest first, as the service lists them. */
let finishedReports = new Map();

/** The PDF that the service makes of every report. */
export const PDF_TEXT = "%PDF-1.7 a report";

/** An answer that is a file, as the service gives a PDF. */
const fileAnswer = (text) => ({
  ok: true,
  status: 200,
  blob: async () => new Blob([text], { type: "application/pdf" }),
});

const summaryOf = ({ id, name, updatedAt }) => ({ id, name, updatedAt });
const nameKey = (name) => name.toLowerCase();

/** The id of a report that is added: one that the realm does not have, also after a report was removed. */
function newReportId(reports) {
  let number = reports.size + 1;
  while (reports.has(`report-${number}`)) number += 1;
  return `report-${number}`;
}

/**
 * What the service does with report templates: a name is unique in a realm, a report is replaced in place, and a report
 * that is removed is gone and does not answer with a body.
 */
function respondReports(method, id, realm, body) {
  if (!savedReports.has(realm)) savedReports.set(realm, new Map());
  const reports = savedReports.get(realm);

  if (method === "GET" && !id) {
    const byName = (a, b) => nameKey(a.name).localeCompare(nameKey(b.name));
    return answer(200, [...reports.values()].map(summaryOf).sort(byName));
  }
  if (method === "GET" || method === "PUT" || method === "DELETE") {
    if (!reports.has(id)) return answer(404, { error: "report template not found" });
    if (method === "GET") return answer(200, reports.get(id));
    if (method === "DELETE") {
      reports.delete(id);
      finishedReports.delete(`${realm}/${id}`);
      return answer(204, null);
    }
  }

  const name = body.name.trim();
  if ([...reports.values()].some((report) => report.id !== id && nameKey(report.name) === nameKey(name))) {
    return answer(409, { error: "a report with this name exists already" });
  }
  const saved = {
    id: id ?? newReportId(reports),
    name,
    periodId: body.periodId,
    template: body.template,
    instructions: body.instructions ?? null,
    schedule: body.schedule ?? null,
    createdAt: reports.get(id)?.createdAt ?? NOW,
    updatedAt: NOW,
  };
  reports.set(saved.id, saved);
  return answer(200, summaryOf(saved));
}

/**
 * What the service does with the saved reports of a report template: a PDF that is made is kept with it, newest first,
 * and is given as a file.
 */
function respondFinished(method, id, finishedId, realm, body) {
  if (!savedReports.get(realm)?.has(id)) return answer(404, { error: "report template not found" });
  const key = `${realm}/${id}`;
  const finished = finishedReports.get(key) ?? [];
  if (method === "POST") {
    const { name, periodId, asOf } = body;
    const made = { id: `finished-${finished.length + 1}`, name, periodId, asOf, createdAt: NOW, createdBy: "admin" };
    finishedReports.set(key, [made, ...finished]);
    return fileAnswer(PDF_TEXT);
  }
  if (!finishedId) return answer(200, finished);
  return finished.some((report) => report.id === finishedId)
    ? fileAnswer(PDF_TEXT)
    : answer(404, { error: "saved report not found" });
}

function respond(url, init) {
  const { pathname, searchParams } = new URL(url, "http://service");
  const [, first, id, second, name, last, tail] = pathname.split("/");

  if (pathname === "/model/assetInfos") return answer(200, ASSET_INFOS);
  if (pathname === "/branding") return answer(200, BRANDING);
  if (pathname === "/ai/status") return answer(200, AI_STATUS);
  if (pathname === "/ai/text") return answer(200, writtenText(JSON.parse(init.body).template));
  if (first === "reports" && second === "finished") {
    const body = init?.body && JSON.parse(init.body);
    return respondFinished(init?.method ?? "GET", id, name, searchParams.get("realm") ?? SERVICE_USER_REALM, body);
  }
  if (first === "reports") {
    return respondReports(
      init?.method ?? "GET",
      id,
      searchParams.get("realm") ?? SERVICE_USER_REALM,
      init?.body && JSON.parse(init.body)
    );
  }
  if (pathname === "/assets") {
    const type = searchParams.get("type");
    const assets = ASSETS.filter((asset) => !type || asset.type === type).map((asset) =>
      selected(asset, searchParams.get("attributes"))
    );
    return answer(200, { total: assets.length, assets });
  }
  if (first !== "assets") return answer(404, { error: "not found" });

  const asset = ASSETS.find((item) => item.id === id);
  if (!second) return asset ? answer(200, selected(asset, "*")) : answer(404, { error: "asset not found" });
  if (second !== "attributes" || last !== "datapoints") return answer(404, { error: "not found" });
  const attr = asset?.attributes[name];
  if (!attr) return answer(404, { error: "asset or attribute not found" });
  if (tail === "period") {
    const [oldestTimestamp, latestTimestamp] = hasHistory(attr)
      ? [firstPointAt(HISTORY_START), lastPointAt(NOW)]
      : [null, null];
    return answer(200, { assetId: id, attributeName: name, oldestTimestamp, latestTimestamp });
  }
  if (tail === "interval") return answer(200, hasHistory(attr) ? intervalsOf(asset, attr, searchParams) : []);
  return answer(
    200,
    hasHistory(attr) ? datapointsOf(asset, attr, Number(searchParams.get("from")), Number(searchParams.get("to"))) : []
  );
}

/**
 * Makes the page talk to the fake instead of the service, which has no report templates then. The returned list has the
 * address of every call, with the method in front of it ("POST /reports?realm=manufacturer") unless it is a GET.
 */
export function installFakeService() {
  const calls = [];
  savedReports = new Map();
  finishedReports = new Map();
  ServiceClient.fetch = async (url, init) => {
    calls.push(init?.method ? `${init.method} ${url}` : url);
    return respond(url, init);
  };
  return calls;
}
