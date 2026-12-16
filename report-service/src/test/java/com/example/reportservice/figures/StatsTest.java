package com.example.reportservice.figures;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import com.example.reportservice.figures.Stats.Day;
import com.example.reportservice.figures.Stats.Days;
import com.example.reportservice.figures.Stats.Direction;
import com.example.reportservice.figures.Stats.Gap;
import com.example.reportservice.figures.Stats.Level;
import com.example.reportservice.figures.Stats.Notable;
import com.example.reportservice.figures.Stats.Point;
import com.example.reportservice.figures.Stats.Step;
import com.example.reportservice.figures.Stats.Summary;
import com.example.reportservice.figures.Stats.Trend;
import com.example.reportservice.figures.Stats.Unchanged;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.function.IntToDoubleFunction;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;

/** What the measurements of a time sum up to and what else they say. */
class StatsTest {

  private static final long HOUR = 3_600_000;
  private static final long DAY = 24 * HOUR;
  private static final ZoneId UTC = ZoneOffset.UTC;

  /** A Monday, at midnight. */
  private static final long MONDAY = Instant.parse("2026-11-09T00:00:00Z").toEpochMilli();

  /** Measurements once an hour from the moment start, with these values. */
  private static List<Point> hourly(long start, double... values) {
    List<Point> points = new ArrayList<>();
    for (int index = 0; index < values.length; index++) {
      points.add(new Point(start + index * HOUR, values[index]));
    }
    return points;
  }

  /** Measurements once an hour from Monday on: count of them, each the value for its hour. */
  private static List<Point> hourly(int count, IntToDoubleFunction valueAt) {
    return hourly(MONDAY, IntStream.range(0, count).mapToDouble(valueAt::applyAsDouble).toArray());
  }

  /** As {@link #hourly(int, IntToDoubleFunction)}, with a little up and down by the hour. */
  private static List<Point> wobbly(int count, IntToDoubleFunction valueAt) {
    return hourly(count, hour -> valueAt.applyAsDouble(hour) + (hour % 2 == 1 ? 0.5 : -0.5));
  }

  /** Measurements once an hour over whole days from Monday on, each day at its own value. */
  private static List<Point> daily(double... values) {
    List<Point> points = new ArrayList<>();
    for (int day = 0; day < values.length; day++) {
      double[] hours = new double[24];
      Arrays.fill(hours, values[day]);
      points.addAll(hourly(MONDAY + day * DAY, hours));
    }
    return points;
  }

  private static Point shifted(Point point, int days) {
    return new Point(point.x() + days * DAY, point.y());
  }

  /** The time of the measurements, from the first to the last. */
  private static Range spanOf(List<Point> points) {
    return new Range(points.getFirst().x(), points.getLast().x());
  }

  /** A time of this many whole days from Monday on. */
  private static Range daysFromMonday(int count) {
    return new Range(MONDAY, MONDAY + count * DAY);
  }

  private static Stats.Analysis analyze(List<Point> points, Range range) {
    return Stats.analyze(points, range, UTC);
  }

  private static Summary summary(double mean, double deviation, double min, double max) {
    return new Summary(3, mean, deviation, min, 0, max, 0, mean, mean, 0);
  }

  @Test
  void summarizeFindsTheMeanTheSpreadTheExtremesTheFirstAndTheLatestValue() {
    Summary stats =
        Stats.summarize(
            List.of(new Point(1, 4), new Point(2, 10), new Point(3, 1), new Point(4, 5)));

    assertEquals(
        new Summary(4, 5, Math.sqrt((1 + 25 + 16 + 0) / 4.0), 1, 3, 10, 2, 4, 5, 4), stats);
    assertNull(Stats.summarize(List.of()));
  }

  @Test
  void aChangeFromTheTimeBeforeIsNotableFromHalfAStandardDeviationOfTheTimeItself() {
    Summary now = summary(10, 4, 2, 18);

    assertEquals(
        new Notable(false, false, false),
        Stats.notableChanges(now, summary(11, 0, 2.5, 17)),
        "all within 2, half a standard deviation");
    assertEquals(new Notable(true, true, true), Stats.notableChanges(now, summary(12, 0, 4, 16)));
    assertEquals(
        new Notable(true, false, false),
        Stats.notableChanges(now, summary(8, 0, 0, 30)),
        "a lowest or highest that this time did not go beyond is no change");
    Summary still = summary(0, 0, 0, 0);
    assertEquals(
        new Notable(true, false, false),
        Stats.notableChanges(still, summary(-30, 0, -120, 0)),
        "a value that never changed now: any change of the average counts");
    assertEquals(new Notable(false, false, false), Stats.notableChanges(still, still));
  }

  @Test
  void percentChangeComparesWithThePreviousValue() {
    assertEquals(10, Stats.percentChange(110, 100));
    assertEquals(-10, Stats.percentChange(90, 100));
    assertEquals(150, Stats.percentChange(5, -10));
    assertNull(Stats.percentChange(5, 0));
  }

  @Test
  void theChangeOfAKpiIsTheOneItsCardShows() {
    Map<String, String> changes =
        Map.of(
            "20.4 23.6", "+3",
            "23.6 20.4", "-3",
            "20 20.4", "0",
            "20 19.6", "0",
            "-2 4", "+6");
    changes.forEach((values, change) -> assertEquals(change, cardChange(values, false), values));

    Map<String, String> percentages =
        Map.of(
            "20 23", "+15%",
            "20 17", "-15%",
            "20 20.05", "0%",
            "-10 -5", "-50%",
            "0 5", "0%",
            "5 0", "0%");
    percentages.forEach((values, change) -> assertEquals(change, cardChange(values, true), values));
  }

  /** The change of a card from the first value to the latest, given as "first latest". */
  private static String cardChange(String values, boolean asPercentage) {
    String[] parts = values.split(" ");
    double first = Double.parseDouble(parts[0]);
    double latest = Double.parseDouble(parts[1]);
    return Stats.cardChange(new Summary(2, 0, 0, 0, 0, 0, 0, first, latest, 0), asPercentage);
  }

  @Test
  void dataPointsThatAreNotThereSayNothing() {
    assertNull(analyze(List.of(), new Range(MONDAY, MONDAY + DAY)));
  }

  @Test
  void theBiggestRiseAndDropAreBetweenTwoMeasurementsInARow() {
    List<Point> points = hourly(MONDAY, 10, 12, 9, 15, 15, 7);

    Stats.Analysis analysis = analyze(points, spanOf(points));

    assertEquals(new Step(6, MONDAY + 2 * HOUR, MONDAY + 3 * HOUR), analysis.rise());
    assertEquals(new Step(-8, MONDAY + 4 * HOUR, MONDAY + 5 * HOUR), analysis.drop());
    List<Point> flat = hourly(MONDAY, 4, 4, 4);
    assertNull(analyze(flat, spanOf(flat)).rise());
    assertNull(analyze(flat, spanOf(flat)).drop());
  }

  @Test
  void aRiseOrDropAcrossATimeWithoutDataIsNotSuddenAndDoesNotCount() {
    // hourly, but nothing from 04:00 to 14:00, and the value is much lower after it
    List<Point> points = new ArrayList<>(hourly(MONDAY, 50, 51, 50, 52, 50));
    points.addAll(hourly(MONDAY + 14 * HOUR, 10, 11, 10, 12));

    Stats.Analysis analysis = analyze(points, spanOf(points));

    assertEquals(new Step(-2, MONDAY + 3 * HOUR, MONDAY + 4 * HOUR), analysis.drop());
    assertEquals(new Step(2, MONDAY + 2 * HOUR, MONDAY + 3 * HOUR), analysis.rise());
  }

  @Test
  void theTrendComparesTheFirstHalfOfTheTimeWithTheSecond() {
    Range range = new Range(MONDAY, MONDAY + 10 * HOUR);

    assertEquals(
        new Trend(Direction.RISING, 10, 20),
        analyze(hourly(MONDAY, 10, 10, 10, 10, 10, 20, 20, 20, 20, 20), range).trend());
    assertEquals(
        Direction.FALLING,
        analyze(hourly(MONDAY, 20, 20, 20, 20, 20, 10, 10, 10, 10, 10), range).trend().direction());
    assertEquals(
        Direction.STEADY,
        analyze(hourly(MONDAY, 10, 12, 10, 12, 10, 12, 10, 12, 10, 12), range).trend().direction(),
        "a wave is no trend");
    assertEquals(
        Direction.STEADY,
        analyze(hourly(MONDAY, 5, 5, 5, 5, 5, 5, 5, 5, 5, 5), range).trend().direction());
    assertNull(
        analyze(hourly(MONDAY, 10, 20, 30), new Range(MONDAY, MONDAY + 30 * HOUR)).trend(),
        "too few measurements in the second half");
  }

  @Test
  void aLevelChangeIsAMomentFromWhichTheValueStaysAtAnotherLevel() {
    List<Point> points = wobbly(48, hour -> hour < 20 ? 10 : 20);

    assertEquals(new Level(MONDAY + 20 * HOUR, 10, 20), analyze(points, spanOf(points)).level());
    List<Point> fewer = points.subList(15, 24);
    assertNull(analyze(fewer, spanOf(fewer)).level(), "nine measurements are too few");
  }

  @Test
  void aSlowDriftAPeakThatComesBackDownAndADailyWaveAreNoLevelChange() {
    Map<String, List<Point>> series =
        Map.of(
            "drift", wobbly(48, hour -> hour / 2.0),
            "peak", wobbly(48, hour -> hour >= 20 && hour < 26 ? 40 : 10),
            "wave", wobbly(72, hour -> 10 + 5 * Math.sin(2 * Math.PI * hour / 24)));

    series.forEach((name, points) -> assertNull(analyze(points, spanOf(points)).level(), name));
  }

  @Test
  void aWholeDayStandsOutWhenItsAverageLiesFarOutsideThatOfANormalDay() {
    List<Point> points = daily(10, 10, 11, 2, 10, 10, 11);

    // the middle half of the days averages 10 to 10.5; Thursday lies far below it
    assertEquals(
        new Days(10, 10.5, List.of(new Day(MONDAY + 3 * DAY, 2, 24, false)), List.of(), 24),
        analyze(points, daysFromMonday(7)).days());
    assertNull(
        analyze(daily(10, 11, 12, 13, 14, 15, 16), daysFromMonday(7)).days(),
        "days that differ evenly have none that stands out");
  }

  @Test
  void severalDaysCanStandOutBelowAndAboveANormalDayTheFurthestOutFirst() {
    Days days = analyze(daily(10, 10, 3, 10, 11, 2, 10, 30, 10, 11), daysFromMonday(10)).days();

    assertEquals(
        List.of(MONDAY + 5 * DAY, MONDAY + 2 * DAY),
        days.below().stream().map(Day::key).toList(),
        "two low days do not hide each other");
    assertEquals(List.of(MONDAY + 7 * DAY), days.above().stream().map(Day::key).toList());
  }

  @Test
  void aSmallDifferenceDoesNotStandOutAlsoWhenTheOtherDaysAreAllAlike() {
    // every day runs from 0 to 46 by the hour, and Monday is 1.5 higher all day
    List<Point> points = hourly(7 * 24, hour -> 2 * (hour % 24) + (hour < 24 ? 1.5 : 0));

    assertNull(analyze(points, daysFromMonday(7)).days());
  }

  @Test
  void aDayThatStandsOutWithFewerMeasurementsThanUsualSaysSo() {
    // Thursday has measurements from 00:00 to 11:00 only, all of them high
    List<Point> points = new ArrayList<>(daily(10, 10, 10));
    points.addAll(hourly(12, hour -> 20).stream().map(point -> shifted(point, 3)).toList());
    points.addAll(
        daily(10, 10, 10, 10, 10, 10, 10).stream()
            .filter(point -> point.x() >= MONDAY + 4 * DAY)
            .toList());

    assertEquals(
        List.of(new Day(MONDAY + 3 * DAY, 20, 12, true)),
        analyze(points, daysFromMonday(7)).days().above());
  }

  @Test
  void onlyTheDaysThatTheTimeCoversWholeAreComparedAndOnlyFourOrMoreOfThem() {
    // from Monday noon to Sunday noon: Monday and Sunday are covered in part, and only their hours
    // are high
    Range range = new Range(MONDAY + 12 * HOUR, MONDAY + 6 * DAY + 12 * HOUR);
    List<Point> points =
        hourly(
            range.from(),
            IntStream.range(0, 145)
                .mapToDouble(index -> index < 12 || index > 132 ? 100 : 10)
                .toArray());

    assertNull(analyze(points, range).days());
    assertNull(
        analyze(daily(10, 10, 2), daysFromMonday(3)).days(),
        "three whole days are too few to compare");
  }

  @Test
  void theLongestTimeWithoutMeasurementsIsFoundWhenItIsMuchLongerThanTheUsualPause() {
    List<Point> regular = hourly(24, hour -> 1);
    List<Point> holed = new ArrayList<>(regular.subList(0, 5));
    holed.addAll(regular.subList(15, 24)); // nothing from 05:00 to 15:00

    assertNull(analyze(regular, spanOf(regular)).gap());
    assertEquals(
        new Gap(MONDAY + 4 * HOUR, MONDAY + 15 * HOUR, 11 * HOUR, null),
        analyze(holed, spanOf(holed)).gap(),
        "a time without four whole days has no normal day to compare with");
    Range lateEnd = new Range(regular.getFirst().x(), regular.getLast().x() + 20 * HOUR);
    assertEquals(
        new Gap(MONDAY + 23 * HOUR, MONDAY + 43 * HOUR, 20 * HOUR, null),
        analyze(regular, lateEnd).gap(),
        "also at the end of the time");
  }

  @Test
  void aTimeWithoutMeasurementsThatComesEveryNightIsNotFarLongerThanUsualAMuchLongerOneIs() {
    // a week measured every hour from 05:00 to 21:00, so without measurements for 8 hours every
    // night
    List<Point> nightly =
        hourly(7 * 24, hour -> 1).stream()
            .filter(point -> hourOfDay(point) >= 5 && hourOfDay(point) <= 21)
            .toList();
    assertNull(analyze(nightly, daysFromMonday(7)).gap(), "every night alike");

    // and on Thursday nothing from 05:00 on: the pause runs from Wednesday 21:00 to Friday 05:00
    List<Point> outage =
        nightly.stream()
            .filter(point -> point.x() < MONDAY + 3 * DAY || point.x() >= MONDAY + 4 * DAY)
            .toList();
    assertEquals(
        new Gap(
            MONDAY + 2 * DAY + 21 * HOUR,
            MONDAY + 4 * DAY + 5 * HOUR,
            32 * HOUR,
            (double) 8 * HOUR),
        analyze(outage, daysFromMonday(7)).gap());
  }

  private static long hourOfDay(Point point) {
    return (point.x() - MONDAY) / HOUR % 24;
  }

  /**
   * A week of hourly measurements whose value changes every hour, apart from the hours of stuck,
   * when it is 99, and, with quietNights, from 03:00 to 05:00 every night, when it stays the same
   * for 2 hours.
   */
  private static List<Point> week(List<Integer> stuck, boolean quietNights) {
    return hourly(
        7 * 24,
        hour -> {
          if (stuck.contains(hour)) {
            return 99;
          }
          return quietNights && hour % 24 >= 3 && hour % 24 <= 5 ? -1 : hour;
        });
  }

  /** The hours from Thursday at the first hour to Thursday at the last, both included. */
  private static List<Integer> thursday(int first, int last) {
    return IntStream.rangeClosed(3 * 24 + first, 3 * 24 + last).boxed().toList();
  }

  @Test
  void aValueStoodStillFarLongerThanUsualWhenItStaysTheSameThreeTimesAsLongAsOnANormalDay() {
    // every night the value stays the same for 2 hours; on Thursday from 06:00 to 18:00, for 12
    assertEquals(
        new Unchanged(99, MONDAY + 3 * DAY + 6 * HOUR, MONDAY + 3 * DAY + 18 * HOUR, 13, 2 * HOUR),
        analyze(week(thursday(6, 18), true), daysFromMonday(7)).unchanged());
    assertNull(
        analyze(week(thursday(6, 11), true), daysFromMonday(7)).unchanged(),
        "5 hours, less than 3 times 2");
    assertNull(
        analyze(week(List.of(), true), daysFromMonday(7)).unchanged(),
        "no stretch of six measurements in a row");

    // a value that changes at every measurement on a normal day: six measurements in a row are
    // enough
    assertEquals(
        new Unchanged(99, MONDAY + 3 * DAY + 6 * HOUR, MONDAY + 3 * DAY + 11 * HOUR, 6, 0),
        analyze(week(thursday(6, 11), false), daysFromMonday(7)).unchanged());
    assertNull(
        analyze(week(thursday(6, 10), false), daysFromMonday(7)).unchanged(), "five are not");

    List<Point> threeDays =
        week(thursday(6, 18), true).stream()
            .filter(point -> point.x() >= MONDAY + DAY && point.x() < MONDAY + 4 * DAY)
            .toList();
    assertNull(
        analyze(threeDays, new Range(MONDAY + DAY, MONDAY + 4 * DAY)).unchanged(),
        "three whole days are too few to know a normal day");
  }

  @Test
  void daysAreCountedOnTheClockOfTheTimeZone() {
    // seven days at their own values on the clock of New York, which is 5 hours behind UTC in
    // November
    ZoneId newYork = ZoneId.of("America/New_York");
    long start = MONDAY + 5 * HOUR;
    List<Point> points = new ArrayList<>();
    double[] values = {10, 10, 11, 2, 10, 10, 11};
    for (int day = 0; day < values.length; day++) {
      for (int hour = 0; hour < 24; hour++) {
        points.add(new Point(start + day * DAY + hour * HOUR, values[day]));
      }
    }

    Days days = Stats.analyze(points, new Range(start, start + 7 * DAY), newYork).days();

    assertEquals(
        List.of(new Day(start + 3 * DAY, 2, 24, false)),
        days.below(),
        "Thursday from its midnight in New York");
  }
}
