package com.example.reportservice.figures;

import static org.junit.jupiter.api.Assertions.assertEquals;

import com.example.reportservice.json.Json;
import com.fasterxml.jackson.databind.JsonNode;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** The units, the labels and the values of the attributes, as OpenRemote shows them. */
class AttributeTextTest {

  private static JsonNode json(String text) throws IOException {
    return Json.read(text.getBytes(StandardCharsets.UTF_8));
  }

  @Test
  void writesTheUnitsAsTheyFollowAValue() {
    assertEquals("l/h", AttributeText.units(List.of("litre", "per", "hour")));
    assertEquals("kW", AttributeText.units(List.of("kilo", "watt")));
    assertEquals("\u00b0C", AttributeText.units(List.of("celsius")));
    assertEquals("%", AttributeText.units(List.of("percentage")));
    assertEquals(
        "\u20ac/kWh",
        AttributeText.units(List.of("EUR", "per", "kilo", "watt", "hour")),
        "a currency by its symbol");
    assertEquals("US$", AttributeText.units(List.of("USD")), "as it is written in Britain");
    assertEquals("ABC", AttributeText.units(List.of("ABC")), "a code that is no currency");
    assertEquals("furlong", AttributeText.units(List.of("furlong")));
    assertEquals("", AttributeText.units(List.of()));
  }

  @Test
  void labelsAnAttributeByTheLabelOfItsMetaOrByItsNameInWords() throws IOException {
    assertEquals(
        "Units made", AttributeText.label("counter", Map.of("label", json("\"Units made\""))));
    assertEquals("Counter", AttributeText.label("counter", Map.of("label", json("null"))));
    assertEquals("Counter", AttributeText.label("counter", null));

    Map<String, String> names =
        Map.ofEntries(
            Map.entry("oilTemp", "Oil temp"),
            Map.entry("co2Level", "Co 2 level"),
            Map.entry("flowWater", "Flow water"),
            Map.entry("airQualityIndexPM2_5", "Air quality index PM2 5"),
            Map.entry("PM10", "PM10"),
            Map.entry("energyKWh", "Energy k wh"),
            Map.entry("my_attribute", "My_attribute"),
            Map.entry("HVACMode", "HVAC mode"),
            Map.entry("level2Alarm", "Level 2 alarm"),
            Map.entry("a", "A"));
    names.forEach((name, words) -> assertEquals(words, AttributeText.sentenceCase(name), name));
  }

  @Test
  void writesAValueAsOpenRemoteShowsIt() throws IOException {
    assertEquals("41.84 MW", AttributeText.value(json("41.8412"), "MW"), "at most two decimals");
    assertEquals("72", AttributeText.value(json("72"), ""));
    assertEquals("On", AttributeText.value(json("true"), ""));
    assertEquals("Off", AttributeText.value(json("false"), "MW"));
    assertEquals("filling", AttributeText.value(json("\"filling\""), ""));
    assertEquals(
        "{\"type\":\"Point\",\"coordinates\":[4.311493,51.961554]}",
        AttributeText.value(json("{\"type\":\"Point\",\"coordinates\":[4.311493,51.961554]}"), ""));
  }
}
