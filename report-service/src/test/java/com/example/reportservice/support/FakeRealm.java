package com.example.reportservice.support;

import com.example.reportservice.json.Json;
import com.example.reportservice.openremote.HttpStatusException;
import com.example.reportservice.openremote.ManagerApi;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Function;

/**
 * The realm of the tests of the web interface ({@code test/helpers/service.js} in the frontend) as
 * the manager's API gives it: its asset model, four assets, and data points that are made from the
 * time, one every full hour for the 100 days up to {@link #NOW}. An attribute that stores data
 * points has them, unless it has no value yet. It answers the calls that the service makes to read
 * the figures of a report, for a reader who may read everything, and records each one.
 */
public final class FakeRealm implements ManagerApi {

  public static final String REALM = "manufacturer";

  /** The moment of the current values of the assets: their values came an hour before it. */
  public static final Instant NOW = Instant.parse("2026-10-04T15:30:00Z");

  public static final String DRIP_1 = "5xl65BMWEKtRiEchVBkANS";
  public static final String DRIP_2 = "6PH7Ti0yKO9iQG8xeRMtSZ";
  public static final String SENSOR = "29ztI1P1kkwTJnLeMdsFL4";
  public static final String SIMULATOR = "56IumZ2fW9eSYOy3MQs8y2";

  private static final long HOUR = 3_600_000;
  private static final long DAY = 24 * HOUR;
  private static final long HISTORY_START = NOW.toEpochMilli() - 100 * DAY;
  private static final Map<String, Long> INTERVAL_UNITS =
      Map.of("MINUTE", 60_000L, "HOUR", HOUR, "DAY", DAY);

  /**
   * The model of the manager, as its model API gives it, without the meta items and value types.
   */
  private static final String ASSET_INFOS =
      """
      [
        {"assetDescriptor": {"descriptorType": "asset", "name": "IrrigationAsset"},
         "attributeDescriptors": [
           {"name": "notes", "type": "text"},
           {"name": "flowWater", "type": "positiveNumber", "units": ["litre", "per", "hour"]},
           {"name": "flowNutrients", "type": "positiveNumber", "units": ["litre", "per", "hour"]},
           {"name": "tankLevel", "type": "positiveNumber", "units": ["litre"]},
           {"name": "online", "type": "boolean"},
           {"name": "status", "type": "text"},
           {"name": "location", "type": "GEO_JSONPoint"}]},
        {"assetDescriptor": {"descriptorType": "asset", "name": "SoilSensorAsset"},
         "attributeDescriptors": [
           {"name": "salinity", "type": "number"},
           {"name": "temperature", "type": "number", "units": ["celsius"]},
           {"name": "location", "type": "GEO_JSONPoint"}]},
        {"assetDescriptor": {"descriptorType": "agent", "name": "SimulatorAgent"},
         "attributeDescriptors": [{"name": "agentStatus", "type": "connectionStatus"}]}
      ]
      """;

  private final List<ObjectNode> assets = new ArrayList<>();
  private final List<String> calls = new CopyOnWriteArrayList<>();
  private final Map<String, Integer> refusals = new HashMap<>();

  public FakeRealm() {
    assets.add(
        asset(
            SIMULATOR,
            "Simulator",
            "SimulatorAgent",
            1000,
            attribute("agentStatus", "connectionStatus", "CONNECTED", false)));
    assets.add(
        asset(
            DRIP_1,
            "Soil drip 1",
            "IrrigationAsset",
            2000,
            attribute("notes", "text", null, false),
            attribute("flowWater", "positiveNumber", 9.6, true),
            attribute("flowNutrients", "positiveNumber", 0.5, true),
            attribute("tankLevel", "positiveNumber", 936, true),
            attribute("online", "boolean", true, true),
            attribute("location", "GEO_JSONPoint", point(4.311493, 51.961554), false)));
    assets.add(
        asset(
            DRIP_2,
            "Soil drip 2",
            "IrrigationAsset",
            3000,
            attribute("flowWater", "positiveNumber", 11.6, true),
            attribute("flowNutrients", "positiveNumber", 0.7, true),
            attribute("tankLevel", "positiveNumber", null, true),
            attribute("status", "text", "filling", true),
            attribute("location", "GEO_JSONPoint", point(4.3125, 51.9618), false)));
    ObjectNode temperature = attribute("temperature", "number", null, true);
    ((ObjectNode) temperature.get("meta")).putArray("units").add("fahrenheit");
    assets.add(
        asset(
            SENSOR,
            "Soil sensor",
            "SoilSensorAsset",
            4000,
            attribute("salinity", "number", 28, true),
            temperature,
            attribute("location", "GEO_JSONPoint", point(4.310436, 51.961354), false)));
  }

  /**
   * The report of the tests of the web interface ({@code test/helpers/report.js}): its name, its
   * time frame and its template, which has a widget of each type, irrigation-1 to irrigation-7 in
   * the order that the report is read.
   */
  public static JsonNode irrigationReport() {
    try (InputStream json = FakeRealm.class.getResourceAsStream("/irrigation-report.json")) {
      return Json.read(json.readAllBytes());
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
  }

  /** The asset model, as the manager's model API gives it. */
  public static JsonNode assetInfos() {
    return read(ASSET_INFOS);
  }

  /**
   * Every call so far, such as {@code "GET /asset/5xl65BMWEKtRiEchVBkANS"}, with the body of a call
   * that sends one after it.
   */
  public List<String> calls() {
    return calls;
  }

  /** Answers the calls for the data points of the attribute with this error status. */
  public FakeRealm refuse(String assetId, String attribute, int status) {
    refusals.put(assetId + "/" + attribute, status);
    return this;
  }

  @Override
  public JsonNode request(String method, String path, JsonNode body) throws IOException {
    calls.add(method + " " + path + (body == null ? "" : " " + body));
    if (method.equals("GET") && path.equals("/model/assetInfos")) {
      return assetInfos();
    }
    if (method.equals("GET") && path.startsWith("/asset/")) {
      return find(path.substring("/asset/".length())).deepCopy();
    }
    if (method.equals("POST") && path.equals("/asset/query")) {
      return query(body);
    }
    if (method.equals("POST") && path.startsWith("/asset/datapoint/")) {
      String[] target = path.substring("/asset/datapoint/".length()).split("/");
      Integer refused = refusals.get(target[0] + "/" + target[1]);
      if (refused != null) {
        throw new HttpStatusException(refused, new byte[0]);
      }
      JsonNode attribute = find(target[0]).path("attributes").path(target[1]);
      if (attribute.isMissingNode()) {
        throw new HttpStatusException(404, new byte[0]);
      }
      return body.get("type").asText().equals("interval")
          ? intervals(target[0], attribute, body)
          : datapoints(
              target[0],
              attribute,
              body.get("fromTimestamp").asLong(),
              body.get("toTimestamp").asLong());
    }
    throw new HttpStatusException(404, new byte[0]);
  }

  private ObjectNode find(String id) throws HttpStatusException {
    return assets.stream()
        .filter(asset -> asset.get("id").asText().equals(id))
        .findFirst()
        .orElseThrow(() -> new HttpStatusException(404, new byte[0]));
  }

  /** The assets of a type, with the attributes that the query selects. */
  private ArrayNode query(JsonNode body) {
    String type = body.path("types").path(0).asText();
    Set<String> names = new HashSet<>();
    body.path("select").path("attributes").forEach(name -> names.add(name.asText()));
    ArrayNode found = JsonNodeFactory.instance.arrayNode();
    for (ObjectNode asset : assets) {
      if (asset.get("type").asText().equals(type)) {
        ObjectNode copy = asset.deepCopy();
        ((ObjectNode) copy.get("attributes")).retain(names);
        found.add(copy);
      }
    }
    return found;
  }

  /** The data points of an attribute from from to to, both included, newest first. */
  private static ArrayNode datapoints(String assetId, JsonNode attribute, long from, long to) {
    ArrayNode points = JsonNodeFactory.instance.arrayNode();
    if (!attribute.path("meta").path("storeDataPoints").asBoolean()
        || attribute.get("value").isNull()) {
      return points;
    }
    long first = Math.ceilDiv(Math.max(from, HISTORY_START), HOUR) * HOUR;
    long last = Math.floorDiv(Math.min(to, NOW.toEpochMilli()), HOUR) * HOUR;
    for (long at = last; at >= first; at -= HOUR) {
      ObjectNode point = points.addObject().put("x", at);
      point.set("y", valueAt(assetId, attribute, at));
    }
    return points;
  }

  /**
   * The data points of an attribute per interval, oldest first, as the manager's interval query
   * gives them, with the gaps filled: one for each interval from the one with the start in it to
   * the one with the end in it, in UTC. Only minutes, hours and days, and the formulas AVG, MIN,
   * MAX, SUM and COUNT.
   */
  private static ArrayNode intervals(String assetId, JsonNode attribute, JsonNode query) {
    long from = query.get("fromTimestamp").asLong();
    long to = query.get("toTimestamp").asLong();
    String[] interval = query.get("interval").asText().split(" ");
    long length = Long.parseLong(interval[0]) * INTERVAL_UNITS.get(interval[1]);
    Function<List<Double>, Double> formula =
        switch (query.get("formula").asText()) {
          case "AVG" -> values -> values.stream().mapToDouble(v -> v).sum() / values.size();
          case "MIN" -> values -> values.stream().mapToDouble(v -> v).min().orElseThrow();
          case "MAX" -> values -> values.stream().mapToDouble(v -> v).max().orElseThrow();
          case "SUM" -> values -> values.stream().mapToDouble(v -> v).sum();
          case "COUNT" -> values -> (double) values.size();
          default -> throw new IllegalArgumentException(query.get("formula").asText());
        };
    JsonNode points = datapoints(assetId, attribute, from, to);
    ArrayNode intervals = JsonNodeFactory.instance.arrayNode();
    for (long start = Math.floorDiv(from, length) * length; start <= to; start += length) {
      List<Double> values = new ArrayList<>();
      for (JsonNode point : points) {
        long at = point.get("x").asLong();
        if (at >= start && at < start + length) {
          values.add(point.get("y").asDouble());
        }
      }
      ObjectNode bar = intervals.addObject().put("x", start);
      if (values.isEmpty()) {
        bar.putNull("y");
      } else {
        bar.put("y", formula.apply(values));
      }
    }
    return intervals;
  }

  /** The value of the data point of an attribute at a full hour: the same every time. */
  private static JsonNode valueAt(String assetId, JsonNode attribute, long at) {
    int seed = (assetId + "." + attribute.get("name").asText()).chars().sum();
    return switch (attribute.get("type").asText()) {
      case "boolean" -> node(Math.floorMod(at / (6 * HOUR) + seed, 4) != 0);
      case "text" -> node("filling");
      default -> {
        double wave = StrictMath.sin(at / (double) (12 * HOUR) * Math.PI + seed);
        yield node(Math.round((20 + seed % 7 + 8 * wave) * 100) / 100.0);
      }
    };
  }

  private static ObjectNode asset(
      String id, String name, String type, long createdOn, ObjectNode... attributes) {
    ObjectNode asset =
        Json.object().put("id", id).put("name", name).put("type", type).put("realm", REALM);
    asset.put("parentId", id.equals(SIMULATOR) ? null : SIMULATOR);
    asset.putArray("path").add(SIMULATOR);
    asset.put("createdOn", createdOn).put("version", 0).put("accessPublicRead", false);
    ObjectNode all = asset.putObject("attributes");
    for (ObjectNode attribute : attributes) {
      all.set(attribute.get("name").asText(), attribute);
    }
    return asset;
  }

  private static ObjectNode attribute(String name, String type, Object value, boolean stored) {
    ObjectNode attribute = Json.object().put("name", name).put("type", type);
    attribute.set("value", node(value));
    attribute.put("timestamp", NOW.toEpochMilli() - HOUR);
    ObjectNode meta = attribute.putObject("meta");
    if (stored) {
      meta.put("storeDataPoints", true);
    }
    return attribute;
  }

  private static JsonNode node(Object value) {
    JsonNodeFactory nodes = JsonNodeFactory.instance;
    return switch (value) {
      case null -> nodes.nullNode();
      case JsonNode json -> json;
      case Boolean flag -> nodes.booleanNode(flag);
      case Integer number -> nodes.numberNode(number);
      case Double number -> nodes.numberNode(number);
      case String text -> nodes.textNode(text);
      default -> throw new IllegalArgumentException("not a value: " + value);
    };
  }

  private static ObjectNode point(double longitude, double latitude) {
    ObjectNode point = Json.object().put("type", "Point");
    point.putArray("coordinates").add(longitude).add(latitude);
    return point;
  }

  private static JsonNode read(String json) {
    try {
      return Json.read(json.getBytes(StandardCharsets.UTF_8));
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
  }
}
