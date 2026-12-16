package com.example.reportservice.figures;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * The time frames of a report as the web interface has them (test/model.test.js), and the time
 * before them.
 */
class TimeFrameTest {

  /** The moment of the tests of the web interface, which run in UTC. */
  private static final Instant NOW = Instant.parse("2026-10-04T15:30:00Z");

  private static final ZoneId AMSTERDAM = ZoneId.of("Europe/Amsterdam");
  private static final long HOUR = 3_600_000;

  private static String days(String periodId, Instant asOf) {
    return TimeFrame.days(periodId, asOf, ZoneOffset.UTC);
  }

  private static long at(String instant) {
    return Instant.parse(instant).toEpochMilli();
  }

  /** The range before the time frame of the moment, in UTC. */
  private static Range before(String periodId, String moment) {
    return TimeFrame.previous(
        TimeFrame.of(periodId, Instant.parse(moment), ZoneOffset.UTC).range(), ZoneOffset.UTC);
  }

  @Test
  void aTimeFrameHasItsIdItsLabelAndItsFirstAndLastMoment() {
    assertEquals(
        new TimeFrame(
            "last7", "Last 7 days", at("2026-09-27T15:00:00Z"), at("2026-10-04T15:00:00Z")),
        TimeFrame.of("last7", NOW, ZoneOffset.UTC));
    assertEquals(
        new TimeFrame(
            "lastMonth", "Last month", at("2026-09-01T00:00:00Z"), at("2026-09-30T23:59:59.999Z")),
        TimeFrame.of("lastMonth", NOW, ZoneOffset.UTC));
    assertTrue(TimeFrame.exists("lastQuarter"));
    assertFalse(TimeFrame.exists("last5"));
  }

  @Test
  void theLastDaysEndAtTheLastFullHour() {
    assertEquals("27 Sept \u2013 4 Oct 2026", days("last7", NOW));
    assertEquals("4 Sept \u2013 4 Oct 2026", days("last30", NOW));
    assertEquals("6 Jul \u2013 4 Oct 2026", days("last90", NOW));
  }

  @Test
  void theLastMonthAndQuarterAreTheCalendarOnesBeforeTheMoment() {
    assertEquals("1 Sept \u2013 30 Sept 2026", days("lastMonth", NOW));
    assertEquals("1 Jul \u2013 30 Sept 2026", days("lastQuarter", NOW));
    assertEquals(
        "1 Dec \u2013 31 Dec 2025", days("lastMonth", Instant.parse("2026-01-15T12:00:00Z")));
    assertEquals(
        "1 Oct \u2013 31 Dec 2025", days("lastQuarter", Instant.parse("2026-02-10T12:00:00Z")));
  }

  @Test
  void writesTheYearTwiceForATimeFrameThatSpansTwoYears() {
    assertEquals(
        "11 Dec 2025 \u2013 10 Jan 2026", days("last30", Instant.parse("2026-01-10T12:00:00Z")));
  }

  @Test
  void countsTheDaysOnTheClockOfTheTimeZone() {
    // 00:30 on 1 December in Amsterdam, still 30 November in UTC
    Instant december = Instant.parse("2026-11-30T23:30:00Z");
    assertEquals("1 Nov \u2013 30 Nov 2026", TimeFrame.days("lastMonth", december, AMSTERDAM));
    assertEquals("1 Oct \u2013 31 Oct 2026", days("lastMonth", december));
    assertEquals("1 Dec 2026", TimeFrame.date(december, AMSTERDAM));
    assertEquals("30 Nov 2026", TimeFrame.date(december, ZoneOffset.UTC));

    // 00:30 on 13 December in Amsterdam: the last 7 days up to its midnight
    Instant sunday = Instant.parse("2026-12-12T23:30:00Z");
    assertEquals("6 Dec \u2013 13 Dec 2026", TimeFrame.days("last7", sunday, AMSTERDAM));
    assertEquals("5 Dec \u2013 12 Dec 2026", days("last7", sunday));
  }

  @Test
  void refusesATimeFrameThatTheWebInterfaceDoesNotHave() {
    assertThrows(IllegalArgumentException.class, () -> days("last5", NOW));
  }

  @Test
  void theTimeBeforeTheLastDaysIsAsLongStartsAtTheSameTimeOfDayAndEndsRightBefore() {
    for (Instant moment : List.of(NOW, Instant.parse("2026-11-23T00:00:00Z"))) {
      for (String id : List.of("last7", "last30", "last90")) {
        Range range = TimeFrame.of(id, moment, ZoneOffset.UTC).range();
        Range before = TimeFrame.previous(range, ZoneOffset.UTC);

        assertEquals(range.from() - 1, before.to(), id);
        long length = range.to() - range.from();
        assertTrue(Math.abs(before.to() + 1 - before.from() - length) <= 1, id + ": as long");
        assertEquals(range.from() % HOUR, before.from() % HOUR, id + ": on the hour");
      }
    }
    // the last 7 days up to midnight end when the next day starts: the time before starts at
    // midnight too
    assertEquals(
        new Range(at("2026-11-09T00:00:00Z"), at("2026-11-15T23:59:59.999Z")),
        TimeFrame.previous(
            new Range(at("2026-11-16T00:00:00Z"), at("2026-11-23T00:00:00Z")), ZoneOffset.UTC));
  }

  @Test
  void theTimeBeforeACalendarMonthOrQuarterIsTheMonthOrQuarterBeforeHoweverLongItIs() {
    assertEquals(
        new Range(at("2026-09-01T00:00:00Z"), at("2026-09-30T23:59:59.999Z")),
        before("lastMonth", "2026-11-02T07:00:00Z"),
        "October, 31 days: September, 30");
    assertEquals(
        new Range(at("2026-02-01T00:00:00Z"), at("2026-02-28T23:59:59.999Z")),
        before("lastMonth", "2026-04-10T12:00:00Z"),
        "March: February, 28 days");
    assertEquals(
        new Range(at("2025-11-01T00:00:00Z"), at("2025-11-30T23:59:59.999Z")),
        before("lastMonth", "2026-01-15T12:00:00Z"),
        "December: November, across the new year");
    assertEquals(
        new Range(at("2026-04-01T00:00:00Z"), at("2026-06-30T23:59:59.999Z")),
        before("lastQuarter", "2026-11-02T07:00:00Z"),
        "July to September: April to June");

    // in Amsterdam, October is an hour longer than 31 days, as summer time ends in it; the month
    // before is September
    Range october =
        TimeFrame.of("lastMonth", Instant.parse("2026-11-02T07:00:00Z"), AMSTERDAM).range();
    Range september = TimeFrame.previous(october, AMSTERDAM);
    assertEquals(at("2026-08-31T22:00:00Z"), september.from(), "midnight of 1 September there");
    assertEquals(october.from() - 1, september.to());
  }
}
