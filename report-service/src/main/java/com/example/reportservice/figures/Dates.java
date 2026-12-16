package com.example.reportservice.figures;

import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;

/**
 * Moments counted on the clock of a time zone as the web interface counts them, with the {@code
 * Date} of JavaScript: a local date and time that the clock skips, when summer time starts, is
 * moved on by the length of the skip, and one that the clock passes twice, when it ends, is the
 * first of the two. A day of the month that lies past the end of its month carries over into the
 * next one, as in JavaScript.
 */
final class Dates {

  private Dates() {}

  /** The moment of a local date and time in the zone, in Unix milliseconds. */
  static long at(LocalDateTime local, ZoneId zone) {
    return ZonedDateTime.ofLocal(local, zone, null).toInstant().toEpochMilli();
  }

  /** The local date and time of the moment in the zone. */
  static LocalDateTime local(long at, ZoneId zone) {
    return LocalDateTime.ofInstant(Instant.ofEpochMilli(at), zone);
  }

  /**
   * The start of a day as JavaScript's {@code new Date(year, month, day)} has it: {@code month}
   * counts from 0 and {@code day} from 1, and either may lie outside its range.
   */
  static long startOfDay(int year, long month, long day, ZoneId zone) {
    return at(LocalDate.of(year, 1, 1).plusMonths(month).plusDays(day - 1).atStartOfDay(), zone);
  }

  /** The start of the day that the moment is in. */
  static long startOfDay(long at, ZoneId zone) {
    return at(local(at, zone).toLocalDate().atStartOfDay(), zone);
  }

  /** The start of the day after the one that the moment is in. */
  static long startOfNextDay(long at, ZoneId zone) {
    return at(local(at, zone).toLocalDate().plusDays(1).atStartOfDay(), zone);
  }

  /** Whether the dates of the two moments are the same in the zone. */
  static boolean sameDay(long first, long second, ZoneId zone) {
    return local(first, zone).toLocalDate().equals(local(second, zone).toLocalDate());
  }
}
