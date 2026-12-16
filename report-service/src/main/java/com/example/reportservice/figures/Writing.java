package com.example.reportservice.figures;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Locale;

/**
 * How the figures of a report are written, as the web interface writes them: in English as it is
 * written in Britain, with the dates and times on the clock of the time zone of the report. A
 * number is rounded as the browser rounds it, half away from zero from the shortest decimal that
 * stands for it, so that the text says what the widgets show.
 */
public final class Writing {

  private static final DateTimeFormatter DATE =
      DateTimeFormatter.ofPattern("d MMM yyyy", Locale.UK);
  private static final DateTimeFormatter SHORT_DATE =
      DateTimeFormatter.ofPattern("d MMM", Locale.UK);
  private static final DateTimeFormatter DATE_TIME =
      DateTimeFormatter.ofPattern("EEE d MMM, HH:mm", Locale.UK);
  private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("EEE d MMM", Locale.UK);
  private static final DateTimeFormatter MONTH =
      DateTimeFormatter.ofPattern("MMMM yyyy", Locale.UK);
  private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("HH:mm", Locale.UK);

  private Writing() {}

  /**
   * A number with fewer decimals the larger it is: none from 100, one from 10 and two below, such
   * as "1,234", "12.3" and "1.23"; a dash when it is not a number.
   */
  public static String number(double value) {
    double size = Math.abs(value);
    return number(value, size >= 100 ? 0 : size >= 10 ? 1 : 2);
  }

  /**
   * A number with at most so many decimals and with commas between the thousands, as the browser
   * writes it: "-0" for a negative number that rounds to zero, and a dash when it is not a number.
   */
  static String number(double value, int decimals) {
    if (!Double.isFinite(value)) {
      return "\u2013";
    }
    String digits =
        new BigDecimal(Double.toString(Math.abs(value)))
            .setScale(decimals, RoundingMode.HALF_UP)
            .stripTrailingZeros()
            .toPlainString();
    int point = digits.indexOf('.');
    String whole = point < 0 ? digits : digits.substring(0, point);
    StringBuilder text = new StringBuilder(value < 0 || 1 / value < 0 ? "-" : "");
    for (int index = 0; index < whole.length(); index++) {
      if (index > 0 && (whole.length() - index) % 3 == 0) {
        text.append(',');
      }
      text.append(whole.charAt(index));
    }
    return point < 0 ? text.toString() : text.append(digits.substring(point)).toString();
  }

  /** A number with its unit: "12.4 l/h", or "56%", as a percentage follows the number. */
  public static String value(double value, String unit) {
    String number = number(value);
    if (unit.isEmpty()) {
      return number;
    }
    return unit.equals("%") ? number + "%" : number + " " + unit;
  }

  /** "1 widget", "2 widgets". */
  public static String plural(long count, String word) {
    return count + " " + word + (count == 1 ? "" : "s");
  }

  /**
   * "A", "A and B", "A, B and C", or the first three and the number of the others: "A, B, C and 2
   * more".
   */
  public static String names(List<String> names) {
    if (names.size() <= 3) {
      return names.size() > 1
          ? String.join(", ", names.subList(0, names.size() - 1)) + " and " + names.getLast()
          : String.join("", names);
    }
    return String.join(", ", names.subList(0, 3)) + " and " + (names.size() - 3) + " more";
  }

  /** "12 Nov 2026". */
  public static String date(long at, ZoneId zone) {
    return DATE.format(Instant.ofEpochMilli(at).atZone(zone));
  }

  /** "Wed 18 Nov, 12:00". */
  public static String dateTime(long at, ZoneId zone) {
    return DATE_TIME.format(Instant.ofEpochMilli(at).atZone(zone));
  }

  /** "Thu 12 Nov": a day of the week and the date, without the year. */
  public static String day(long at, ZoneId zone) {
    return DAY.format(Instant.ofEpochMilli(at).atZone(zone));
  }

  /** "October 2026". */
  public static String month(long at, ZoneId zone) {
    return MONTH.format(Instant.ofEpochMilli(at).atZone(zone));
  }

  /** "08:30". */
  public static String time(long at, ZoneId zone) {
    return TIME.format(Instant.ofEpochMilli(at).atZone(zone));
  }

  /** Whether the two moments are on the same day in the zone. */
  public static boolean sameDay(long first, long second, ZoneId zone) {
    return Dates.sameDay(first, second, zone);
  }

  /**
   * "28 Sept \u2013 4 Oct 2026": the year once, or twice when the range spans two years, and one
   * date when it lies within a day.
   */
  public static String range(long start, long end, ZoneId zone) {
    if (Dates.sameDay(start, end, zone)) {
      return date(end, zone);
    }
    boolean sameYear =
        Instant.ofEpochMilli(start).atZone(zone).getYear()
            == Instant.ofEpochMilli(end).atZone(zone).getYear();
    String from =
        sameYear ? SHORT_DATE.format(Instant.ofEpochMilli(start).atZone(zone)) : date(start, zone);
    return from + " \u2013 " + date(end, zone);
  }

  /** A length of time in whole minutes: "45 min", "14 h", "2 h 30 min", "3 days 4 h". */
  public static String duration(double millis) {
    long minutes = Math.round(millis / 60_000);
    long days = Math.floorDiv(minutes, 1440);
    long hours = Math.floorDiv(minutes % 1440, 60);
    long rest = minutes % 60;
    StringBuilder text = new StringBuilder();
    if (days > 0) {
      text.append(plural(days, "day"));
    }
    if (hours > 0) {
      text.append(text.isEmpty() ? "" : " ").append(hours).append(" h");
    }
    if (rest > 0 && days == 0) {
      text.append(text.isEmpty() ? "" : " ").append(rest).append(" min");
    }
    return text.isEmpty() ? "0 min" : text.toString();
  }
}
