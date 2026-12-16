package com.example.reportservice.figures;

import com.fasterxml.jackson.databind.JsonNode;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Which time a widget shows, as the web interface has it (js/builder/util/widget-time.js). In
 * Insights every chart has a time window of its own ("this day", "last 7 days", ...), and the KPI a
 * period before now. In a report they follow the time frame of the report instead; that is the
 * default, and the widget setting {@code followReportPeriod} switches it off. The windows and their
 * dates are those of OpenRemote's chart ({@code or-chart}, {@code _getTimeSelectionDates}), which
 * counts them with moment.js on the clock of the browser, here the clock of the time zone of the
 * report.
 *
 * <p>Original: Copyright 2026, OpenRemote Inc., AGPL-3.0-or-later
 * (https://github.com/openremote/openremote).
 */
final class WidgetTime {

  private record Window(String unit, double amount) {}

  /** The windows by key. */
  private static final Map<String, Window> WINDOWS = new LinkedHashMap<>();

  static {
    WINDOWS.put("60Minutes", new Window("minutes", 60));
    WINDOWS.put("Hour", new Window("hours", 1));
    WINDOWS.put("6Hours", new Window("hours", 6));
    WINDOWS.put("24Hours", new Window("hours", 24));
    WINDOWS.put("Day", new Window("days", 1));
    WINDOWS.put("7Days", new Window("days", 7));
    WINDOWS.put("Week", new Window("weeks", 1));
    WINDOWS.put("30Days", new Window("days", 30));
    WINDOWS.put("Month", new Window("months", 1));
    WINDOWS.put("90Days", new Window("days", 90));
    WINDOWS.put("6Months", new Window("months", 6));
    WINDOWS.put("365Days", new Window("days", 365));
    WINDOWS.put("Year", new Window("years", 1));
  }

  private static final List<String> PREFIXES = List.of("this", "last", "next");

  private static final Map<String, String> KPI_PERIOD_UNITS =
      Map.of("hour", "hours", "day", "days", "week", "weeks", "month", "months", "year", "years");

  private WidgetTime() {}

  /**
   * The time that a widget of the type shows with its config, for a report of the time frame that
   * is made for the moment {@code now}; null for a widget that has no time of its own, such as the
   * table.
   *
   * @throws IllegalArgumentException for a bar chart with a time window that is not known
   */
  static Range range(String type, JsonNode config, TimeFrame frame, long now, ZoneId zone) {
    JsonNode follow = config.path("followReportPeriod");
    boolean follows = !follow.isBoolean() || follow.booleanValue();
    if (!type.equals("linechart") && !type.equals("barchart") && !type.equals("kpi")) {
      return null;
    }
    if (follows) {
      return new Range(frame.start(), frame.end());
    }
    return switch (type) {
      case "linechart" -> {
        String key =
            config.path("defaultTimePresetKey").isTextual()
                ? config.path("defaultTimePresetKey").asText()
                : null;
        String prefix =
            PREFIXES.stream()
                .filter(candidate -> key != null && key.startsWith(candidate))
                .findFirst()
                .orElse(PREFIXES.getFirst());
        String window = key == null ? null : key.substring(Math.min(prefix.length(), key.length()));
        yield selection(
            prefix,
            WINDOWS.containsKey(window) ? window : WINDOWS.keySet().iterator().next(),
            now,
            zone);
      }
      case "barchart" ->
          selection(
              config.path("defaultTimePrefixKey").asText(null),
              config.path("defaultTimeWindowKey").asText(null),
              now,
              zone);
      default -> {
        String unit = KPI_PERIOD_UNITS.getOrDefault(config.path("period").asText(""), "days");
        yield new Range(add(now, unit, -1, zone), now);
      }
    };
  }

  /**
   * The range of a window for the moment: with "this" the unit that now is in (or now in the middle
   * of a window of a few units), with "last" the window up to now, and with "next" the one after.
   */
  private static Range selection(String prefix, String windowKey, long now, ZoneId zone) {
    Window window = windowKey == null ? null : WINDOWS.get(windowKey);
    if (window == null) {
      throw new IllegalArgumentException("unknown time window: " + windowKey);
    }
    String unit = window.unit();
    double value = window.amount();
    if (prefix == null) {
      throw new IllegalArgumentException("unknown time prefix: null");
    }
    return switch (prefix) {
      case "this" ->
          value == 1
              ? new Range(startOf(now, unit, zone), endOf(now, unit, zone))
              : new Range(add(now, unit, -value * 0.5, zone), add(now, unit, value * 0.5, zone));
      case "last" ->
          new Range(
              startOf(add(now, unit, -value, zone), unit, zone),
              value == 1 ? startOf(now, unit, zone) : now);
      case "next" ->
          value == 1
              ? new Range(
                  startOf(add(now, unit, value, zone), unit, zone),
                  endOf(add(now, unit, value, zone), unit, zone))
              : new Range(now, add(now, unit, value, zone));
      default -> throw new IllegalArgumentException("unknown time prefix: " + prefix);
    };
  }

  /**
   * The moment moved by an amount of a unit on the clock of the zone, as JavaScript's setters of a
   * Date move it: the field of the unit is set to its value plus the amount, cut to a whole number
   * towards zero, and what lies past the end of a month carries over.
   */
  static long add(long at, String unit, double amount, ZoneId zone) {
    LocalDateTime local = Dates.local(at, zone);
    LocalDate date = local.toLocalDate();
    LocalTime time = local.toLocalTime();
    LocalDateTime moved =
        switch (unit) {
          case "minutes" ->
              local
                  .truncatedTo(ChronoUnit.HOURS)
                  .plusMinutes((long) (local.getMinute() + amount))
                  .withSecond(local.getSecond())
                  .withNano(local.getNano());
          case "hours" ->
              date.atTime(time.withHour(0)).plusHours((long) (local.getHour() + amount));
          case "days" -> dayOfMonth(date, (long) (date.getDayOfMonth() + amount)).atTime(time);
          case "weeks" -> dayOfMonth(date, (long) (date.getDayOfMonth() + 7 * amount)).atTime(time);
          case "months" ->
              LocalDate.of(date.getYear(), 1, 1)
                  .plusMonths((long) (date.getMonthValue() - 1 + amount))
                  .plusDays(date.getDayOfMonth() - 1)
                  .atTime(time);
          case "years" ->
              LocalDate.of((int) (date.getYear() + amount), date.getMonthValue(), 1)
                  .plusDays(date.getDayOfMonth() - 1)
                  .atTime(time);
          default -> throw new IllegalArgumentException("unknown time unit: " + unit);
        };
    return Dates.at(moved, zone);
  }

  /** The day of the month of the date set to {@code day}, which may lie outside the month. */
  private static LocalDate dayOfMonth(LocalDate date, long day) {
    return date.withDayOfMonth(1).plusDays(day - 1);
  }

  /**
   * The start of the unit that the moment is in, as the web interface sets it: a week starts on
   * Monday. As in JavaScript, the start of a week, a month or a year is set in two steps, each on
   * the clock of the zone: first the start of the day, then the day.
   */
  private static long startOf(long at, String unit, ZoneId zone) {
    LocalDateTime local = Dates.local(at, zone);
    return switch (unit) {
      case "minutes" -> Dates.at(local.truncatedTo(ChronoUnit.MINUTES), zone);
      case "hours" -> Dates.at(local.truncatedTo(ChronoUnit.HOURS), zone);
      case "days" -> Dates.at(local.toLocalDate().atStartOfDay(), zone);
      case "weeks" -> {
        LocalDateTime day = Dates.local(Dates.at(local.toLocalDate().atStartOfDay(), zone), zone);
        int sinceMonday = day.getDayOfWeek().getValue() - DayOfWeek.MONDAY.getValue();
        yield Dates.at(day.minusDays(sinceMonday), zone);
      }
      case "months" -> {
        LocalDateTime day = Dates.local(Dates.at(local.toLocalDate().atStartOfDay(), zone), zone);
        yield Dates.at(day.withDayOfMonth(1), zone);
      }
      case "years" -> {
        LocalDateTime day = Dates.local(Dates.at(local.toLocalDate().atStartOfDay(), zone), zone);
        yield Dates.at(day.withDayOfYear(1), zone);
      }
      default -> throw new IllegalArgumentException("unknown time unit: " + unit);
    };
  }

  /** The last millisecond of the unit that the moment is in. */
  private static long endOf(long at, String unit, ZoneId zone) {
    return add(startOf(at, unit, zone), unit, 1, zone) - 1;
  }
}
