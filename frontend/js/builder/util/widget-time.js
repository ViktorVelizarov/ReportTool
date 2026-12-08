/*
 * Which time a widget shows. In Insights every chart has a time window of its own ("this day", "last 7 days", ...), and
 * the KPI a period before now (the last hour, day, week, month or year). In a report they follow the time frame of the
 * report instead; that is the default, and the widget setting followReportPeriod switches it off.
 */

import { ReportContext } from "../../data/report-context.js";
import {
  addToDate,
  getDefaultTimePrefixOptions,
  getDefaultTimeWindowOptions,
  getTimeSelectionDates,
} from "../../data/time-window.js";

const KPI_PERIOD_UNITS = { hour: "hours", day: "days", week: "weeks", month: "months", year: "years" };

/** Splits a key such as "last7Days" into its prefix ("last") and window key ("7Days"); the first ones when unknown. */
export function splitPresetKey(key, prefixes, windows = getDefaultTimeWindowOptions()) {
  const prefix = prefixes.find((candidate) => key?.startsWith(candidate)) ?? prefixes[0];
  const windowKey = key?.slice(prefix.length);
  return { prefix, windowKey: windows.has(windowKey) ? windowKey : [...windows.keys()][0] };
}

/**
 * [start, end] as dates: the time frame of the report when the widget follows it (the config says followReportPeriod,
 * which is so unless it is switched off), otherwise undefined. The context has the period of the report and the moment
 * it is made for; it is the one of the page unless given.
 */
export function followedTimeframe({ followReportPeriod }, context = ReportContext) {
  const { period } = context;
  return followReportPeriod !== false && period ? [period.start, period.end] : undefined;
}

/**
 * [from, to] in milliseconds for a widget: the time frame of the report, or the time of the widget itself, which
 * ownTime gives as dates for the moment of the report.
 */
function widgetRange(followReportPeriod, ownTime, context) {
  const dates = followedTimeframe({ followReportPeriod }, context) ?? ownTime(context.now());
  return dates.map((date) => date.getTime());
}

/**
 * [from, to] in milliseconds of the time that a widget of the type shows with its config, or undefined for a widget
 * that has no time, such as the table, which shows the current values.
 */
export function configRange(widgetTypeId, config, context = ReportContext) {
  const { followReportPeriod } = config;
  switch (widgetTypeId) {
    case "linechart": {
      const { prefix, windowKey } = splitPresetKey(config.defaultTimePresetKey, getDefaultTimePrefixOptions());
      return widgetRange(followReportPeriod, (now) => getTimeSelectionDates(prefix, windowKey, now), context);
    }
    case "barchart": {
      const { defaultTimePrefixKey: prefix, defaultTimeWindowKey: windowKey } = config;
      return widgetRange(followReportPeriod, (now) => getTimeSelectionDates(prefix, windowKey, now), context);
    }
    case "kpi": {
      // its own period is the one before the report moment, as OpenRemote's is the one before now
      const unit = KPI_PERIOD_UNITS[config.period] ?? "days";
      return widgetRange(followReportPeriod, (now) => [addToDate(now, unit, -1), now], context);
    }
    default:
      return undefined;
  }
}
