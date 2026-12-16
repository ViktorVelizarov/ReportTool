package com.example.reportservice.figures;

import java.time.ZoneId;
import java.util.List;

/**
 * The figures of a report, for its text: those of its widgets, in the order that the report is
 * read, over its time frame. They come from the same data as the widgets and cover the same time,
 * so that the text agrees with what the widgets show, and they also have what the widgets do not
 * show (see {@link FigureReader}).
 *
 * @param name the name of the report
 * @param frame the time frame of the report
 * @param zone the time zone of the report, on whose clock its days are counted and its times
 *     written
 * @param widgets the figures of its widgets, from top to bottom and from left to right
 */
public record ReportFigures(String name, TimeFrame frame, ZoneId zone, List<Widget> widgets) {

  /**
   * The figures of a widget. Which parts it has depends on its type: a line chart, a bar chart and
   * a KPI have the attributes that they show over their time ({@code range}), and a bar chart also
   * the interval of its bars; a gauge and an image have the attributes that they show at this
   * moment, and a gauge also its scale; a table has the assets and the attributes that it lists.
   *
   * @param id the ID of the widget
   * @param name the name that the author gave it; null when it has none
   * @param type its type: barchart, gauge, image, kpi, linechart or table
   * @param range the time that a chart or a KPI shows; null for the other types
   * @param interval the interval of the bars of a bar chart; null for the other types
   * @param scale the scale of a gauge; null for the other types
   * @param entries the attributes that it shows, those that exist; empty for a table
   * @param assets the names of the assets that a table lists; empty for the other types
   * @param attributes the labels of the attributes that a table lists; empty for the other types
   */
  public record Widget(
      String id,
      String name,
      String type,
      Range range,
      BarChart.Interval interval,
      Gauge.Scale scale,
      List<Entry> entries,
      List<String> assets,
      List<String> attributes) {}

  /**
   * The figures of an attribute that a widget shows. An attribute that is a number has its figures
   * over the time of the widget, and over the time just before as {@code previous}; one that is not
   * has none of them.
   *
   * @param asset the name of its asset
   * @param label its label
   * @param unit its units, as they follow a value; empty when it has none
   * @param numeric whether its value is a number
   * @param range the time of its figures
   * @param stats what its measurements sum up to; null without measurements
   * @param analysis what else they say; null without measurements
   * @param previous its figures over the time just before; null when it is not a number
   * @param bars the bars of a bar chart, a set for each method; empty for the other types
   * @param value the value that a KPI, a gauge or an image shows now; null without a value
   * @param afterTimeFrame whether that value came after the time of the figures: more than an hour
   *     after its end
   * @param change the change that a KPI card shows under its value; null without measurements, and
   *     for the other types
   * @param place where the value lies on the scale of a gauge; null when the gauge shows no number
   *     of the time frame, and for the other types
   */
  public record Entry(
      String asset,
      String label,
      String unit,
      boolean numeric,
      Range range,
      Stats.Summary stats,
      Stats.Analysis analysis,
      Period previous,
      List<BarChart.Bars> bars,
      String value,
      boolean afterTimeFrame,
      String change,
      Gauge.Place place) {}

  /** The figures of an attribute over a time. */
  public record Period(Range range, Stats.Summary stats, Stats.Analysis analysis) {}
}
