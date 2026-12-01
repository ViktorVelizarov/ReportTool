/**
 * The realm a report is about, read from the address of the page. The manager opens a global service at
 * {address}/{realm} for a super user and at {address}/?realm={realm} for any other user, so both are read; a realm in
 * the query wins. The address can have a path of its own (/services/report-studio behind OpenRemote's proxy), so the
 * realm is the last segment of the path.
 */

const REALM = /^[A-Za-z0-9_-]+$/;

/** The realm that the address names, or undefined when it names none: the service then reads its own realm. */
export function realmOf({ pathname, search }) {
  const named = new URLSearchParams(search).get("realm");
  if (named) return REALM.test(named) ? named : undefined;
  const segment = pathname.slice(pathname.lastIndexOf("/") + 1);
  return REALM.test(segment) ? segment : undefined;
}
