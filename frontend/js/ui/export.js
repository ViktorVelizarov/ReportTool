/**
 * The exports. The PDF is made by the report service and saved by the browser; the service keeps the PDF of a saved
 * report as one of its finished reports, which the browser can save again later. The CSV and PNG buttons only pretend:
 * they say that a file is being prepared, and which file would have been created.
 */

import { SavedReports } from "../data/saved-reports.js";
import { ServiceClient } from "../data/service-client.js";
import { h } from "../dom.js";
import { showToast } from "./toast.js";

const WORK_MS = 1400;

/** The browser needs the address of a file for as long as it takes to start the download. */
const KEEP_FILE_MS = 10_000;

const ERROR_MS = 8000;

export function mockExport(fileName, detail = "") {
  const toast = showToast(`Preparing ${fileName}…`, { durationMs: 0 });
  setTimeout(() => {
    toast.update(`${fileName} is ready${detail}. Demo only: no file is created.`, {
      tone: "success",
      durationMs: 6000,
    });
  }, WORK_MS);
}

/** Has the browser save the file under the name, as it does for a link to a download. */
function saveFile(file, fileName) {
  const address = URL.createObjectURL(file);
  const link = h("a", { href: address, download: fileName });
  document.body.append(link);
  link.click();
  link.remove();
  setTimeout(() => URL.revokeObjectURL(address), KEEP_FILE_MS);
}

/**
 * Has the service make the PDF of the request (see model/exports.js) and saves it; messages say how far it is, and
 * detail says what is in the file. With keepWith, the id of a saved report, the service also keeps the PDF as one of
 * the finished reports of that report. Gives whether the PDF was made.
 */
export async function downloadPdf(fileName, request, { detail = "", keepWith } = {}) {
  const toast = showToast(`Preparing ${fileName}…`, { durationMs: 0 });
  try {
    const pdf = keepWith
      ? await SavedReports.finish(keepWith, request)
      : await ServiceClient.postForFile("/export/pdf", request);
    saveFile(pdf, fileName);
    const kept = keepWith ? ", and is kept under Finished reports" : "";
    toast.update(`${fileName} is ready${detail}${kept}`, { tone: "success", durationMs: 6000 });
    return true;
  } catch (error) {
    console.error(error);
    toast.update(`The PDF could not be made: ${error.message}`, { tone: "error", durationMs: ERROR_MS });
    return false;
  }
}

/** Saves the PDF of a finished report that the service keeps (see data/saved-reports.js); says so when it cannot. */
export async function downloadFinishedPdf(fileName, reportId, finishedId) {
  try {
    saveFile(await SavedReports.finishedPdf(reportId, finishedId), fileName);
  } catch (error) {
    console.error(error);
    showToast(`${fileName} could not be downloaded: ${error.message}`, { tone: "error", durationMs: ERROR_MS });
  }
}
