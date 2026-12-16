import assert from "node:assert/strict";
import { beforeEach, test } from "node:test";

import { AiService } from "../js/data/ai-service.js";
import { ReportContext } from "../js/data/report-context.js";
import { ServiceClient } from "../js/data/service-client.js";
import { TIME_ZONE } from "../js/model/time.js";
import { REPORT } from "./helpers/report.js";
import { AI_STATUS, installFakeService, NOW, REALM, writtenText } from "./helpers/service.js";

const INSTRUCTIONS = { subject: "The irrigation.", focus: "Drops.", beyondWidgets: true, previousPeriod: false };

/** The page with the report open, as the state has it: with more than the report, which is not sent. */
const PAGE = { ...REPORT, asOf: NOW, instructions: INSTRUCTIONS, selectedId: "irrigation-1", ai: null };

let calls;

/** Runs work with the service answering every call as answer(path, init) does, and puts the fake back after it. */
async function withService(answer, work) {
  const { fetch } = ServiceClient;
  ServiceClient.fetch = answer;
  try {
    await work();
  } finally {
    ServiceClient.fetch = fetch;
  }
}

beforeEach(async () => {
  calls = installFakeService();
  AiService.status = { available: false };
  ReportContext.realm = REALM;
});

test("there is no AI text until the service has said that a model is set up", async () => {
  assert.deepEqual(AiService.status, { available: false });

  await AiService.loadStatus();

  assert.deepEqual(calls, ["/ai/status"]);
  assert.deepEqual(AiService.status, AI_STATUS);
  assert.equal(AiService.status.model, "writer-1");
  assert.equal(AiService.status.host, "ai.example.org");
});

test("there is no AI text when the service has no model, or cannot say", async () => {
  const error = console.error;
  console.error = () => {};
  try {
    const answers = [
      async () => ({ ok: true, status: 200, json: async () => ({ available: false }) }),
      async () => ({ ok: true, status: 200, json: async () => ({ model: "writer-1" }) }),
      async () => ({ ok: true, status: 200, json: async () => null }),
      async () => ({ ok: false, status: 404, json: async () => ({ error: "not found" }) }), // an older service
      async () => {
        throw new TypeError("Failed to fetch");
      },
    ];
    for (const answer of answers) {
      AiService.status = AI_STATUS;
      await withService(answer, () => AiService.loadStatus());

      assert.deepEqual(AiService.status, { available: false });
    }
  } finally {
    console.error = error;
  }
});

test("the report is posted to the service, for the realm of the page in the time zone of the browser", async () => {
  await AiService.loadStatus();
  const sent = [];

  await withService(
    async (path, init) => {
      sent.push({ path, method: init.method, headers: init.headers, body: JSON.parse(init.body) });
      return { ok: true, status: 200, json: async () => writtenText(REPORT.template) };
    },
    async () => {
      assert.deepEqual(await AiService.write(PAGE), writtenText(REPORT.template));
    }
  );

  assert.deepEqual(sent, [
    {
      path: `/ai/text?realm=${REALM}`,
      method: "POST",
      headers: { "Content-Type": "application/json" },
      body: {
        name: "Irrigation report",
        periodId: "last7",
        asOf: NOW,
        timeZone: TIME_ZONE,
        template: JSON.parse(JSON.stringify(REPORT.template)), // as JSON has it, without what is undefined
        instructions: INSTRUCTIONS,
      },
    },
  ]);
});

test("the text has a description of each widget under its id, in the order that the report is read", async () => {
  await AiService.loadStatus();

  const text = await AiService.write(PAGE);

  assert.deepEqual(Object.keys(text), ["introduction", "findings", "descriptions", "conclusion"]);
  assert.deepEqual(Object.keys(text.descriptions), [
    "irrigation-1",
    "irrigation-2",
    "irrigation-3",
    "irrigation-4",
    "irrigation-5",
    "irrigation-6",
    "irrigation-7",
  ]);
  assert.equal(text.descriptions["irrigation-2"], "Description 2.");
  assert.deepEqual(calls, ["/ai/status", `POST /ai/text?realm=${REALM}`]);
});

test("the reason that the text could not be written is the message of the service", async () => {
  await AiService.loadStatus();
  const refusal = { ok: false, status: 504, json: async () => ({ error: "the AI did not answer within 30 seconds" }) };

  await withService(
    async () => refusal,
    () =>
      assert.rejects(
        AiService.write(PAGE),
        (error) => error.message === "the AI did not answer within 30 seconds" && error.status === 504
      )
  );
  await withService(
    async () => {
      throw new TypeError("Failed to fetch");
    },
    () => assert.rejects(AiService.write(PAGE), /^Error: The report service cannot be reached$/)
  );
});

test("the page waits half a minute longer for the text than the service waits for the model", async () => {
  const timeouts = [];
  const { timeout } = AbortSignal;
  AbortSignal.timeout = (ms) => {
    timeouts.push(ms);
    return timeout.call(AbortSignal, ms);
  };
  try {
    await AiService.loadStatus();
    await AiService.write(PAGE);
    AiService.status = { ...AI_STATUS, timeoutSeconds: 90 };
    await AiService.write(PAGE);
  } finally {
    AbortSignal.timeout = timeout;
  }

  assert.deepEqual(timeouts, [60_000, 120_000]);
});
