package com.example.reportservice.report;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.example.reportservice.json.Json;
import com.example.reportservice.openremote.HttpStatusException;
import com.example.reportservice.report.ReportData.AttributeRef;
import com.example.reportservice.support.FakeManager;
import com.fasterxml.jackson.databind.JsonNode;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Predicate;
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

  @Test
  void findsWhatAPdfShowsWithTheAssetsOfATableOfAllTheAssetsOfATypeThatItsMakerMayRead()
      throws Exception {
    try (FakeManager manager =
        new FakeManager()
            .respond(
                "POST /asset/query",
                """
                [{"id": "%s", "attributes": {"temperature": {"name": "temperature"}}},
                 {"id": "%s", "attributes": {}}]"""
                    .formatted(LAB, HALL))) {
      JsonNode template =
          json(
              """
                  {"widgets": [
                    {"widgetTypeId": "linechart", "widgetConfig": {"attributeRefs": [
                      {"id": "pump", "name": "power"}]}},
                    {"widgetTypeId": "table", "widgetConfig": {"allOfType": false, "assetIds": ["valve"],
                      "attributeNames": []}},
                    {"widgetTypeId": "table", "widgetConfig": {"allOfType": true, "assetType": "RoomAsset",
                      "attributeNames": ["temperature", "not a name!"]}}]}""");

      assertEquals(
          Map.of(
              "pump",
              Set.of("power"),
              "valve",
              Set.of(),
              LAB,
              Set.of("temperature"),
              HALL,
              Set.of()),
          ReportData.shownInPdf(manager.client(), "smartcity", template),
          "a table shows the names of its assets, also without their attributes");
      assertEquals(
          json(
              """
                    {"types": ["RoomAsset"], "realm": {"name": "smartcity"},
                     "select": {"attributes": ["temperature"]}}"""),
          manager.lastBody("POST /asset/query"),
          "the assets of the type are asked as the maker, with the valid names");
    }
  }

  @Test
  void asksNothingForAPdfWithoutATableOfAllTheAssetsOfAType() throws Exception {
    try (FakeManager manager = new FakeManager()) {
      JsonNode template =
          json(
              """
                  {"widgets": [
                    {"widgetTypeId": "linechart", "widgetConfig": {"attributeRefs": [
                      {"id": "lab", "name": "temperature"}]}},
                    {"widgetTypeId": "table", "widgetConfig": {"allOfType": true, "assetType": "",
                      "attributeNames": ["notes"]}}]}""");

      assertEquals(
          Map.of("lab", Set.of("temperature")),
          ReportData.shownInPdf(manager.client(), "smartcity", template));
      assertEquals(0, manager.calls().stream().filter("POST /asset/query"::equals).count());
    }
  }

  @Test
  void tellsInOneQueryWhichPdfsAUserMayReadAllTheDataOf() throws Exception {
    try (FakeManager manager =
        new FakeManager()
            .respond(
                "POST /asset/query",
                """
                [{"id": "%s", "attributes": {"temperature": {"name": "temperature"}}},
                 {"id": "%s", "attributes": {}}]"""
                    .formatted(LAB, HALL))) {
      Map<String, Set<String>> labTemperature = Map.of(LAB, Set.of("temperature"));
      Map<String, Set<String>> hallName = Map.of(HALL, Set.of());
      Map<String, Set<String>> hallCo2 = Map.of(HALL, Set.of("co2"));
      Map<String, Set<String>> notAnId = Map.of("not an id", Set.of());
      Map<String, Set<String>> noData = Map.of();

      Predicate<Map<String, Set<String>>> readsAll =
          ReportData.readsAll(
              manager.client(),
              "smartcity",
              List.of(labTemperature, hallName, hallCo2, notAnId, noData));

      assertTrue(readsAll.test(labTemperature));
      assertTrue(readsAll.test(hallName));
      assertFalse(readsAll.test(hallCo2));
      assertFalse(readsAll.test(notAnId));
      assertTrue(readsAll.test(noData));
      assertEquals(1, manager.calls().stream().filter("POST /asset/query"::equals).count());
      assertEquals(
          json(
              """
                    {"ids": ["%s", "%s"], "realm": {"name": "smartcity"},
                     "select": {"attributes": ["co2", "temperature"]}}"""
                  .formatted(HALL, LAB)),
          manager.lastBody("POST /asset/query"));
    }
  }

  @Test
  void letsAUserWhomTheManagerRefusesReadOnlyThePdfsWithoutData() throws Exception {
    try (FakeManager manager = new FakeManager().failOnce("POST /asset/query", 403)) {
      Map<String, Set<String>> labName = Map.of(LAB, Set.of());

      Predicate<Map<String, Set<String>>> readsAll =
          ReportData.readsAll(manager.client(), "smartcity", List.of(labName, Map.of()));

      assertFalse(readsAll.test(labName));
      assertTrue(readsAll.test(Map.of()));
    }
  }
}
