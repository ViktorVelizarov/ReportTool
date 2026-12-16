package com.example.reportservice.figures;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.example.reportservice.figures.BarChart.Interval;
import com.example.reportservice.json.Json;
import com.fasterxml.jackson.databind.JsonNode;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import org.junit.jupiter.api.Test;

/** The bars of a bar chart as it reads them. */
class BarChartTest {

  private static final long HOUR = 3_600_000;

  private static Range hours(long count) {
    return new Range(0, count * HOUR);
  }

  private static JsonNode json(String text) throws IOException {
    return Json.read(text.getBytes(StandardCharsets.UTF_8));
  }

  @Test
  void theBarsComePerIntervalAsTheBarChartChoosesItByTheLengthOfTheTimeOrAsSet() {
    assertEquals(new Interval(5, "MINUTE", false), BarChart.interval(hours(1), "auto"));
    assertEquals(new Interval(30, "MINUTE", false), BarChart.interval(hours(6), "auto"));
    assertEquals(new Interval(1, "HOUR", false), BarChart.interval(hours(24), "auto"));
    assertEquals(new Interval(1, "DAY", false), BarChart.interval(hours(7 * 24), "auto"));
    assertEquals(
        new Interval(1, "DAY", false), BarChart.interval(hours(744), "auto"), "a month of 31 days");
    assertEquals(
        new Interval(1, "WEEK", false),
        BarChart.interval(hours(745), "auto"),
        "October, with the hour that comes twice");
    assertEquals(new Interval(1, "MONTH", false), BarChart.interval(hours(8761), "auto"));
    assertEquals(new Interval(1, "HOUR", false), BarChart.interval(hours(7 * 24), "hour"));
    assertEquals(
        new Interval(1, "WEEK", false),
        BarChart.interval(hours(7 * 24), "month"),
        "too long: the longest that fits");
    assertEquals(
        new Interval(120, "MINUTE", true), BarChart.interval(hours(2), "none"), "one bar for all");
    assertEquals(
        new Interval(1, "MINUTE", false),
        BarChart.interval(new Range(0, 30_000), "hour"),
        "a minute when nothing fits");
  }

  @Test
  void anAttributeHasASetOfBarsForEachMethodOfItInTheOrderOfTheChart() throws IOException {
    JsonNode a = json("{\"id\":\"drip1\",\"name\":\"flowWater\"}");
    JsonNode b = json("{\"id\":\"drip2\",\"name\":\"flowWater\"}");
    JsonNode settings =
        json(
            "{\"methodMaxAttributes\":["
                + a
                + "],\"methodAvgAttributes\":["
                + a
                + ","
                + b
                + "],\"rightAxisAttributes\":["
                + a
                + "]}");

    assertEquals(List.of("AVG", "MAX"), BarChart.formulas(settings, a));
    assertEquals(List.of("AVG"), BarChart.formulas(settings, b));
    assertEquals(List.of(), BarChart.formulas(json("{}"), a), "no method, no bars");
  }

  @Test
  void theBarsAreTheAveragesOfTheDaysWhenTheyAreDailyAverages() {
    Interval day = new Interval(1, "DAY", false);

    assertTrue(BarChart.ofDailyAverages(day, List.of("MAX", "AVG")));
    assertFalse(BarChart.ofDailyAverages(day, List.of("MAX")));
    assertFalse(BarChart.ofDailyAverages(new Interval(1, "WEEK", false), List.of("AVG")));
    assertFalse(BarChart.ofDailyAverages(new Interval(1440, "MINUTE", true), List.of("AVG")));
  }
}
