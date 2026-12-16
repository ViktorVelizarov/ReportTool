package com.example.reportservice.figures;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.example.reportservice.datapoint.Datapoint;
import com.example.reportservice.datapoint.DatapointClient;
import com.example.reportservice.figures.BarChart.Bars;
import com.example.reportservice.figures.Gauge.Place;
import com.example.reportservice.figures.Gauge.Scale;
import com.example.reportservice.figures.Gauge.Zone;
import com.example.reportservice.figures.ReportFigures.Entry;
import com.example.reportservice.figures.ReportFigures.Period;
import com.example.reportservice.figures.ReportFigures.Widget;
import com.example.reportservice.figures.Stats.Point;
import com.example.reportservice.json.Json;
import com.example.reportservice.model.AssetTypeInfo;
import com.example.reportservice.openremote.ManagerClient;
import com.example.reportservice.support.FakeRealm;
import com.example.reportservice.web.ApiException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/**
 * The figures of a report, read from the realm of the tests of the web interface: the irrigation
 * report has a widget of each type.
 */
class FigureReaderTest {

  private static final long HOUR = 3_600_000;
  private static final long DAY = 24 * HOUR;
  private static final Instant NOW = FakeRealm.NOW;
  private static final ZoneId UTC = ZoneOffset.UTC;
  private static final JsonNode REPORT = FakeRealm.irrigationReport();

  private final FakeRealm realm = new FakeRealm();

  private ReportFigures read(String periodId) throws Exception {
    return read(REPORT.get("template"), periodId, NOW);
  }

  private ReportFigures read(JsonNode template, String periodId, Instant asOf) throws Exception {
    return FigureReader.read(
        realm, model(), FakeRealm.REALM, "Irrigation report", periodId, asOf, UTC, template);
  }

  private static List<AssetTypeInfo> model() throws IOException {
    return ManagerClient.convert(FakeRealm.assetInfos(), new TypeReference<>() {});
  }

  private static Widget widget(ReportFigures report, String name) {
    return report.widgets().stream().filter(w -> name.equals(w.name())).findFirst().orElseThrow();
  }

  /** The measurements of an attribute in the range, oldest first, as the realm has them. */
  private List<Point> points(String assetId, String attribute, Range range) throws Exception {
    List<Point> points = new ArrayList<>();
    for (Datapoint point :
        new DatapointClient(realm).all(assetId, attribute, range.from(), range.to()).reversed()) {
      points.add(new Point(point.timestamp(), point.value().asDouble()));
    }
    return points;
  }

  private static JsonNode json(String text) throws IOException {
    return Json.read(text.getBytes(StandardCharsets.UTF_8));
  }

  /** A template with one widget of the type, at the top, with this config. */
  private static JsonNode template(String type, String name, String config) throws IOException {
    ObjectNode template = Json.object().put("id", "test");
    ObjectNode widget = template.putArray("widgets").addObject();
    widget.put("id", "test-1").put("displayName", name).put("widgetTypeId", type);
    widget.putObject("gridItem").put("x", 0).put("y", 0).put("w", 6).put("h", 4);
    widget.set("widgetConfig", json(config));
    return template;
  }

  private static String ref(String assetId, String attribute) {
    return "{\"id\":\"" + assetId + "\",\"name\":\"" + attribute + "\"}";
  }

  @Test
  void aReportHasTheFiguresOfItsWidgetsInReadingOrder() throws Exception {
    ReportFigures report = read("last7");

    assertEquals("Irrigation report", report.name());
    assertEquals("last7", report.frame().id());
    assertEquals(UTC, report.zone());
    assertEquals(
        List.of(
            "Water flow",
            "Tank level",
            "Nutrients",
            "Salinity",
            "Soil temperature",
            "Irrigation",
            "Site plan"),
        report.widgets().stream().map(Widget::name).toList());
    assertEquals("irrigation-1", report.widgets().getFirst().id());
  }

  @Test
  void chartsAndKpisSumUpTheDataPointsOfTheTimeFrameAndOfTheTimeBeforeIt() throws Exception {
    ReportFigures report = read("last7");
    Widget line = widget(report, "Water flow");
    Range range = report.frame().range();

    assertEquals(range, line.range());
    assertEquals(
        List.of(
            List.of("Soil drip 1", "Flow water", "l/h"),
            List.of("Soil drip 2", "Flow water", "l/h")),
        line.entries().stream().map(e -> List.of(e.asset(), e.label(), e.unit())).toList());
    List<Point> points = points(FakeRealm.DRIP_1, "flowWater", range);
    assertEquals(7 * 24 + 1, points.size());
    Entry flow = line.entries().getFirst();
    assertEquals(Stats.summarize(points), flow.stats());
    assertEquals(Stats.analyze(points, range, UTC), flow.analysis(), "what else they say");
    Range previous = TimeFrame.previous(range, UTC);
    List<Point> before = points(FakeRealm.DRIP_1, "flowWater", previous);
    assertEquals(
        new Period(previous, Stats.summarize(before), Stats.analyze(before, previous, UTC)),
        flow.previous(),
        "the same figures for the time before");
    assertNull(flow.value(), "a chart has no card");
    assertNull(flow.change());
  }

  @Test
  void anAttributeWithoutDataPointsOrAValueThatIsNotANumberHasNothingToSumUp() throws Exception {
    Entry temperature = widget(read("last7"), "Soil temperature").entries().getFirst();
    assertTrue(temperature.numeric());
    assertNull(temperature.stats());
    assertNull(temperature.analysis());
    assertNull(temperature.previous().stats());
    assertNull(temperature.previous().analysis());
    assertEquals("\u00b0F", temperature.unit(), "the units of the attribute are those that count");

    JsonNode text =
        template(
            "linechart", "Status", "{\"attributeRefs\":[" + ref(FakeRealm.DRIP_2, "status") + "]}");
    Entry status = read(text, "last7", NOW).widgets().getFirst().entries().getFirst();
    assertFalse(status.numeric());
    assertNull(status.stats());
    assertNull(status.previous());
  }

  @Test
  void aWidgetWithATimeWindowOfItsOwnIsSummedUpOverThatWindow() throws Exception {
    JsonNode day =
        template(
            "linechart",
            "Day",
            "{\"attributeRefs\":["
                + ref(FakeRealm.DRIP_1, "flowWater")
                + "],\"followReportPeriod\":false,\"defaultTimePresetKey\":\"last24Hours\"}");

    Widget widget = read(day, "last90", NOW).widgets().getFirst();

    Range range =
        new Range(Instant.parse("2026-10-03T15:00:00Z").toEpochMilli(), NOW.toEpochMilli());
    assertEquals(range, widget.range());
    assertEquals(
        Stats.summarize(points(FakeRealm.DRIP_1, "flowWater", range)),
        widget.entries().getFirst().stats());
  }

  @Test
  void aKpiAlsoGivesWhatItsCardShowsTheCurrentValueAndTheChangeOverItsPeriod() throws Exception {
    ReportFigures report = read("last7");

    Widget salinity = widget(report, "Salinity");
    Range day = new Range(NOW.toEpochMilli() - DAY, NOW.toEpochMilli());
    assertEquals(day, salinity.range(), "a period of its own: the day before now");
    Entry entry = salinity.entries().getFirst();
    List<Point> points = points(FakeRealm.SENSOR, "salinity", day);
    assertEquals(Stats.summarize(points), entry.stats());
    assertEquals("28", entry.value(), "rounded to its decimals, and the attribute has no unit");
    assertEquals(Stats.cardChange(Stats.summarize(points), false), entry.change());
    assertTrue(entry.change().matches("0|[+-]\\d+"), entry.change());

    Entry temperature = widget(report, "Soil temperature").entries().getFirst();
    assertNull(temperature.value(), "no value yet");
    assertNull(temperature.change(), "no data points, so no change");
  }

  @Test
  void aKpiThatFollowsTheReportGivesItsFiguresOverTheTimeFrame() throws Exception {
    JsonNode kpi =
        template(
            "kpi", "Salinity", "{\"attributeRefs\":[" + ref(FakeRealm.SENSOR, "salinity") + "]}");

    ReportFigures report = read(kpi, "last7", NOW);

    Widget widget = report.widgets().getFirst();
    assertEquals(report.frame().range(), widget.range());
    Entry entry = widget.entries().getFirst();
    assertEquals(
        Stats.summarize(points(FakeRealm.SENSOR, "salinity", widget.range())), entry.stats());
    assertEquals("28", entry.value());
    assertFalse(entry.afterTimeFrame());
    assertTrue(
        read(kpi, "lastMonth", NOW).widgets().getFirst().entries().getFirst().afterTimeFrame(),
        "September is over, so the current value came after it");
  }

  @Test
  void aKpiRoundsItsValueToItsDecimalsAndGivesItsChangeAsAPercentageWhenItIsSetSo()
      throws Exception {
    Map<String, String> values = new LinkedHashMap<>();
    values.put("\"decimals\":0", "10 l/h");
    values.put("\"decimals\":1", "9.6 l/h");
    values.put("\"decimals\":-3", "10 l/h");
    for (Map.Entry<String, String> value : values.entrySet()) {
      assertEquals(value.getValue(), kpiEntry(value.getKey()).value(), value.getKey());
    }
    assertTrue(kpiEntry("\"deltaFormat\":\"percentage\"").change().matches("(0|[+-]\\d+)%"));
    assertTrue(kpiEntry("\"deltaFormat\":\"absolute\"").change().matches("0|[+-]\\d+"));
  }

  private Entry kpiEntry(String setting) throws Exception {
    JsonNode kpi =
        template(
            "kpi",
            "Flow",
            "{\"attributeRefs\":[" + ref(FakeRealm.DRIP_1, "flowWater") + "]," + setting + "}");
    return read(kpi, "last7", NOW).widgets().getFirst().entries().getFirst();
  }

  @Test
  void gaugesAndImagesGiveTheCurrentValueAsTheWidgetShowsIt() throws Exception {
    ReportFigures report = read("last7");

    assertEquals("936 l", widget(report, "Tank level").entries().getFirst().value());
    List<Entry> image = widget(report, "Site plan").entries();
    assertEquals(
        Arrays.asList("9.6 l/h", "936 l", null),
        image.stream().map(Entry::value).toList(),
        "an attribute that has no value yet has nothing to show");
  }

  @Test
  void aBarChartGivesItsBarsAsTheChartReadsThemPerIntervalASetForEachMethod() throws Exception {
    ReportFigures report = read("last7");
    Widget nutrients = widget(report, "Nutrients");
    Range range = report.frame().range();

    assertEquals(new BarChart.Interval(1, "DAY", false), nutrients.interval(), "a bar per day");
    Bars bars = nutrients.entries().getFirst().bars().getFirst();
    assertEquals("AVG", bars.formula());
    // as the chart: up to just before the end of the time frame
    List<Point> points =
        points(FakeRealm.DRIP_1, "flowNutrients", new Range(range.from(), range.to() - 1));
    Map<Long, List<Double>> days = new LinkedHashMap<>();
    points.forEach(
        p ->
            days.computeIfAbsent(Math.floorDiv(p.x(), DAY) * DAY, d -> new ArrayList<>())
                .add(p.y()));
    assertEquals(
        List.copyOf(days.keySet()),
        bars.points().stream().map(BarChart.Bar::x).toList(),
        "from the day that the time frame starts in to the day that it ends in");
    List<Double> means =
        days.values().stream()
            .map(day -> day.stream().mapToDouble(v -> v).average().orElseThrow())
            .toList();
    for (int index = 0; index < means.size(); index++) {
      assertEquals(means.get(index), bars.points().get(index).y(), 1e-9);
    }

    JsonNode hourly =
        template(
            "barchart",
            "Hourly",
            "{\"attributeRefs\":["
                + ref(FakeRealm.DRIP_1, "flowWater")
                + ","
                + ref(FakeRealm.DRIP_2, "flowWater")
                + "],\"defaultInterval\":\"hour\",\"attributeSettings\":{\"methodMaxAttributes\":["
                + ref(FakeRealm.DRIP_1, "flowWater")
                + "],\"methodAvgAttributes\":["
                + ref(FakeRealm.DRIP_1, "flowWater")
                + "]}}");
    Widget hours = read(hourly, "last7", NOW).widgets().getFirst();
    assertEquals(new BarChart.Interval(1, "HOUR", false), hours.interval());
    assertEquals(
        List.of(List.of("AVG", 168), List.of("MAX", 168)),
        hours.entries().getFirst().bars().stream()
            .map(set -> List.<Object>of(set.formula(), set.points().size()))
            .toList());
    assertEquals(List.of(), hours.entries().get(1).bars(), "an attribute without a method");
  }

  @Test
  void aGaugeGivesItsScaleAndWhereItsNeedlePointsForAValueOfTheTimeFrame() throws Exception {
    Widget gauge = widget(read("last7"), "Tank level");

    Zone green = new Zone(500, 1500, "#4caf50");
    assertEquals(
        new Scale(
            0, 1500, List.of(new Zone(0, 200, "#ef5350"), new Zone(200, 500, "#ff9800"), green)),
        gauge.scale());
    assertEquals(new Place(null, green), gauge.entries().getFirst().place(), "936 l");
    assertNull(gauge.range(), "a gauge has no time of its own");
    assertNull(
        widget(read("lastMonth"), "Tank level").entries().getFirst().place(),
        "a value after the time frame has no place");
  }

  @Test
  void aCurrentValueThatCameMoreThanAnHourAfterTheTimeFrameIsMarkedAsAfterIt() throws Exception {
    // the values of the assets came an hour before NOW: in the last 7 days, which end on the hour
    // before NOW
    assertEquals(
        List.of(false, false, false),
        widget(read("last7"), "Site plan").entries().stream().map(Entry::afterTimeFrame).toList());
    ReportFigures past = read("lastMonth");
    assertEquals(
        List.of(true, true, false),
        widget(past, "Site plan").entries().stream().map(Entry::afterTimeFrame).toList(),
        "September is over; the temperature has no value");
    assertEquals(
        "936 l",
        widget(past, "Tank level").entries().getFirst().value(),
        "the value stays what the widget shows");
  }

  @Test
  void aKpiMarksItsCurrentValueAsAfterItsPeriodWhenTheReportIsMadeForAnEarlierMoment()
      throws Exception {
    ReportFigures earlier = read(REPORT.get("template"), "last7", NOW.minusMillis(2 * DAY));

    List<Entry> kpis =
        earlier.widgets().stream()
            .filter(w -> w.type().equals("kpi"))
            .map(w -> w.entries().getFirst())
            .toList();
    assertEquals(List.of(true, false), kpis.stream().map(Entry::afterTimeFrame).toList());
    assertEquals("28", kpis.getFirst().value(), "the value stays what the card shows");
  }

  @Test
  void gaugesAndImagesAlsoGiveTheFiguresOfTheirAttributesOverTheTimeFrame() throws Exception {
    ReportFigures report = read("last30");
    Range range = report.frame().range();

    Entry tank = widget(report, "Tank level").entries().getFirst();
    List<Point> points = points(FakeRealm.DRIP_1, "tankLevel", range);
    assertFalse(points.isEmpty());
    assertEquals(range, tank.range(), "a gauge shows the value at the end of the time frame");
    assertEquals(Stats.summarize(points), tank.stats());
    assertEquals(Stats.analyze(points, range, UTC), tank.analysis());
    assertEquals(TimeFrame.previous(range, UTC), tank.previous().range());
    assertNotNull(tank.previous().stats());
    assertEquals(
        List.of(true, true, false),
        widget(report, "Site plan").entries().stream().map(e -> e.stats() != null).toList(),
        "the temperature has no data points");
  }

  @Test
  void aTableListsItsAssetsAndTheAttributesItShows() throws Exception {
    Widget table = widget(read("last7"), "Irrigation");

    assertEquals(List.of("Soil drip 1", "Soil drip 2"), table.assets());
    assertEquals(List.of("Flow water", "Tank level"), table.attributes());
    assertEquals(List.of(), table.entries());
  }

  @Test
  void aWidgetWithoutDataHasNothingToSumUp() throws Exception {
    for (String type : List.of("linechart", "barchart", "kpi", "gauge", "image", "table")) {
      Widget widget = read(template(type, type, "{}"), "last7", NOW).widgets().getFirst();

      assertEquals(List.of(), widget.entries(), type);
      assertEquals(List.of(), widget.assets(), type);
    }
    assertTrue(realm.calls().isEmpty(), "nothing to read");
  }

  @Test
  void aReferenceToAnAssetThatTheRealmDoesNotHaveIsLeftOut() throws Exception {
    JsonNode gone =
        template(
            "kpi",
            "Gone",
            "{\"attributeRefs\":["
                + ref("7Uk4RzSdTnqF0dkLfM2Wqx", "flowWater")
                + ","
                + ref("not an id", "flowWater")
                + ","
                + ref(FakeRealm.DRIP_1, "noSuchAttribute")
                + "]}");

    assertEquals(List.of(), read(gone, "last7", NOW).widgets().getFirst().entries());
  }

  @Test
  void anAttributeThatTheReaderMayNotReadHasNoFigures() throws Exception {
    realm.refuse(FakeRealm.DRIP_1, "flowWater", 403);

    Widget line = widget(read("last7"), "Water flow");

    assertNull(line.entries().get(0).stats(), "the manager refuses it to a restricted user");
    assertNotNull(line.entries().get(1).stats());
  }

  @Test
  void anAttributeWithTooManyDataPointsForOneQueryStopsTheReading() {
    realm.refuse(FakeRealm.DRIP_1, "flowWater", 413);

    ApiException tooMany = assertThrows(ApiException.class, () -> read("last7"));

    assertEquals(413, tooMany.status());
    assertEquals(
        "an attribute has too many data points for one query: use a shorter time frame",
        tooMany.getMessage());
  }

  @Test
  void readsEachAssetAndEachTimeOfAnAttributeOnce() throws Exception {
    read("last7");

    List<String> calls = realm.calls();
    assertEquals(calls.size(), calls.stream().distinct().count(), String.join("\n", calls));
    assertEquals(
        1, calls.stream().filter(call -> call.equals("GET /asset/" + FakeRealm.DRIP_1)).count());
  }

  @Test
  void refusesAWidgetTypeThatTheWebInterfaceDoesNotHave() throws IOException {
    IllegalArgumentException unknown =
        assertThrows(
            IllegalArgumentException.class, () -> read(template("map", "Map", "{}"), "last7", NOW));

    assertEquals("unknown widget type: map", unknown.getMessage());
  }
}
