/**
 * Having the AI write the text of the report that is open, from the answers of the author: the report goes to the
 * report service, which reads its figures, has the model write the text and checks it (see data/ai-service.js), and the
 * author reviews the text. Both Generate text in the toolbar and the check of a scheduled report (ui/run-review.js)
 * have the text written this way.
 */

import { AiService } from "../data/ai-service.js";
import { failureReason } from "../model/format.js";
import { failGenerating, finishGenerating, setInstructions, startGenerating } from "../state.js";
import { showToast } from "./toast.js";

/** How long the message stays that says why the text could not be written: long enough to read the reason. */
const FAILURE_MS = 10_000;

/**
 * Has the model write the text of the report that is open, with the answers of the author for the AI, which the report
 * then has. When the text cannot be written, a message says why, and the report is as it was: with the text that it
 * had, and with the answers of the author, to try again. Gives whether the text that was written is on the page: not
 * when it failed, nor when the report changed while it was being written.
 */
export async function generate(store, instructions) {
  store.update((state) => startGenerating(setInstructions(state, instructions)));
  const { run } = store.get().ai;
  try {
    const text = await AiService.write(store.get());
    const writing = store.get();
    store.update((state) => finishGenerating(state, run, text));
    return store.get() !== writing;
  } catch (error) {
    console.error(error);
    const writing = store.get();
    store.update((state) => failGenerating(state, run));
    // nothing is said about a run that was no longer writing: the report changed, so its text was not wanted any more
    if (store.get() !== writing) {
      showToast(`The text could not be written: ${failureReason(error)}.`, { tone: "error", durationMs: FAILURE_MS });
    }
    return false;
  }
}
