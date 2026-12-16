package com.example.reportservice.figures;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

import com.example.reportservice.json.Json;
import com.fasterxml.jackson.databind.JsonNode;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import org.junit.jupiter.api.Test;

/** Which time a widget shows: the time frame of the report, or a time of its own. */
class WidgetTimeTest {

  private static final Instant NOW = Instant.parse("2026-10-04T15:30:00Z");
  private static final ZoneId UTC = ZoneOffset.UTC;
  private static final TimeFrame LAST_7 = TimeFrame.of("last7", NOW, UTC);

  private static JsonNode config(String json) throws IOException {
    return Json.read(json.getBytes(StandardCharsets.UTF_8));
  }

  private static Range range(String type, String config) throws IOException {
    return WidgetTime.range(type, config(config), LAST_7, NOW.toEpochMilli(), UTC);
  }

  private static Range between(String from, String to) {
    return new Range(Instant.parse(from).toEpochMilli(), Instant.parse(to).toEpochMilli());
  }

  @Test
  void aChartOrAKpiFollowsTheReportUnlessItIsSetNotTo() throws IOException {
    Range report = LAST_7.range();

    assertEquals(report, range("linechart", "{}"));
    assertEquals(report, range("barchart", "{\"followReportPeriod\":true}"));
    assertEquals(
        report, range("kpi", "{\"followReportPeriod\":\"no\"}"), "only false turns it off");
    assertNull(range("gauge", "{\"followReportPeriod\":false}"), "a gauge has no time of its own");
    assertNull(range("image", "{}"));
    assertNull(range("table", "{}"));
  }

  @Test
  void aLineChartShowsTheTimeOfItsPreset() throws IOException {
    assertEquals(
        between("2026-10-03T15:00:00Z", "2026-10-04T15:30:00Z"),
        range(
            "linechart", "{\"followReportPeriod\":false,\"defaultTimePresetKey\":\"last24Hours\"}"),
        "from the start of the hour 24 hours ago up to now");
    assertEquals(
        between("2026-10-04T00:00:00Z", "2026-10-04T23:59:59.999Z"),
        range("linechart", "{\"followReportPeriod\":false,\"defaultTimePresetKey\":\"thisDay\"}"));
    assertEquals(
        between("2026-10-04T15:00:00Z", "2026-10-04T16:00:00Z"),
        range("linechart", "{\"followReportPeriod\":false,\"defaultTimePresetKey\":\"what\"}"),
        "an unknown preset is the first: this 60 minutes, around now");
  }

  @Test
  void aBarChartShowsTheTimeOfItsPrefixAndWindow() throws IOException {
    String config =
        "{\"followReportPeriod\":false,\"defaultTimePrefixKey\":\"%s\",\"defaultTimeWindowKey\":\"%s\"}";

    assertEquals(
        between("2026-09-21T00:00:00Z", "2026-09-28T00:00:00Z"),
        range("barchart", config.formatted("last", "Week")),
        "the whole week before this one, from Monday");
    assertEquals(
        between("2026-10-05T00:00:00Z", "2026-10-05T23:59:59.999Z"),
        range("barchart", config.formatted("next", "Day")));
    assertEquals(
        between("2026-09-30T15:30:00Z", "2026-10-07T15:30:00Z"),
        range("barchart", config.formatted("this", "7Days")),
        "as JavaScript sets the day of the month: 4 - 3.5 and 4 + 3.5 are cut to 0 and 7");
    IllegalArgumentException unknown =
        assertThrows(
            IllegalArgumentException.class,
            () -> range("barchart", config.formatted("last", "Fortnight")));
    assertEquals("unknown time window: Fortnight", unknown.getMessage());
  }

  @Test
  void aKpiShowsThePeriodBeforeNow() throws IOException {
    assertEquals(
        between("2026-10-03T15:30:00Z", "2026-10-04T15:30:00Z"),
        range("kpi", "{\"followReportPeriod\":false,\"period\":\"day\"}"));
    assertEquals(
        between("2026-09-04T15:30:00Z", "2026-10-04T15:30:00Z"),
        range("kpi", "{\"followReportPeriod\":false,\"period\":\"month\"}"));
    assertEquals(
        between("2026-10-03T15:30:00Z", "2026-10-04T15:30:00Z"),
        range("kpi", "{\"followReportPeriod\":false}"),
        "a day without a period");
  }

  @Test
  void countsTheTimeOnTheClockOfTheTimeZone() throws IOException {
    // the day after summer time ended in Amsterdam: yesterday had 25 hours
    long monday = Instant.parse("2026-10-26T10:00:00Z").toEpochMilli();
    ZoneId amsterdam = ZoneId.of("Europe/Amsterdam");
    JsonNode config =
        config(
            "{\"followReportPeriod\":false,\"defaultTimePrefixKey\":\"last\","
                + "\"defaultTimeWindowKey\":\"Day\"}");

    Range yesterday =
        WidgetTime.range(
            "barchart",
            config,
            TimeFrame.of("last7", Instant.ofEpochMilli(monday), amsterdam),
            monday,
            amsterdam);

    assertEquals(between("2026-10-24T22:00:00Z", "2026-10-25T23:00:00Z"), yesterday);
  }
}
