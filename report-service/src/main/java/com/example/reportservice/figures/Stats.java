package com.example.reportservice.figures;

import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.DoublePredicate;

/**
 * Figures computed from the measurements of an attribute ({@link Point}s, oldest first): what they
 * sum up to ({@link #summarize}), and what else they say ({@link #analyze}), which the AI is given
 * besides what the widgets show.
 */
public final class Stats {

  /** A measurement: its moment in Unix milliseconds and its value. */
  record Point(long x, double y) {}

  /**
   * What the measurements of a time sum up to.
   *
   * @param count how many there are
   * @param mean their average
   * @param deviation their standard deviation
   * @param min the lowest value, the first one when it occurs more than once
   * @param minAt when it was measured
   * @param max the highest value, the first one when it occurs more than once
   * @param maxAt when it was measured
   * @param first the first value
   * @param latest the last value
   * @param latestAt when it was measured
   */
  public record Summary(
      int count,
      double mean,
      double deviation,
      double min,
      long minAt,
      double max,
      long maxAt,
      double first,
      double latest,
      long latestAt) {}

  /**
   * What else the measurements of a time say, each part null when there is too little data for it
   * or nothing to say.
   *
   * @param rise the biggest rise between two measurements in a row
   * @param drop the biggest drop between two measurements in a row
   * @param level a moment from which the value stayed at another level
   * @param trend the averages of the two halves of the time
   * @param days the whole days whose average stands out from that of a normal day
   * @param gap the longest time without measurements, when it is far longer than usual
   * @param unchanged the longest time in which the value did not change, when it is far longer than
   *     usual
   */
  public record Analysis(
      Step rise, Step drop, Level level, Trend trend, Days days, Gap gap, Unchanged unchanged) {}

  /**
   * A change between two measurements in a row: from the moment of the one to that of the other.
   */
  public record Step(double change, long from, long to) {}

  /** A moment from which the value stayed at another level, with the averages before and after. */
  public record Level(long at, double before, double after) {}

  /** How the value went from the first half of a time to the second. */
  public enum Direction {
    STEADY,
    RISING,
    FALLING
  }

  /** The averages of the first and the second half of a time, and the trend that they make. */
  public record Trend(Direction direction, double firstHalf, double secondHalf) {}

  /**
   * The whole days whose average stands out, the furthest out first.
   *
   * @param low the average of a normal day, from
   * @param high to
   * @param below the days below a normal day
   * @param above the days above a normal day
   * @param usualCount the usual number of measurements in a day
   */
  public record Days(
      double low, double high, List<Day> below, List<Day> above, double usualCount) {}

  /**
   * A whole day: its start, its average and its number of measurements, and whether that is few:
   * less than {@link #FEW_MEASUREMENTS} of the usual number.
   */
  public record Day(long key, double mean, int count, boolean few) {}

  /**
   * A time without measurements, with the longest one on a normal day; that is null without a
   * normal day to compare with.
   */
  public record Gap(long from, long to, long duration, Double usual) {}

  /**
   * A time in which the value stayed the same: the value, from the first to the last of the count
   * of measurements, with how long it stays the same on a normal day (0 when it changes at every
   * measurement).
   */
  public record Unchanged(double value, long from, long to, int count, double usual) {}

  /** Which figures of a time changed notably from the time before. */
  public record Notable(boolean mean, boolean min, boolean max) {}

  private static final double HOUR = 3_600_000;

  /** A figure changed notably when it moved this many standard deviations of the time itself. */
  private static final double NOTABLE_DEVIATIONS = 0.5;

  /** A pause between two measurements is a time without data from this many usual pauses. */
  private static final double GAP_FACTOR = 3;

  /**
   * The fewest measurements in a row with the same value that count as a value that stood still.
   */
  private static final int MIN_UNCHANGED = 6;

  /**
   * A time without measurements, or in which the value stayed the same, is far longer than usual
   * when it lasts this many times as long as the longest one on a normal day, or longer.
   */
  private static final double FAR_LONGER_TIMES = 3;

  /** The fewest measurements in a day that an average of it is taken from. */
  private static final int MIN_IN_DAY = 2;

  /** The fewest whole days that are compared with each other to find the days that stand out. */
  private static final int MIN_DAYS = 4;

  /**
   * How far outside a normal day (the range in which the middle half of the days lie) the average
   * of a day must lie to stand out, in widths of that range: 3 is what Tukey called "far out".
   */
  private static final double STAND_OUT_WIDTHS = 3;

  /**
   * The least that the average of a day must differ from the middle day to stand out, in standard
   * deviations of all measurements, so that a small difference does not count when the other days
   * are all much the same.
   */
  private static final double STAND_OUT_DEVIATIONS = 0.25;

  /** A day has few measurements when it has less than this share of the usual number. */
  private static final double FEW_MEASUREMENTS = 0.75;

  /** The halves of a time differ when their averages are this many standard deviations apart. */
  private static final double TREND_DEVIATIONS = 0.5;

  /** The fewest measurements that a level change is looked for in. */
  private static final int MIN_FOR_LEVEL = 10;

  /** The least share of the measurements on each side of a level change. */
  private static final double LEVEL_SIDE = 0.15;

  /** A level change leaves at most this share of the scatter that a straight line leaves. */
  private static final double LEVEL_FIT = 0.5;

  /** A level change is at least this many times the scatter that is left around its levels. */
  private static final double LEVEL_SIZE = 3;

  private Stats() {}

  /** What the measurements sum up to, or null without measurements. */
  static Summary summarize(List<Point> points) {
    if (points.isEmpty()) {
      return null;
    }
    Point min = points.getFirst();
    Point max = points.getFirst();
    double sum = 0;
    for (Point point : points) {
      sum += point.y();
      if (point.y() < min.y()) {
        min = point;
      }
      if (point.y() > max.y()) {
        max = point;
      }
    }
    Point latest = points.getLast();
    double mean = sum / points.size();
    return new Summary(
        points.size(),
        mean,
        deviation(values(points), mean),
        min.y(),
        min.x(),
        max.y(),
        max.x(),
        points.getFirst().y(),
        latest.y(),
        latest.x());
  }

  /** The change from previous to current in percent, or null when previous is 0. */
  public static Double percentChange(double current, double previous) {
    return previous == 0 ? null : (current - previous) / Math.abs(previous) * 100;
  }

  /**
   * Which figures of a time changed notably from the time just before: the average when it moved
   * {@link #NOTABLE_DEVIATIONS} standard deviations of the time or more, the lowest when it lies
   * that far below the lowest of the time before, and the highest when it lies that far above its
   * highest. In a time in which the value never changed, any change counts.
   */
  public static Notable notableChanges(Summary current, Summary previous) {
    double reach = NOTABLE_DEVIATIONS * current.deviation();
    return new Notable(
        notable(Math.abs(current.mean() - previous.mean()), reach),
        notable(previous.min() - current.min(), reach),
        notable(current.max() - previous.max(), reach));
  }

  private static boolean notable(double change, double reach) {
    return change > 0 && change >= reach;
  }

  /**
   * The change from the first to the latest measurement as OpenRemote's KPI card shows it under its
   * value: the difference as a whole number ("+3", "-2", "0"), or as a whole percentage of the
   * first value ("+12%"), which is 0% when either value is 0.
   */
  static String cardChange(Summary stats, boolean asPercentage) {
    if (!asPercentage) {
      return signed(Math.round(stats.latest() - stats.first()));
    }
    boolean both = stats.first() != 0 && stats.latest() != 0;
    double first = stats.first();
    return signed(both ? Math.round((stats.latest() - first) / first * 100) : 0) + "%";
  }

  private static String signed(long number) {
    return (number > 0 ? "+" : "") + number;
  }

  /**
   * What else the measurements of a time say: the biggest rise and drop between two measurements in
   * a row, a moment from which the value stayed at another level, the trend from the first half of
   * the time to the second, the whole days that stand out from a normal day, and the longest time
   * without measurements and the longest time with the same value, each when it is far longer than
   * usual. Days are counted on the clock of the zone. Null without measurements.
   */
  static Analysis analyze(List<Point> points, Range range, ZoneId zone) {
    if (points.isEmpty()) {
      return null;
    }
    double[] values = values(points);
    double mean = average(values);
    double deviation = deviation(values, mean);
    Double pause = usualPause(points);
    Step[] steps = biggestSteps(points, pause);
    return new Analysis(
        steps[0],
        steps[1],
        levelChange(points),
        trendOf(points, range, deviation),
        daysThatStandOut(points, range, deviation, zone),
        longestGap(points, range, pause, zone),
        unchangedFarLongerThanUsual(points, range, zone));
  }

  private static double[] values(List<Point> points) {
    return points.stream().mapToDouble(Point::y).toArray();
  }

  private static double average(double[] values) {
    double sum = 0;
    for (double value : values) {
      sum += value;
    }
    return sum / values.length;
  }

  private static double deviation(double[] values, double mean) {
    double[] squares = new double[values.length];
    for (int index = 0; index < values.length; index++) {
      squares[index] = (values[index] - mean) * (values[index] - mean);
    }
    return Math.sqrt(average(squares));
  }

  /** The value at a share (0 to 1) of values sorted from low to high, between its neighbours. */
  private static double quantile(double[] sorted, double share) {
    double position = (sorted.length - 1) * share;
    int below = (int) Math.floor(position);
    return sorted[below] + (sorted[(int) Math.ceil(position)] - sorted[below]) * (position - below);
  }

  private static double median(double[] values) {
    double[] sorted = values.clone();
    Arrays.sort(sorted);
    return quantile(sorted, 0.5);
  }

  /** The usual time between two measurements in a row: the median; null with fewer than two. */
  private static Double usualPause(List<Point> points) {
    if (points.size() < 2) {
      return null;
    }
    double[] pauses = new double[points.size() - 1];
    for (int index = 1; index < points.size(); index++) {
      pauses[index - 1] = points.get(index).x() - points.get(index - 1).x();
    }
    return median(pauses);
  }

  private static boolean isNothing(Double number) {
    return number == null || number == 0;
  }

  /**
   * The biggest rise and the biggest drop between two measurements in a row, either null. Two
   * measurements with a time without data between them are not compared: what changed between them
   * was not sudden.
   */
  private static Step[] biggestSteps(List<Point> points, Double pause) {
    double longest = isNothing(pause) ? Double.POSITIVE_INFINITY : GAP_FACTOR * pause;
    Step rise = null;
    Step drop = null;
    for (int index = 1; index < points.size(); index++) {
      Point before = points.get(index - 1);
      Point after = points.get(index);
      if (after.x() - before.x() >= longest) {
        continue;
      }
      Step step = new Step(after.y() - before.y(), before.x(), after.x());
      if (step.change() > 0 && (rise == null || step.change() > rise.change())) {
        rise = step;
      }
      if (step.change() < 0 && (drop == null || step.change() < drop.change())) {
        drop = step;
      }
    }
    return new Step[] {rise, drop};
  }

  /**
   * The averages of the first and the second half of the time and the trend that they make: steady
   * when they are less than {@link #TREND_DEVIATIONS} standard deviations apart. Null without two
   * measurements in each half.
   */
  private static Trend trendOf(List<Point> points, Range range, double deviation) {
    double middle = range.from() + (range.to() - range.from()) / 2.0;
    double[] first = points.stream().filter(p -> p.x() < middle).mapToDouble(Point::y).toArray();
    double[] second = points.stream().filter(p -> p.x() >= middle).mapToDouble(Point::y).toArray();
    if (first.length < 2 || second.length < 2) {
      return null;
    }
    double firstHalf = average(first);
    double secondHalf = average(second);
    boolean steady =
        deviation == 0 || Math.abs(secondHalf - firstHalf) < TREND_DEVIATIONS * deviation;
    Direction direction =
        steady ? Direction.STEADY : secondHalf > firstHalf ? Direction.RISING : Direction.FALLING;
    return new Trend(direction, firstHalf, secondHalf);
  }

  /** The scatter that the best straight line through the measurements leaves: squared distances. */
  private static double straightLineScatter(List<Point> points) {
    double[] times = new double[points.size()];
    for (int index = 0; index < times.length; index++) {
      times[index] = (points.get(index).x() - points.getFirst().x()) / HOUR;
    }
    double[] values = values(points);
    double meanTime = average(times);
    double meanValue = average(values);
    double timeSquares = 0;
    double products = 0;
    double valueSquares = 0;
    for (int index = 0; index < times.length; index++) {
      timeSquares += (times[index] - meanTime) * (times[index] - meanTime);
      products += (times[index] - meanTime) * (values[index] - meanValue);
      valueSquares += (values[index] - meanValue) * (values[index] - meanValue);
    }
    return timeSquares != 0 ? valueSquares - products * products / timeSquares : valueSquares;
  }

  /**
   * A moment from which the value stayed at another level, or null. Of the moments with at least
   * {@link #LEVEL_SIDE} of the measurements on each side, the one whose two averages leave the
   * least scatter is taken. It is a level change when that scatter is at most {@link #LEVEL_FIT} of
   * what a straight line leaves, so that a slow drift or the ups and downs of a day are none, and
   * when the change is at least {@link #LEVEL_SIZE} times the scatter that is left (as a standard
   * deviation), so that a small shift is none.
   */
  private static Level levelChange(List<Point> points) {
    int count = points.size();
    if (count < MIN_FOR_LEVEL) {
      return null;
    }
    double[] sums = new double[count + 1];
    double[] squares = new double[count + 1];
    for (int index = 0; index < count; index++) {
      double y = points.get(index).y();
      sums[index + 1] = sums[index] + y;
      squares[index + 1] = squares[index] + y * y;
    }
    int side = (int) Math.ceil(LEVEL_SIDE * count);
    int bestSplit = -1;
    double bestLeft = 0;
    for (int split = side; split <= count - side; split++) {
      double left =
          Math.max(0, scatter(sums, squares, 0, split) + scatter(sums, squares, split, count));
      if (bestSplit < 0 || left < bestLeft) {
        bestSplit = split;
        bestLeft = left;
      }
    }
    double line = straightLineScatter(points);
    if (line <= 0 || bestLeft > LEVEL_FIT * line) {
      return null;
    }
    double before = sums[bestSplit] / bestSplit;
    double after = (sums[count] - sums[bestSplit]) / (count - bestSplit);
    return Math.abs(after - before) >= LEVEL_SIZE * Math.sqrt(bestLeft / count)
        ? new Level(points.get(bestSplit).x(), before, after)
        : null;
  }

  /** The sum of the squared distances of the values from first up to last to their average. */
  private static double scatter(double[] sums, double[] squares, int first, int last) {
    double sum = sums[last] - sums[first];
    return squares[last] - squares[first] - sum * sum / (last - first);
  }

  /**
   * The whole days whose average stands out from that of a normal day, or null when none does or
   * there are fewer than {@link #MIN_DAYS} whole days to compare. A day is keyed by its start in
   * the zone; a day that the time covers only in part is left out, as its average would be that of
   * some hours only, and so is a day with fewer than {@link #MIN_IN_DAY} measurements. A normal day
   * is the range in which the middle half of the averages of the days lie, from the first to the
   * third quartile. A day stands out when its average lies more than {@link #STAND_OUT_WIDTHS}
   * times the width of that range below or above it, and differs from the median day by more than
   * {@link #STAND_OUT_DEVIATIONS} standard deviations of all measurements.
   */
  private static Days daysThatStandOut(
      List<Point> points, Range range, double deviation, ZoneId zone) {
    Map<Long, List<Double>> byDay = new LinkedHashMap<>();
    for (Point point : points) {
      long start = Dates.startOfDay(point.x(), zone);
      if (start >= range.from() && Dates.startOfNextDay(start, zone) - 1 <= range.to()) {
        byDay.computeIfAbsent(start, key -> new ArrayList<>()).add(point.y());
      }
    }
    List<Day> days = new ArrayList<>();
    byDay.forEach(
        (key, values) -> {
          if (values.size() >= MIN_IN_DAY) {
            double[] array = values.stream().mapToDouble(Double::doubleValue).toArray();
            days.add(new Day(key, average(array), values.size(), false));
          }
        });
    if (days.size() < MIN_DAYS) {
      return null;
    }
    double[] means = days.stream().mapToDouble(Day::mean).sorted().toArray();
    double low = quantile(means, 0.25);
    double middle = quantile(means, 0.5);
    double high = quantile(means, 0.75);
    double reach = STAND_OUT_WIDTHS * (high - low);
    double usualCount = median(days.stream().mapToDouble(Day::count).toArray());
    List<Day> below = outside(days, mean -> mean < low - reach, middle, deviation, usualCount);
    List<Day> above = outside(days, mean -> mean > high + reach, middle, deviation, usualCount);
    return below.isEmpty() && above.isEmpty()
        ? null
        : new Days(low, high, below, above, usualCount);
  }

  private static List<Day> outside(
      List<Day> days, DoublePredicate isOutside, double middle, double deviation, double usual) {
    return days.stream()
        .filter(
            day ->
                isOutside.test(day.mean())
                    && Math.abs(day.mean() - middle) > STAND_OUT_DEVIATIONS * deviation)
        .sorted(Comparator.comparingDouble((Day day) -> Math.abs(day.mean() - middle)).reversed())
        .map(
            day ->
                new Day(day.key(), day.mean(), day.count(), day.count() < FEW_MEASUREMENTS * usual))
        .toList();
  }

  /**
   * How long the longest of some spans of time is on a normal day: the median, over the whole days
   * of the time, of the longest span that starts in each day. Null with fewer than {@link
   * #MIN_DAYS} whole days, as there is then no normal day to compare with.
   */
  private static Double usualLongestInDay(List<long[]> spans, Range range, ZoneId zone) {
    Map<Long, Long> longestPerDay = new LinkedHashMap<>();
    for (long[] span : spans) {
      long day = Dates.startOfDay(span[0], zone);
      if (day < range.from() || Dates.startOfNextDay(day, zone) - 1 > range.to()) {
        continue;
      }
      longestPerDay.merge(day, Math.max(0, span[1] - span[0]), Math::max);
    }
    return longestPerDay.size() < MIN_DAYS
        ? null
        : median(longestPerDay.values().stream().mapToDouble(Long::doubleValue).toArray());
  }

  /**
   * The longest time without measurements, also at the start and at the end of the time, when it is
   * far longer than usual, or null. It is when it is {@link #GAP_FACTOR} times the usual pause or
   * longer and, when the time has a normal day to compare with, {@link #FAR_LONGER_TIMES} times the
   * longest time without measurements on a normal day or longer, so that a pause that comes every
   * night does not count.
   */
  private static Gap longestGap(List<Point> points, Range range, Double pause, ZoneId zone) {
    if (isNothing(pause)) {
      return null;
    }
    List<Long> times = new ArrayList<>();
    times.add(Math.min(range.from(), points.getFirst().x()));
    points.forEach(point -> times.add(point.x()));
    times.add(Math.max(range.to(), points.getLast().x()));
    List<long[]> gaps = new ArrayList<>();
    long[] longest = null;
    for (int index = 1; index < times.size(); index++) {
      long[] gap = {times.get(index - 1), times.get(index)};
      gaps.add(gap);
      if (longest == null || gap[1] - gap[0] > longest[1] - longest[0]) {
        longest = gap;
      }
    }
    long duration = longest[1] - longest[0];
    Double usual = usualLongestInDay(gaps, range, zone);
    boolean farLonger =
        duration >= GAP_FACTOR * pause && (usual == null || duration >= FAR_LONGER_TIMES * usual);
    return farLonger ? new Gap(longest[0], longest[1], duration, usual) : null;
  }

  /**
   * The longest time in which the value did not change, when it is far longer than usual, or null:
   * the longest stretch of at least {@link #MIN_UNCHANGED} measurements in a row with the same
   * value, when it lasts {@link #FAR_LONGER_TIMES} times as long as the value stays the same on a
   * normal day, or longer. Null without a normal day to compare with.
   */
  private static Unchanged unchangedFarLongerThanUsual(
      List<Point> points, Range range, ZoneId zone) {
    List<long[]> stretches = new ArrayList<>();
    Unchanged longest = null;
    int start = 0;
    for (int index = 1; index <= points.size(); index++) {
      if (index < points.size() && points.get(index).y() == points.get(start).y()) {
        continue;
      }
      Point first = points.get(start);
      Point last = points.get(index - 1);
      stretches.add(new long[] {first.x(), last.x()});
      int count = index - start;
      if (count >= MIN_UNCHANGED
          && (longest == null || last.x() - first.x() > longest.to() - longest.from())) {
        longest = new Unchanged(first.y(), first.x(), last.x(), count, 0);
      }
      start = index;
    }
    if (longest == null) {
      return null;
    }
    Double usual = usualLongestInDay(stretches, range, zone);
    return usual != null && longest.to() - longest.from() >= FAR_LONGER_TIMES * usual
        ? new Unchanged(longest.value(), longest.from(), longest.to(), longest.count(), usual)
        : null;
  }
}
