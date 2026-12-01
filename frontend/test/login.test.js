import assert from "node:assert/strict";
import { afterEach, test } from "node:test";

import { Login, logIn, loginRealmOf } from "../js/data/login.js";
import { ServiceClient } from "../js/data/service-client.js";

const LOGIN = { required: true, keycloakUrl: "https://localhost/auth", clientId: "openremote" };

const original = {
  adapter: Login.adapter,
  authorization: ServiceClient.authorization,
  error: console.error,
  fetch: ServiceClient.fetch,
  setInterval: globalThis.setInterval,
};

afterEach(() => {
  Login.adapter = original.adapter;
  ServiceClient.authorization = original.authorization;
  console.error = original.error;
  ServiceClient.fetch = original.fetch;
  globalThis.setInterval = original.setInterval;
});

/** A service that answers GET /login with this, and every other call with {}; it records each call. */
function serviceAsking(login) {
  const calls = [];
  ServiceClient.fetch = async (address, init) => {
    calls.push({ address, init });
    const json = address === "/login" ? login : {};
    return { ok: true, status: 200, json: async () => json, blob: async () => new Blob() };
  };
  return calls;
}

/**
 * A Keycloak adapter that records what the page asks of it, and renews its token to token-2 unless told to fail. Its
 * user has the roles of the manager that are given.
 */
function fakeAdapter(renew = async () => {}, roles = ["read:services", "write:services"]) {
  const seen = { options: undefined, init: undefined, updates: [], logins: 0, roles: [] };
  Login.adapter = async (options) => {
    seen.options = options;
    return {
      token: "token-1",
      async init(initOptions) {
        seen.init = initOptions;
        return true;
      },
      async updateToken(minValidity) {
        seen.updates.push(minValidity);
        await renew();
        this.token = "token-2";
        return true;
      },
      login() {
        seen.logins += 1;
      },
      hasResourceRole(role, resource) {
        seen.roles.push(`${resource} ${role}`);
        return resource === "openremote" && roles.includes(role);
      },
    };
  };
  return seen;
}

test("the page logs in to the realm that ?realm= names, or to master, the realm of a super user", () => {
  const realm = (address) => loginRealmOf(new URL(address, "https://localhost"));

  assert.equal(realm("/services/report-studio/?realm=smartcity"), "smartcity", "a user of a realm");
  assert.equal(realm("/services/report-studio/smartcity"), "master", "a super user, with the realm to show");
  assert.equal(realm("/services/report-studio/?realm="), "master");
  assert.equal(realm("/services/report-studio/?realm=a%2Fb"), undefined);
});

test("when the service asks for no login the page does not log in, and its calls have no token", async () => {
  const calls = serviceAsking({ required: false, keycloakUrl: null, clientId: null });
  const seen = fakeAdapter();

  const mayWrite = await logIn(new URL("https://localhost/services/report-studio/smartcity"));
  await ServiceClient.getJson("/assets");

  assert.equal(mayWrite, true, "without a login everyone may change the reports");
  assert.equal(seen.options, undefined, "no adapter was made");
  assert.deepEqual(
    calls.map((call) => [call.address, call.init?.headers?.Authorization]),
    [
      ["/login", undefined],
      ["/assets", undefined],
    ]
  );
});

test("the page logs in at the Keycloak of OpenRemote with the client of the manager, and every call has the token", async () => {
  const calls = serviceAsking(LOGIN);
  const seen = fakeAdapter();
  const timers = [];
  globalThis.setInterval = (renew, ms) => timers.push({ renew, ms });

  await logIn(new URL("https://localhost/services/report-studio/?realm=smartcity"));
  await ServiceClient.getJson("/assets");

  assert.deepEqual(seen.options, { url: "https://localhost/auth", realm: "smartcity", clientId: "openremote" });
  assert.deepEqual(seen.init, { onLoad: "login-required", checkLoginIframe: false });
  assert.deepEqual(
    calls.map((call) => call.init?.headers?.Authorization),
    [undefined, "Bearer token-2"]
  );
  assert.deepEqual(seen.updates, [20], "a token that runs out within 20 seconds is renewed before the call");

  assert.equal(timers.length, 1);
  assert.equal(timers[0].ms, 10_000);
  timers[0].renew();
  assert.deepEqual(seen.updates, [20, 20], "the open page renews its token every 10 seconds");
});

test("only a user with the role write:services of the manager may change the reports", async () => {
  serviceAsking(LOGIN);
  globalThis.setInterval = () => 0;
  const address = new URL("https://localhost/services/report-studio/?realm=smartcity");

  const writer = fakeAdapter();
  assert.equal(await logIn(address), true);
  assert.deepEqual(writer.roles, ["openremote write:services"], "the role of the client of the manager");

  fakeAdapter(async () => {}, ["read:services"]);
  assert.equal(await logIn(address), false, "a user who may only read");
});

test("a PDF is asked for with a token that lasts longer than the minute that the service may take to make it", async () => {
  const calls = serviceAsking(LOGIN);
  const seen = fakeAdapter();
  globalThis.setInterval = () => 0;

  await logIn(new URL("https://localhost/services/report-studio/smartcity"));
  await ServiceClient.postForFile("/export/pdf", { name: "Weekly" });

  assert.deepEqual(seen.updates, [70], "a token that runs out within 70 seconds is renewed first");
  assert.equal(calls[1].init.headers.Authorization, "Bearer token-2");
});

test("a call has the token of the login next to its own headers", async () => {
  const calls = serviceAsking({});
  ServiceClient.authorization = async () => "Bearer token-1";

  await ServiceClient.sendJson("POST", "/reports", { name: "Weekly" });

  assert.equal(calls[0].init.method, "POST");
  assert.deepEqual(calls[0].init.headers, { "Content-Type": "application/json", Authorization: "Bearer token-1" });
});

test("when the login has ended the user is sent to log in again, and the call fails", async () => {
  const calls = serviceAsking(LOGIN);
  const seen = fakeAdapter(async () => {
    throw new Error("the refresh token has expired");
  });
  globalThis.setInterval = () => 0;

  await logIn(new URL("https://localhost/services/report-studio/smartcity"));
  await assert.rejects(ServiceClient.getJson("/assets"), /The login has ended/);

  assert.equal(seen.logins, 1);
  assert.deepEqual(
    calls.map((call) => call.address),
    ["/login"],
    "the call was not made"
  );
});

test("the page says why it cannot log in: an address without a valid realm, or a login that fails", async () => {
  serviceAsking(LOGIN);
  const seen = fakeAdapter();
  await assert.rejects(
    logIn(new URL("https://localhost/services/report-studio/?realm=a%2Fb")),
    /The address of the page names no valid realm/
  );
  assert.equal(seen.options, undefined);

  console.error = () => {};
  Login.adapter = async () => ({
    init: async () => {
      // keycloak-js rejects with a plain object such as this one, not with an Error
      // eslint-disable-next-line no-throw-literal
      throw { error: "access_denied" };
    },
  });
  await assert.rejects(
    logIn(new URL("https://localhost/services/report-studio/smartcity")),
    /The login of OpenRemote failed/
  );
  assert.equal(await ServiceClient.authorization(), undefined, "the calls have no token");
});
