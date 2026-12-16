package com.example.reportservice.figures;

import com.example.reportservice.asset.Asset;
import com.example.reportservice.asset.AssetClient;
import com.example.reportservice.asset.Attribute;
import com.example.reportservice.datapoint.Datapoint;
import com.example.reportservice.datapoint.DatapointClient;
import com.example.reportservice.figures.ReportFigures.Entry;
import com.example.reportservice.figures.ReportFigures.Period;
import com.example.reportservice.figures.ReportFigures.Widget;
import com.example.reportservice.figures.Stats.Point;
import com.example.reportservice.model.AssetTypeInfo;
import com.example.reportservice.model.AttributeDescriptor;
import com.example.reportservice.openremote.HttpStatusException;
import com.example.reportservice.openremote.Ids;
import com.example.reportservice.openremote.ManagerApi;
import com.example.reportservice.web.ApiException;
import com.fasterxml.jackson.databind.JsonNode;
import java.io.IOException;
import java.time.Instant;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.Semaphore;

/**
 * Reads the figures of a report from the manager ({@link ReportFigures}), as whoever reads it may
 * read them: the data that its widgets show, read as the widgets read it, and from it what the
 * widgets show and what they do not. Every attribute that is a number has the figures of its
 * measurements over the time of its widget and over the time just before, and a gauge or an image
 * the figures of the time frame of the report; the bars of a bar chart are read as the chart reads
 * them, a gauge has its scale, and a KPI the two figures that its card shows. The prompt for the AI
 * gives the author's choice of them (see {@code Prompt} in the {@code ai} package).
 *
 * <p>The data is read as the web interface read it before the service did: an asset that the realm
 * does not have for the reader, an attribute that it does not have, and an attribute without stored
 * data points have no figures. The reads are made at the same time, at most {@link
 * #MAX_CALLS_AT_A_TIME} at once, and each one only once.
 */
public final class FigureReader implements AutoCloseable {

  /** The types of the values that are numbers, as the charts of OpenRemote count them. */
  private static final Set<String> NUMERIC_TYPES =
      Set.of(
          "positiveInteger",
          "positiveNumber",
          "number",
          "long",
          "integer",
          "bigInteger",
          "negativeInteger",
          "negativeNumber",
          "bigNumber",
          "integerByte",
          "direction");

  /** The most calls to the manager at a time: as many as a browser makes. */
  static final int MAX_CALLS_AT_A_TIME = 6;

  private static final long HOUR = 3_600_000;

  /** An attribute that a widget shows: the reference to it, its asset and the attribute itself. */
  private record Found(JsonNode ref, Asset asset, Attribute attribute) {}

  /** What an attribute has over a time, whatever its widget: see {@link Entry}. */
  private record Series(
      Found item, String unit, boolean numeric, Range range, Period current, Period previous) {}

  @FunctionalInterface
  private interface Task<T, R> {
    R run(T item) throws IOException, InterruptedException;
  }

  @FunctionalInterface
  private interface Call<R> {
    R run() throws IOException, InterruptedException;
  }

  private final AssetClient assets;
  private final DatapointClient datapoints;
  private final String realm;
  private final Map<String, Map<String, List<String>>> modelUnits = new HashMap<>();
  private final TimeFrame frame;
  private final long now;
  private final ZoneId zone;
  private final ExecutorService threads = Executors.newVirtualThreadPerTaskExecutor();
  private final Semaphore calls = new Semaphore(MAX_CALLS_AT_A_TIME);
  private final Map<String, Future<Optional<Asset>>> assetReads = new ConcurrentHashMap<>();
  private final Map<String, Future<List<Point>>> pointReads = new ConcurrentHashMap<>();

  private FigureReader(
      ManagerApi reader,
      List<AssetTypeInfo> model,
      String realm,
      TimeFrame frame,
      long now,
      ZoneId zone) {
    this.assets = new AssetClient(reader);
    this.datapoints = new DatapointClient(reader);
    this.realm = realm;
    this.frame = frame;
    this.now = now;
    this.zone = zone;
    for (AssetTypeInfo type : model) {
      Map<String, List<String>> units =
          modelUnits.computeIfAbsent(type.assetDescriptor().name(), name -> new HashMap<>());
      for (AttributeDescriptor attribute : type.attributeDescriptors()) {
        if (attribute.units() != null) {
          units.putIfAbsent(attribute.name(), attribute.units());
        }
      }
    }
  }

  /**
   * The figures of a report.
   *
   * @param reader the manager's API as whoever reads the report, which gives what they may read
   * @param model the asset model of the manager, which has the units of the attributes that have
   *     none of their own
   * @param realm the realm whose data the report shows
   * @param name the name of the report
   * @param periodId the time frame of the report, which must be one that the web interface has
   * @param asOf the moment that the report is made for
   * @param zone the time zone of the report, on whose clock its time frame and days are counted
   * @param template the layout and the widgets of the report
   * @throws IllegalArgumentException if the template has a widget type or a time window that the
   *     web interface does not have
   * @throws ApiException 413 if an attribute has more data points in its time than the manager
   *     gives in one query
   */
  public static ReportFigures read(
      ManagerApi reader,
      List<AssetTypeInfo> model,
      String realm,
      String name,
      String periodId,
      Instant asOf,
      ZoneId zone,
      JsonNode template)
      throws IOException, InterruptedException {
    TimeFrame frame = TimeFrame.of(periodId, asOf, zone);
    try (FigureReader figures =
        new FigureReader(reader, model, realm, frame, asOf.toEpochMilli(), zone)) {
      List<JsonNode> widgets = new ArrayList<>();
      template.path("widgets").forEach(widgets::add);
      widgets.sort(
          Comparator.comparingDouble(
                  (JsonNode widget) -> widget.path("gridItem").path("y").asDouble())
              .thenComparingDouble(widget -> widget.path("gridItem").path("x").asDouble()));
      return new ReportFigures(name, frame, zone, figures.each(widgets, figures::widget));
    }
  }

  /** Stops the reads that are still running, as when one of them failed. */
  @Override
  public void close() {
    threads.shutdownNow();
  }

  /** The figures of a widget, by its type. */
  private Widget widget(JsonNode widget) throws IOException, InterruptedException {
    String id = widget.path("id").asText();
    String name =
        widget.path("displayName").isTextual() ? widget.get("displayName").asText() : null;
    String type = widget.path("widgetTypeId").asText();
    JsonNode config = widget.path("widgetConfig");
    switch (type) {
      case "kpi", "linechart" -> {
        Range range = WidgetTime.range(type, config, frame, now, zone);
        List<Entry> entries =
            each(
                found(config.path("attributeRefs")),
                item -> type.equals("kpi") ? kpi(item, range, config) : entry(series(item, range)));
        return new Widget(id, name, type, range, null, null, entries, List.of(), List.of());
      }
      case "barchart" -> {
        Range range = WidgetTime.range(type, config, frame, now, zone);
        JsonNode key = config.path("defaultInterval");
        BarChart.Interval interval =
            BarChart.interval(range, key.isMissingNode() ? "auto" : key.asText(null));
        List<Entry> entries =
            each(found(config.path("attributeRefs")), item -> bars(item, range, config, interval));
        return new Widget(id, name, type, range, interval, null, entries, List.of(), List.of());
      }
      case "gauge" -> {
        Gauge.Scale scale = Gauge.scale(config);
        List<Entry> entries =
            each(found(config.path("attributeRefs")), item -> gauge(item, config, scale));
        return new Widget(id, name, type, null, null, scale, entries, List.of(), List.of());
      }
      case "image" -> {
        List<Entry> entries =
            each(found(config.path("attributeRefs")), item -> current(type, item, config));
        return new Widget(id, name, type, null, null, null, entries, List.of(), List.of());
      }
      case "table" -> {
        return table(id, name, config);
      }
      default -> throw new IllegalArgumentException("unknown widget type: " + type);
    }
  }

  /**
   * The attributes that attribute references point to, those that exist, in the order of the
   * references.
   */
  private List<Found> found(JsonNode refs) throws IOException, InterruptedException {
    Set<String> ids = new LinkedHashSet<>();
    refs.forEach(ref -> ids.add(ref.path("id").asText()));
    List<String> idList = new ArrayList<>(ids);
    List<Optional<Asset>> read = each(idList, this::asset);
    List<Found> found = new ArrayList<>();
    for (JsonNode ref : refs) {
      Optional<Asset> asset = read.get(idList.indexOf(ref.path("id").asText()));
      Attribute attribute =
          asset.map(Asset::attributes).map(all -> all.get(ref.path("name").asText())).orElse(null);
      if (attribute != null) {
        found.add(new Found(ref, asset.get(), attribute));
      }
    }
    return found;
  }

  /**
   * An asset of the realm, as the reader may read it; empty when there is no such asset for them.
   */
  private Optional<Asset> asset(String id) throws IOException, InterruptedException {
    if (!Ids.ASSET_ID.matcher(id).matches()) {
      return Optional.empty();
    }
    return result(
        assetReads.computeIfAbsent(
            id, key -> threads.submit(() -> call(() -> assets.get(realm, key)))));
  }

  /**
   * The figures of an attribute over a time and over the time just before it, which is as long, or
   * the month or quarter before. An attribute that is not a number has none.
   */
  private Series series(Found item, Range range) throws IOException, InterruptedException {
    String unit = unitOf(item.asset(), item.attribute());
    if (!NUMERIC_TYPES.contains(item.attribute().type())) {
      return new Series(item, unit, false, range, null, null);
    }
    List<Period> periods =
        each(List.of(range, TimeFrame.previous(range, zone)), time -> period(item, time));
    return new Series(item, unit, true, range, periods.get(0), periods.get(1));
  }

  private Period period(Found item, Range range) throws IOException, InterruptedException {
    List<Point> points = points(item.asset().id(), item.attribute().name(), range);
    return new Period(range, Stats.summarize(points), Stats.analyze(points, range, zone));
  }

  /** An attribute of a line chart, or what all the other kinds of entries have. */
  private Entry entry(Series series) {
    return entry(series, List.of(), null, false, null, null);
  }

  private Entry entry(
      Series series,
      List<BarChart.Bars> bars,
      String value,
      boolean afterTimeFrame,
      String change,
      Gauge.Place place) {
    Attribute attribute = series.item().attribute();
    Period current = series.current();
    return new Entry(
        series.item().asset().name(),
        AttributeText.label(attribute.name(), attribute.meta()),
        series.unit(),
        series.numeric(),
        series.range(),
        current == null ? null : current.stats(),
        current == null ? null : current.analysis(),
        series.previous(),
        bars,
        value,
        afterTimeFrame,
        change,
        place);
  }

  /**
   * An attribute of a KPI: its figures over the period of the KPI, and the two figures that its
   * card shows, the current value and the change from the first to the last data point of the
   * period.
   */
  private Entry kpi(Found item, Range range, JsonNode config)
      throws IOException, InterruptedException {
    Series series = series(item, range);
    Stats.Summary stats = series.current() == null ? null : series.current().stats();
    String change =
        stats == null
            ? null
            : Stats.cardChange(stats, "percentage".equals(config.path("deltaFormat").asText()));
    return entry(
        series,
        List.of(),
        shownValue("kpi", config, item, series.unit()),
        valueAfter(item.attribute(), range),
        change,
        null);
  }

  /**
   * An attribute of a bar chart: its figures, and its bars as the chart reads them, one set for
   * each method of the attribute: per interval of the chart, from the start of the time to just
   * before its end, with the intervals without data points.
   */
  private Entry bars(Found item, Range range, JsonNode config, BarChart.Interval interval)
      throws IOException, InterruptedException {
    Series series = series(item, range);
    if (!series.numeric()) {
      return entry(series);
    }
    List<String> formulas = BarChart.formulas(config.path("attributeSettings"), item.ref());
    List<BarChart.Bars> bars =
        each(formulas, formula -> new BarChart.Bars(formula, bars(item, range, interval, formula)));
    return entry(series, bars, null, false, null, null);
  }

  /** An attribute of a gauge: as {@link #current}, with where its value lies on the scale. */
  private Entry gauge(Found item, JsonNode config, Gauge.Scale scale)
      throws IOException, InterruptedException {
    Range range = frame.range();
    Series series = series(item, range);
    JsonNode value = item.attribute().value();
    boolean after = valueAfter(item.attribute(), range);
    Gauge.Place place =
        value != null && value.isNumber() && !after ? Gauge.place(value.asDouble(), scale) : null;
    return entry(
        series, List.of(), shownValue("gauge", config, item, series.unit()), after, null, place);
  }

  /**
   * An attribute of a gauge or an image: the value that the widget shows, whether it came after the
   * time frame of the report, and the figures of the time frame, which the widget does not show.
   */
  private Entry current(String type, Found item, JsonNode config)
      throws IOException, InterruptedException {
    Range range = frame.range();
    Series series = series(item, range);
    return entry(
        series,
        List.of(),
        shownValue(type, config, item, series.unit()),
        valueAfter(item.attribute(), range),
        null,
        null);
  }

  /** The assets that a table lists, with the labels of the attributes that it shows. */
  private Widget table(String id, String name, JsonNode config)
      throws IOException, InterruptedException {
    String type = config.path("assetType").asText("");
    boolean allOfType = config.path("allOfType").asBoolean(false);
    Set<String> ids = new LinkedHashSet<>();
    config.path("assetIds").forEach(assetId -> ids.add(assetId.asText()));
    List<String> names = new ArrayList<>();
    config.path("attributeNames").forEach(attribute -> names.add(attribute.asText()));
    if (type.isEmpty() || (!allOfType && ids.isEmpty())) {
      return new Widget(id, name, "table", null, null, null, List.of(), List.of(), List.of());
    }
    List<Asset> listed =
        call(() -> assets.list(realm, type, names, 0, 0)).stream()
            .filter(asset -> allOfType || ids.contains(asset.id()))
            .toList();
    List<String> labels = new ArrayList<>();
    for (String attributeName : names) {
      listed.stream()
          .map(asset -> asset.attributes() == null ? null : asset.attributes().get(attributeName))
          .filter(attribute -> attribute != null)
          .findFirst()
          .ifPresent(
              attribute -> labels.add(AttributeText.label(attribute.name(), attribute.meta())));
    }
    return new Widget(
        id,
        name,
        "table",
        null,
        null,
        null,
        List.of(),
        listed.stream().map(Asset::name).toList(),
        labels);
  }

  /**
   * The value of an attribute as the widget shows it, with its unit: the gauge and the KPI round a
   * number to their decimals, and the image shows it as OpenRemote does. Null without a value.
   */
  private static String shownValue(String type, JsonNode config, Found item, String unit) {
    JsonNode value = item.attribute().value();
    if (value == null || value.isNull()) {
      return null;
    }
    if ((type.equals("gauge") || type.equals("kpi")) && value.isNumber()) {
      int decimals = (int) Math.max(0, Math.min(100, config.path("decimals").asDouble(0)));
      return JsText.number(JsText.toFixed(value.asDouble(), decimals))
          + (unit.isEmpty() ? "" : " " + unit);
    }
    return AttributeText.value(value, unit);
  }

  /**
   * Whether an attribute got its value after the time had ended, more than an hour after its end:
   * the last days end on the whole hour before the report moment, so a value of the hour after that
   * still counts as the value at the end. An attribute without a value has none that came after.
   */
  private static boolean valueAfter(Attribute attribute, Range range) {
    JsonNode value = attribute.value();
    return value != null
        && !value.isNull()
        && attribute.timestamp() != null
        && attribute.timestamp() > range.to() + HOUR;
  }

  /** The units of an attribute: its own, or else those of the asset model. */
  private String unitOf(Asset asset, Attribute attribute) {
    JsonNode own = attribute.meta() == null ? null : attribute.meta().get("units");
    if (own != null && !own.isNull()) {
      List<String> parts = new ArrayList<>();
      own.forEach(part -> parts.add(part.asText()));
      return own.isArray() ? AttributeText.units(parts) : "";
    }
    List<String> model = modelUnits.getOrDefault(asset.type(), Map.of()).get(attribute.name());
    return model == null ? "" : AttributeText.units(model);
  }

  /**
   * The measurements of an attribute in the range, both ends included, oldest first: its values
   * that are numbers, and its flags as 1 and 0. None for an attribute without stored data points.
   */
  private List<Point> points(String assetId, String name, Range range)
      throws IOException, InterruptedException {
    if (range.from() > range.to() || !Ids.NAME.matcher(name).matches()) {
      return List.of();
    }
    String key = assetId + "/" + name + "/" + range.from() + "/" + range.to();
    return result(
        pointReads.computeIfAbsent(
            key,
            ignored ->
                threads.submit(
                    () -> {
                      List<Point> points = new ArrayList<>();
                      for (Datapoint point :
                          stored(() -> datapoints.all(assetId, name, range.from(), range.to()))
                              .reversed()) {
                        Double value = number(point.value());
                        if (value != null) {
                          points.add(new Point(point.timestamp(), value));
                        }
                      }
                      return points;
                    })));
  }

  /**
   * The bars of an attribute that the formula makes, as the bar chart reads them: per interval from
   * the start of the range to just before its end, with a bar without value for an interval without
   * data points.
   */
  private List<BarChart.Bar> bars(
      Found item, Range range, BarChart.Interval interval, String formula)
      throws IOException, InterruptedException {
    String assetId = item.asset().id();
    String name = item.attribute().name();
    long to = range.to() - 1;
    if (range.from() > to || !Ids.NAME.matcher(name).matches()) {
      return List.of();
    }
    String steps = interval.steps() + " " + interval.unit();
    return stored(() -> datapoints.interval(assetId, name, range.from(), to, steps, formula, true))
        .stream()
        .map(point -> new BarChart.Bar(point.timestamp(), number(point.value())))
        .toList();
  }

  /**
   * The data points that a call reads: none for an attribute that the reader does not have, as the
   * manager refuses (403) an attribute that a restricted user may not read.
   *
   * @throws ApiException 413 when there are more than the manager gives in one query
   */
  private List<Datapoint> stored(Call<List<Datapoint>> read)
      throws IOException, InterruptedException {
    try {
      return call(read);
    } catch (HttpStatusException e) {
      if (e.status() == 404 || e.status() == 403) {
        return List.of();
      }
      if (e.status() == 413) {
        throw new ApiException(
            413, "an attribute has too many data points for one query: use a shorter time frame");
      }
      throw e;
    }
  }

  /**
   * The value of a data point as a chart draws it: a flag is 1 or 0, and any other is not drawn.
   */
  private static Double number(JsonNode value) {
    if (value == null) {
      return null;
    }
    if (value.isBoolean()) {
      return value.booleanValue() ? 1.0 : 0.0;
    }
    return value.isNumber() && Double.isFinite(value.asDouble()) ? value.asDouble() : null;
  }

  /** Makes a call to the manager, once there are fewer than the most at a time. */
  private <R> R call(Call<R> call) throws IOException, InterruptedException {
    calls.acquire();
    try {
      return call.run();
    } finally {
      calls.release();
    }
  }

  /** Runs the task for each item at the same time; gives the results in the order of the items. */
  private <T, R> List<R> each(List<T> items, Task<T, R> task)
      throws IOException, InterruptedException {
    List<Future<R>> started = new ArrayList<>();
    for (T item : items) {
      started.add(threads.submit(() -> task.run(item)));
    }
    List<R> results = new ArrayList<>();
    for (Future<R> future : started) {
      results.add(result(future));
    }
    return results;
  }

  /** The result of a read, or what it threw. */
  private static <R> R result(Future<R> future) throws IOException, InterruptedException {
    try {
      return future.get();
    } catch (ExecutionException e) {
      Throwable cause = e.getCause();
      if (cause instanceof IOException io) {
        throw io;
      }
      if (cause instanceof InterruptedException interrupted) {
        throw interrupted;
      }
      if (cause instanceof RuntimeException runtime) {
        throw runtime;
      }
      if (cause instanceof Error error) {
        throw error;
      }
      throw new IllegalStateException(cause);
    }
  }
}
