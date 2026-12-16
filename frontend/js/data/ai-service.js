/**
 * The AI text of the report service: whether a model is set up to write the text of a report, and the call that has it
 * written. The page sends the report; the service reads its figures as the user, makes the prompt, adds the key, sends
 * the prompt to the model and checks the shape of the answer.
 */

import { TIME_ZONE } from "../model/time.js";
import { ReportContext } from "./report-context.js";
import { ServiceClient } from "./service-client.js";

const NOT_SET_UP = Object.freeze({ available: false });

/**
 * How much longer the page waits for the text than the service waits for the model: the service reads the figures of
 * the report first, and it is the service that should end the wait, with its own message.
 */
const PATIENCE_MS = 30_000;

export const AiService = {
  /**
   * Whether the service can have text written, and by which model: { available: false }, or { available: true, model,
   * host, timeoutSeconds } with the name of the model, the host that the prompt is sent to and how long the service
   * waits for the model. Not available until loadStatus has read it.
   */
  status: NOT_SET_UP,

  /** Reads the status from the service. The page has no AI text when the service cannot say. */
  async loadStatus() {
    try {
      const status = await ServiceClient.getJson("/ai/status");
      AiService.status = status?.available === true ? status : NOT_SET_UP;
    } catch (error) {
      console.error(error);
      AiService.status = NOT_SET_UP;
    }
  },

  /**
   * Has the model write the text of a report of the realm of the page, as the page has it open: { name, periodId,
   * asOf, template, instructions }, made in the time zone of the browser, as its widgets show it. Gives
   * { introduction, findings, descriptions: { widget id: text }, conclusion }, with the descriptions in the order that
   * the report is read. When the text cannot be written the error has the reason as its message, as the service gives
   * it.
   */
  write({ name, periodId, asOf, template, instructions }) {
    const waitMs = AiService.status.timeoutSeconds * 1000 + PATIENCE_MS;
    const report = { name, periodId, asOf, timeZone: TIME_ZONE, template, instructions };
    return ServiceClient.sendJson("POST", "/ai/text", report, { realm: ReportContext.realm }, waitMs);
  },
};
