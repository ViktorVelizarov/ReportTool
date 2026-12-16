/**
 * The login of the page, as the page of OpenRemote's ml-forecast service logs in: with Keycloak's own adapter
 * (keycloak-js, in the version that the manager uses) and the client of the manager, openremote. When the service asks
 * for a login (GET /login), the page logs in before it reads anything. A user who is logged in to OpenRemote already,
 * as in the manager around the page, gets in without seeing a login; any other user is sent to OpenRemote's login
 * first and comes back to the page. From then on every call to the service has the access token of the user, which
 * the page renews before it expires, as the manager does.
 */

import { ServiceClient } from "./service-client.js";

const REALM = /^[A-Za-z0-9_-]+$/;

/** A token that is valid for less than this many seconds is renewed before a call, as the manager does. */
const MIN_VALIDITY_SECONDS = 20;

/** How often the open page renews its token, as the manager does, so that the login does not run out when it idles. */
const RENEW_EVERY_MS = 10_000;

/** The role of the manager that changing report templates needs, as write:insights does for Insights' dashboards. */
const WRITE_ROLE = "write:services";

export const Login = {
  /** Makes the Keycloak adapter of the page, whose code is loaded only when there is a login. The tests replace it. */
  async adapter(options) {
    const { default: Keycloak } = await import("../../vendor/keycloak.js");
    return new Keycloak(options);
  },
};

/**
 * The realm that the user logs in to. The manager opens a global service for a user of a realm at an address with
 * ?realm={realm}, and for a super user, who is a user of the master realm, with the realm that is open in the path:
 * so it is the realm in ?realm=, or master when there is none. Undefined when ?realm= is not a realm name.
 */
export function loginRealmOf({ search }) {
  const named = new URLSearchParams(search).get("realm");
  if (!named) return "master";
  return REALM.test(named) ? named : undefined;
}

/**
 * Logs the page in, when the service asks for a login, and has every call of the page send the token of the user
 * from then on. A user who is not logged in is sent to OpenRemote's login, which then sends them back to the page.
 * Gives whether the user may change the report templates: they have the role write:services of the manager, which the
 * service asks too, or the service asks for no login at all.
 */
export async function logIn(location) {
  const { required, keycloakUrl, clientId } = await ServiceClient.getJson("/login");
  if (!required) return true;
  const realm = loginRealmOf(location);
  if (!realm) throw new Error("The address of the page names no valid realm");

  const keycloak = await Login.adapter({ url: keycloakUrl, realm, clientId });
  try {
    await keycloak.init({ onLoad: "login-required", checkLoginIframe: false });
  } catch (error) {
    console.error(error);
    throw new Error("The login of OpenRemote failed");
  }
  ServiceClient.authorization = async (validForSeconds = MIN_VALIDITY_SECONDS) => {
    try {
      await keycloak.updateToken(validForSeconds);
    } catch {
      keycloak.login(); // the login has ended: the user logs in again
      throw new Error("The login has ended");
    }
    return `Bearer ${keycloak.token}`;
  };
  setInterval(() => keycloak.updateToken(MIN_VALIDITY_SECONDS).catch(() => {}), RENEW_EVERY_MS);
  return keycloak.hasResourceRole(WRITE_ROLE, clientId);
}
