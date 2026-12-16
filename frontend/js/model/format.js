/** How the page writes dates, counts of things and why something failed. */

const LOCALE = "en-GB";

/**
 * Why something failed, to go after a colon: the message of the error, which the service words for the author ("the
 * report was made already"), with a first "The" in lower case.
 */
export const failureReason = (error) => error.message.replace(/^The /, "the ");

/** "1 widget", "2 widgets". */
export const plural = (count, word) => `${count} ${word}${count === 1 ? "" : "s"}`;

export function formatDate(date) {
  return date.toLocaleDateString(LOCALE, { day: "numeric", month: "short", year: "numeric" });
}

function formatShortDate(date) {
  return date.toLocaleDateString(LOCALE, { day: "numeric", month: "short" });
}

/** "08:30". */
export function formatTime(date) {
  return date.toLocaleTimeString(LOCALE, { hour: "2-digit", minute: "2-digit", hourCycle: "h23" });
}

export function formatDateTime(date) {
  return date.toLocaleString(LOCALE, {
    weekday: "short",
    day: "numeric",
    month: "short",
    hour: "2-digit",
    minute: "2-digit",
    hourCycle: "h23",
  });
}

/** "28 Sep – 4 Oct 2026"; both years are shown when the range crosses a year, one date when it is within a day. */
export function formatRange(start, end) {
  if (start.toDateString() === end.toDateString()) return formatDate(end);
  const from = start.getFullYear() === end.getFullYear() ? formatShortDate(start) : formatDate(start);
  return `${from} – ${formatDate(end)}`;
}
