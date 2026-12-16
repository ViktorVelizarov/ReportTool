package com.example.reportservice.figures;

import static org.junit.jupiter.api.Assertions.assertEquals;

import com.example.reportservice.figures.Gauge.Place;
import com.example.reportservice.figures.Gauge.Scale;
import com.example.reportservice.figures.Gauge.Zone;
import com.example.reportservice.json.Json;
import com.fasterxml.jackson.databind.JsonNode;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;

/** The scale of a gauge and where its needle points. */
class GaugeTest {

  private static JsonNode json(String text) throws IOException {
    return Json.read(text.getBytes(StandardCharsets.UTF_8));
  }

  @Test
  void aGaugeHasAScaleWithColouredZonesAndAValueHasAPlaceOnIt() throws IOException {
    Scale scale =
        Gauge.scale(
            json(
                "{\"min\":10,\"max\":100,\"thresholds\":[[90,\"#ef5350\"],[0,\"#4caf50\"],"
                    + "[75,\"#ff9800\"],[120,\"#000000\"]]}"));

    assertEquals(
        new Scale(
            10,
            100,
            List.of(
                new Zone(10, 75, "#4caf50"),
                new Zone(75, 90, "#ff9800"),
                new Zone(90, 100, "#ef5350"))),
        scale,
        "from low to high and cut to the scale; a zone beyond it is left out");
    assertEquals(new Place(null, scale.zones().get(1)), Gauge.place(80, scale));
    assertEquals(
        new Place(null, scale.zones().get(1)),
        Gauge.place(75, scale),
        "at a border, the higher zone");
    assertEquals(new Place("above", null), Gauge.place(130, scale));
    assertEquals(new Place("below", null), Gauge.place(5, scale));
    assertEquals(
        new Place(null, null), Gauge.place(50, Gauge.scale(json("{}"))), "a gauge without zones");
    assertEquals(
        new Scale(0, 100, List.of()),
        Gauge.scale(json("{\"min\":null,\"max\":null}")),
        "the scale of a gauge that has none");
  }

  @Test
  void aColourHasAPlainName() {
    assertEquals(
        List.of(
            "green", "orange", "red", "blue", "grey", "yellow", "teal", "black", "white", "red"),
        Stream.of(
                "#4caf50",
                "#ff9800",
                "#ef5350",
                "#2196f3",
                "#888",
                "#ffeb3b",
                "teal",
                "#000000",
                " #FFFFFF ",
                "#f00")
            .map(Gauge::colourName)
            .toList());
  }
}
