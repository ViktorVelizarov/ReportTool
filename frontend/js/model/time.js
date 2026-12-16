export const HOUR = 3_600_000;
export const DAY = 24 * HOUR;

/**
 * The time zone of the browser, such as Europe/Amsterdam: the page counts the time frame of a report and shows its
 * times in it, so a PDF, a schedule and the text that the AI writes are made in it as well.
 */
export const TIME_ZONE = Intl.DateTimeFormat().resolvedOptions().timeZone;
