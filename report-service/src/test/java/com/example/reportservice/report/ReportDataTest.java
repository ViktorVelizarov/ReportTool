package com.example.reportservice.report;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import com.example.reportservice.json.Json;
import com.example.reportservice.openremote.HttpStatusException;
import com.example.reportservice.report.ReportData.AttributeRef;
import com.example.reportservice.support.FakeManager;
import com.fasterxml.jackson.databind.JsonNode;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Set;
import org.junit.jupiter.api.Test;

class ReportDataTest {

  private static final String LAB = "5gONhfos3F5M9v8JcZSUoF";
  private static final String HALL = "2bMjSx0iy1usC9KKhT24h9";

  private static JsonNode json(String text) throws IOException {
    return Json.read(text.getBytes(StandardCharsets.UTF_8));
  }

  private static AttributeRef ref(String assetId, String name) {
    return new AttributeRef(assetId, name);
  }

  @Test
  void findsTheAttributesThatTheWidgetsShowAndThoseOfTheTablesOfChosenAssets() throws IOException {
    JsonNode template =
        json(
            """
                {"widgets": [
                  {"widgetTypeId": "linechart", "widgetConfig": {"attributeRefs": [
                    {"id": "lab", "name": "temperature"}, {"id": "hall", "name": "humidity"}]}},
                  {"widgetTypeId": "table", "widgetConfig": {"allOfType": false, "assetIds": ["pump", "tank"],
                    "attributeNames": ["power", "level"]}},
                  {"widgetTypeId": "table", "widgetConfig": {"allOfType": false, "assetIds": "valve",
                    "attributeNames": ["open"]}},
                  {"widgetTypeId": "table", "widgetConfig": {"allOfType": true, "assetType": "ThingAsset",
                    "assetIds": ["any"], "attributeNames": ["notes"]}},
                  {"widgetTypeId": "image", "widgetConfig": {"attributeRefs": []}},
                  {"widgetTypeId": "kpi"}]}""");

    assertEquals(
        Set.of(
            ref("lab", "temperature"),
            ref("hall", "humidity"),
            ref("pump", "power"),
            ref("pump", "level"),
            ref("tank", "power"),
            ref("tank", "level"),
            ref("valve", "open")),
        ReportData.shownBy(template));
    assertEquals(Set.of(), ReportData.shownBy(json("{\"widgets\": []}")), "a report without data");
  }

  @Test
  void asksTheManagerInOneQueryWhichOfTheAttributesTheUserMayRead() throws Exception {
    try (FakeManager manager =
        new FakeManager()
            .respond(
                "POST /asset/query",
                """
                [{"id": "%s", "attributes": {"temperature": {"name": "temperature"}}}]"""
                    .formatted(LAB))) {
      Set<AttributeRef> readable =
          ReportData.readable(
              manager.client(),
              "smartcity",
              Set.of(
                  ref(LAB, "temperature"),
                  ref(LAB, "humidity"),
                  ref(HALL, "co2"),
                  ref("not an id", "power"),
                  ref(HALL, "not a name!")));

      assertEquals(Set.of(ref(LAB, "temperature")), readable);
      assertEquals(
          json(
              """
                    {"ids": ["%s", "%s"], "realm": {"name": "smartcity"},
                     "select": {"attributes": ["co2", "humidity", "temperature"]}}"""
                  .formatted(HALL, LAB)),
          manager.lastBody("POST /asset/query"),
          "only valid IDs and names are asked for");
    }
  }

  @Test
  void readsNothingForAUserWhomTheManagerRefusesAndAsksNothingForAReportWithoutData()
      throws Exception {
    try (FakeManager manager = new FakeManager().failOnce("POST /asset/query", 403)) {
      assertEquals(
          Set.of(),
          ReportData.readable(manager.client(), "smartcity", Set.of(ref(LAB, "temperature"))));
      assertEquals(Set.of(), ReportData.readable(manager.client(), "smartcity", Set.of()));

      assertEquals(1, manager.calls().stream().filter("POST /asset/query"::equals).count());
    }
  }

  @Test
  void failsWhenTheManagerFailsRatherThanHideTheReports() throws Exception {
    try (FakeManager manager = new FakeManager().failOnce("POST /asset/query", 500)) {
      assertThrows(
          HttpStatusException.class,
          () ->
              ReportData.readable(manager.client(), "smartcity", Set.of(ref(LAB, "temperature"))));
    }
  }
}
