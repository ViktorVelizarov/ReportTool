/** Number, date and name formatting of the page, the generated text and the prompt. */

const LOCALE = "en-GB";

export function formatNumber(value) {
  if (value == null || !Number.isFinite(value)) return "–";
  const abs = Math.abs(value);
  const digits = abs >= 100 ? 0 : abs >= 10 ? 1 : 2;
  return value.toLocaleString(LOCALE, { maximumFractionDigits: digits });
}

export function formatValue(value, unit) {
  const number = formatNumber(value);
  if (!unit) return number;
  return unit === "%" ? `${number}%` : `${number} ${unit}`;
}

/** "1 widget", "2 widgets". */
export const plural = (count, word) => `${count} ${word}${count === 1 ? "" : "s"}`;

/** "A", "A, B and C", or the first three and the number of the others: "A, B, C and 2 more". */
export function listNames(names) {
  if (names.length <= 3) return names.length > 1 ? `${names.slice(0, -1).join(", ")} and ${names.at(-1)}` : names[0];
  return `${names.slice(0, 3).join(", ")} and ${names.length - 3} more`;
}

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

/** "Thu 12 Nov": a day of the week and the date, without the year. */
export function formatDay(date) {
  return date.toLocaleDateString(LOCALE, { weekday: "short", day: "numeric", month: "short" });
}

/** "October 2026". */
export function formatMonth(date) {
  return date.toLocaleDateString(LOCALE, { month: "long", year: "numeric" });
}

/** A length of time, in whole minutes: "45 min", "14 h", "2 h 30 min", "3 days 4 h". */
export function formatDuration(ms) {
  const minutes = Math.round(ms / 60_000);
  const days = Math.floor(minutes / 1440);
  const hours = Math.floor((minutes % 1440) / 60);
  const rest = minutes % 60;
  const parts = [
    days > 0 && plural(days, "day"),
    hours > 0 && `${hours} h`,
    rest > 0 && days === 0 && `${rest} min`,
  ].filter(Boolean);
  return parts.length ? parts.join(" ") : "0 min";
}

/** "28 Sep – 4 Oct 2026"; both years are shown when the range crosses a year, one date when it is within a day. */
export function formatRange(start, end) {
  if (start.toDateString() === end.toDateString()) return formatDate(end);
  const from = start.getFullYear() === end.getFullYear() ? formatShortDate(start) : formatDate(start);
  return `${from} – ${formatDate(end)}`;
}
