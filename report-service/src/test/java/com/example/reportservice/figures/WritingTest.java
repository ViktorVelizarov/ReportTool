package com.example.reportservice.figures;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.List;
import org.junit.jupiter.api.Test;

/** How the figures of a report are written, as the web interface writes them. */
class WritingTest {

  private static final long MINUTE = 60_000;
  private static final long HOUR = 60 * MINUTE;
  private static final long DAY = 24 * HOUR;
  private static final ZoneId UTC = ZoneOffset.UTC;

  private static long at(String instant) {
    return Instant.parse(instant).toEpochMilli();
  }

  @Test
  void numbersGetFewerDecimalsTheLargerTheyAre() {
    assertEquals("1,235", Writing.number(1234.56));
    assertEquals("41.8", Writing.number(41.84));
    assertEquals("0.96", Writing.number(0.957));
    assertEquals("\u2013", Writing.number(Double.NaN));
  }

  @Test
  void numbersAreRoundedAsTheBrowserRoundsThem() {
    // half away from zero, from the shortest decimal that stands for the number
    assertEquals("1.01", Writing.number(1.005));
    assertEquals("1.02", Writing.number(1.015));
    assertEquals("2.68", Writing.number(2.675));
    assertEquals("0.13", Writing.number(0.125));
    assertEquals("10.1", Writing.number(10.05));
    assertEquals("100", Writing.number(99.95));
    assertEquals("101", Writing.number(100.5));
    assertEquals("-0", Writing.number(-0.001), "a negative number that rounds to zero");
    assertEquals("-0", Writing.number(-0.0));
    assertEquals("-1,234", Writing.number(-1234.4));
    assertEquals("1,000,000,000,000,000,000,000", Writing.number(1e21));
    assertEquals("1,234,567.89", Writing.number(1234567.891, 2));
  }

  @Test
  void valuesAreShownWithTheirUnit() {
    assertEquals("41.8 MW", Writing.value(41.84, "MW"));
    assertEquals("94%", Writing.value(94, "%"));
    assertEquals("72", Writing.value(72, ""));
  }

  @Test
  void namesAreListedInFullUpToThreeAndThenCounted() {
    assertEquals("", Writing.names(List.of()));
    assertEquals("A", Writing.names(List.of("A")));
    assertEquals("A and B", Writing.names(List.of("A", "B")));
    assertEquals("A, B and C", Writing.names(List.of("A", "B", "C")));
    assertEquals("A, B, C and 2 more", Writing.names(List.of("A", "B", "C", "D", "E")));
    assertEquals("1 measurement", Writing.plural(1, "measurement"));
    assertEquals("0 measurements", Writing.plural(0, "measurement"));
  }

  @Test
  void aLengthOfTimeIsWrittenInDaysHoursAndMinutesAsFarAsItNeeds() {
    assertEquals("0 min", Writing.duration(0));
    assertEquals("45 min", Writing.duration(45 * MINUTE));
    assertEquals("14 h", Writing.duration(14 * HOUR));
    assertEquals("2 h 30 min", Writing.duration(2.5 * HOUR));
    assertEquals("1 day", Writing.duration(DAY));
    assertEquals(
        "3 days 4 h",
        Writing.duration(3 * DAY + 4 * HOUR + 10 * MINUTE),
        "no minutes next to days");
  }

  @Test
  void datesAndTimesAreWrittenAsInBritain() {
    long moment = at("2026-09-28T09:05:00Z");

    assertEquals("Mon 28 Sept", Writing.day(moment, UTC));
    assertEquals("Mon 28 Sept, 09:05", Writing.dateTime(moment, UTC));
    assertEquals("28 Sept 2026", Writing.date(moment, UTC));
    assertEquals("September 2026", Writing.month(moment, UTC));
    assertEquals("09:05", Writing.time(moment, UTC));
    assertEquals("Thu 12 Nov", Writing.day(at("2026-11-12T10:00:00Z"), UTC));
    assertEquals(
        "Mon 28 Sept, 11:05",
        Writing.dateTime(moment, ZoneId.of("Europe/Amsterdam")),
        "on the clock of the time zone");
  }

  @Test
  void aRangeShowsTheYearOnceOrTwiceWhenItSpansTwoYears() {
    assertEquals(
        "28 Sept \u2013 4 Oct 2026",
        Writing.range(at("2026-09-28T00:00:00Z"), at("2026-10-04T00:00:00Z"), UTC));
    assertEquals(
        "1 Dec 2025 \u2013 31 Jan 2026",
        Writing.range(at("2025-12-01T00:00:00Z"), at("2026-01-31T00:00:00Z"), UTC));
    assertEquals(
        "21 Nov 2026",
        Writing.range(at("2026-11-21T00:00:00Z"), at("2026-11-21T23:59:59.999Z"), UTC),
        "a range within a day is that day");
  }
}
