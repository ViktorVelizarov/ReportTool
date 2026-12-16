package com.example.reportservice.figures;

import com.fasterxml.jackson.databind.JsonNode;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * The bars of a bar chart as the chart draws them, with the interval and the methods that
 * OpenRemote's bar chart ({@code or-attribute-barchart} 1.32.2, {@code _getInterval}) uses.
 *
 * <p>Original: Copyright 2026, OpenRemote Inc., AGPL-3.0-or-later
 * (https://github.com/openremote/openremote).
 */
public final class BarChart {

  /**
   * The interval of the bars: {@code steps} of a {@code unit} (MINUTE, HOUR, DAY, WEEK, MONTH or
   * YEAR), or with {@code whole} one bar for the whole time.
   */
  public record Interval(long steps, String unit, boolean whole) {}

  /** A bar: the start of its interval, and its value, or null for an interval without data. */
  public record Bar(long x, Double y) {}

  /** The bars of an attribute that one method makes, such as AVG. */
  public record Bars(String formula, List<Bar> points) {}

  /**
   * The methods of the bars by their setting in the config, in the order that the chart draws them.
   */
  private static final Map<String, String> METHODS = new LinkedHashMap<>();

  static {
    METHODS.put("methodAvgAttributes", "AVG");
    METHODS.put("methodCountAttributes", "COUNT");
    METHODS.put("methodDifferenceAttributes", "DIFFERENCE");
    METHODS.put("methodMaxAttributes", "MAX");
    METHODS.put("methodMedianAttributes", "MEDIAN");
    METHODS.put("methodMinAttributes", "MIN");
    METHODS.put("methodModeAttributes", "MODE");
    METHODS.put("methodSumAttributes", "SUM");
  }

  private static final double HOUR = 3_600_000;

  /** How many hours a month lasts for the bar chart, which counts it as moment.js does. */
  private static final double MONTH_HOURS = 730.485;

  private record Option(long steps, String unit, double hours) {}

  /** The intervals that the author can choose, with how many hours they last. */
  private static final Map<String, Option> INTERVALS = new LinkedHashMap<>();

  static {
    INTERVALS.put("auto", new Option(1, "MINUTE", 1 / 60.0));
    INTERVALS.put("1Minute", new Option(1, "MINUTE", 1 / 60.0));
    INTERVALS.put("5Minutes", new Option(5, "MINUTE", 5 / 60.0));
    INTERVALS.put("15Minutes", new Option(15, "MINUTE", 15 / 60.0));
    INTERVALS.put("30Minutes", new Option(30, "MINUTE", 30 / 60.0));
    INTERVALS.put("hour", new Option(1, "HOUR", 1));
    INTERVALS.put("day", new Option(1, "DAY", 24));
    INTERVALS.put("week", new Option(1, "WEEK", 7 * 24));
    INTERVALS.put("month", new Option(1, "MONTH", MONTH_HOURS));
    INTERVALS.put("year", new Option(1, "YEAR", 12 * MONTH_HOURS));
  }

  private BarChart() {}

  /** The formulas of the bars of an attribute: one set of bars each, none without a method. */
  static List<String> formulas(JsonNode attributeSettings, JsonNode ref) {
    List<String> formulas = new ArrayList<>();
    METHODS.forEach(
        (setting, formula) -> {
          for (JsonNode item : attributeSettings.path(setting)) {
            if (item.path("id").equals(ref.path("id"))
                && item.path("name").equals(ref.path("name"))) {
              formulas.add(formula);
              break;
            }
          }
        });
    return formulas;
  }

  /**
   * The interval of the bars over the range with the interval of the config ({@code key}): "none"
   * gives one bar for the whole range, "auto" an interval by the length of the range, and an
   * interval that is longer than the range becomes the longest one that fits, as in the chart.
   */
  static Interval interval(Range range, String key) {
    long hours = Math.round((range.to() - range.from()) / HOUR);
    if ("auto".equals(key)) {
      return auto(hours);
    }
    if ("none".equals(key)) {
      return new Interval((long) Math.ceil((range.to() - range.from()) / 60_000.0), "MINUTE", true);
    }
    Option chosen = INTERVALS.get(key);
    if (chosen != null && chosen.hours() <= hours) {
      return new Interval(chosen.steps(), chosen.unit(), false);
    }
    List<Option> options = new ArrayList<>(INTERVALS.values());
    for (Option option : options.reversed()) {
      if (option.hours() <= hours) {
        return new Interval(option.steps(), option.unit(), false);
      }
    }
    return new Interval(1, "MINUTE", false);
  }

  /** The interval that "auto" chooses for a range of this many whole hours. */
  private static Interval auto(long hours) {
    if (hours <= 1) {
      return new Interval(5, "MINUTE", false);
    }
    if (hours <= 6) {
      return new Interval(30, "MINUTE", false);
    }
    if (hours <= 24) {
      return new Interval(1, "HOUR", false);
    }
    if (hours <= 744) {
      return new Interval(1, "DAY", false);
    }
    return hours <= 8760 ? new Interval(1, "WEEK", false) : new Interval(1, "MONTH", false);
  }

  /** Whether the bars include the average of each day, so that a day that stands out is a bar. */
  public static boolean ofDailyAverages(Interval interval, List<String> formulas) {
    return !interval.whole()
        && interval.steps() == 1
        && interval.unit().equals("DAY")
        && formulas.contains("AVG");
  }
}
