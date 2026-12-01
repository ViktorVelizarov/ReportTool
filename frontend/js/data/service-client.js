/**
 * The calls of the page to the report service, which serves the page and so is at the same address. The service answers
 * with JSON, and with {"error": "..."} and a status when it cannot.
 *
 * A call names its path from the service's own root, such as /assets. The service may be served under a path of its
 * own, such as /services/report-studio behind OpenRemote's proxy, so every call goes to that path plus its own.
 */

export const ServiceClient = {
  /** The function that makes the calls, with the signature of fetch. The tests replace it. */
  fetch: (...args) => globalThis.fetch(...args),

  /**
   * The Authorization header of a call whose token has to be valid for at least the seconds that it is given (a
   * default when none are given), or undefined for none. The login of the page sets it (js/data/login.js), and the
   * page that the service prints for a PDF to the token that the service gives it.
   */
  authorization: async (_validForSeconds) => undefined,

  /** The JSON that the service answers to a GET; parameters that are undefined are left out. */
  async getJson(path, params = {}) {
    return (await call(addressOf(path, params))).json();
  },

  /**
   * The JSON that the service answers to a call with a JSON body, such as a POST that adds something or a PUT that
   * replaces it; parameters that are undefined are left out. With timeoutMs the call is given up after that long.
   */
  async sendJson(method, path, body, params = {}, timeoutMs = undefined) {
    const request = jsonRequest(method, body);
    const limited = timeoutMs === undefined ? request : { ...request, signal: AbortSignal.timeout(timeoutMs) };
    return (await call(addressOf(path, params), limited)).json();
  },

  /** Makes a call that is answered without a body, such as a DELETE; parameters that are undefined are left out. */
  async send(method, path, params = {}) {
    await call(addressOf(path, params), { method });
  },

  /**
   * The file (a Blob) that the service makes of a report that is posted to it as JSON. The service makes a PDF with
   * the token of the call, in up to a minute, so the token has to be valid for longer than that.
   */
  async postForFile(path, body) {
    return (await call(addressOf(path, {}), jsonRequest("POST", body), FILE_TOKEN_SECONDS)).blob();
  },
};

/** How long the token of a call for a file has to be valid: longer than the minute that a PDF may take. */
const FILE_TOKEN_SECONDS = 70;

/**
 * The path that the service is served under, read from the path of the page, which is always one segment below it
 * (/{realm}, / or /render.html): '' when the service is at the root of its host, /services/report-studio behind
 * OpenRemote's proxy.
 */
export function basePathOf(pathname) {
  return pathname.slice(0, pathname.lastIndexOf("/"));
}

/**
 * The address of a call: the path under the base path of the page, with the parameters that are not undefined as its
 * query. Without a page, as in the tests, the base path is ''.
 */
function addressOf(path, params) {
  const base = globalThis.location ? basePathOf(globalThis.location.pathname) : "";
  const query = new URLSearchParams(Object.entries(params).filter(([, value]) => value !== undefined)).toString();
  return query ? `${base}${path}?${query}` : `${base}${path}`;
}

const jsonRequest = (method, body) => ({
  method,
  headers: { "Content-Type": "application/json" },
  body: JSON.stringify(body),
});

/**
 * The answer of the service, to a call with the Authorization header of the login when there is one, with a token that
 * is valid for at least the seconds when they are given. It is an error when the service cannot be reached, does not
 * answer within the time that the call has, or does not answer with a success.
 */
async function call(address, init, tokenSeconds) {
  const authorization = await ServiceClient.authorization(tokenSeconds);
  const request = authorization ? { ...init, headers: { ...init?.headers, Authorization: authorization } } : init;
  let response;
  try {
    response = await ServiceClient.fetch(address, request);
  } catch (error) {
    throw new Error(
      error?.name === "TimeoutError"
        ? "The report service did not answer in time"
        : "The report service cannot be reached"
    );
  }
  if (!response.ok) throw await refusal(response);
  return response;
}

/** The error for an answer that is not a success: it has the message of the service, and the status. */
async function refusal(response) {
  const body = await response.json().catch(() => undefined);
  const error = new Error(body?.error ?? `The report service answered ${response.status}`);
  error.status = response.status;
  return error;
}
