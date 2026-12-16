package com.example.reportservice.figures;

import java.time.Instant;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.Map;

/**
 * The time frame of a report, as the web interface has it ({@code resolvePeriod} in
 * js/model/periods.js): the last 7, 30 or 90 days up to the last full hour, or the calendar month
 * or quarter before the one of the moment that the report is made for, on the clock of the time
 * zone of the report.
 *
 * @param id the ID of the time frame, such as {@code last7}
 * @param label its name, such as "Last 7 days"
 * @param start its first moment, Unix milliseconds
 * @param end its last moment, Unix milliseconds
 */
public record TimeFrame(String id, String label, long start, long end) {

  private static final long HOUR = 3_600_000;
  private static final long DAY = 24 * HOUR;
  private static final long SECOND = 1000;

  private static final Map<String, String> LABELS =
      Map.of(
          "last7", "Last 7 days",
          "last30", "Last 30 days",
          "last90", "Last 90 days",
          "lastMonth", "Last month",
          "lastQuarter", "Last quarter");

  private static final Map<String, Integer> LAST_DAYS =
      Map.of("last7", 7, "last30", 30, "last90", 90);

  /** Whether the web interface has a time frame with the ID. */
  public static boolean exists(String periodId) {
    return LABELS.containsKey(periodId);
  }

  /**
   * The time frame with the ID of a report that is made for the moment, on the clock of the zone.
   *
   * @throws IllegalArgumentException for a time frame that the web interface does not have
   */
  public static TimeFrame of(String periodId, Instant asOf, ZoneId zone) {
    String label = LABELS.get(periodId);
    if (label == null) {
      throw new IllegalArgumentException("unknown time frame: " + periodId);
    }
    ZonedDateTime now = asOf.atZone(zone);
    int year = now.getYear();
    int month = now.getMonthValue() - 1;
    return switch (periodId) {
      case "lastMonth" ->
          new TimeFrame(
              periodId,
              label,
              Dates.startOfDay(year, month - 1, 1, zone),
              Dates.startOfDay(year, month, 1, zone) - 1);
      case "lastQuarter" -> {
        int quarter = month / 3 * 3;
        yield new TimeFrame(
            periodId,
            label,
            Dates.startOfDay(year, quarter - 3, 1, zone),
            Dates.startOfDay(year, quarter, 1, zone) - 1);
      }
      default -> {
        long end = Math.floorDiv(asOf.toEpochMilli(), HOUR) * HOUR;
        yield new TimeFrame(periodId, label, end - LAST_DAYS.get(periodId) * DAY, end);
      }
    };
  }

  /**
   * The days of the time frame with the ID of a report that is made for the moment, such as "28
   * Sept \u2013 4 Oct 2026", as the cover of the report has them.
   *
   * @throws IllegalArgumentException for a time frame that the web interface does not have
   */
  public static String days(String periodId, Instant asOf, ZoneId zone) {
    TimeFrame frame = of(periodId, asOf, zone);
    return Writing.range(frame.start(), frame.end(), zone);
  }

  /** The date of the moment on the clock of the zone, such as "4 Oct 2026". */
  public static String date(Instant at, ZoneId zone) {
    return Writing.date(at.toEpochMilli(), zone);
  }

  /** The time frame as a range of time. */
  public Range range() {
    return new Range(start, end);
  }

  /**
   * The range that ends right before the range starts, to compare it with. A range of whole
   * calendar months, as the last month and the last quarter are, has the same number of calendar
   * months before it: September before October, however long each is and wherever summer time ends.
   * Any other range has one of the same length before it. A range ends at its last millisecond (a
   * calendar month) or at the moment the next one starts (the last 7 days, which end on the hour);
   * its length in whole seconds is the same for both, so the range before starts at the same time
   * of day as the range.
   */
  public static Range previous(Range range, ZoneId zone) {
    long from = range.from();
    if (startsMonth(from, zone) && startsMonth(range.to() + 1, zone)) {
      ZonedDateTime start = Instant.ofEpochMilli(from).atZone(zone);
      ZonedDateTime next = Instant.ofEpochMilli(range.to() + 1).atZone(zone);
      int months =
          (next.getYear() - start.getYear()) * 12 + next.getMonthValue() - start.getMonthValue();
      return new Range(
          Dates.startOfDay(start.getYear(), start.getMonthValue() - 1 - months, 1, zone), from - 1);
    }
    long length = Math.round((range.to() - from) / (double) SECOND) * SECOND;
    return new Range(from - length, from - 1);
  }

  /** Whether the moment is the first moment of a calendar month on the clock of the zone. */
  private static boolean startsMonth(long at, ZoneId zone) {
    ZonedDateTime date = Instant.ofEpochMilli(at).atZone(zone);
    return at == Dates.startOfDay(date.getYear(), date.getMonthValue() - 1, 1, zone);
  }
}
