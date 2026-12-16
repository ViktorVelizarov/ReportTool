package com.example.reportservice.report;

import com.example.reportservice.json.Json;
import com.example.reportservice.openremote.HttpStatusException;
import com.example.reportservice.openremote.Ids;
import com.example.reportservice.openremote.ManagerApi;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.function.Predicate;

/**
 * The data that a report shows, and which of it a user may read. As OpenRemote asked, a report
 * template is only there for a user who may read all the assets and attributes that it shows, so a
 * user may also only save a report whose data they may read. The manager says what a user may read:
 * it gives the assets of a query to a user as it does in its own UI, so to a restricted user only
 * the assets that are linked to them, with only the attributes that restricted users may read.
 *
 * <p>A widget shows the attributes in its {@code attributeRefs}, and a table of chosen assets
 * ({@code allOfType} false) each of its {@code attributeNames} of each of its {@code assetIds}. A
 * table of all the assets of a type shows the ones that whoever reads it may read, so it shows
 * nothing that a user may not read.
 *
 * <p>A PDF of a report is different: it shows what its maker may read to everyone who opens it. So
 * a PDF that is kept is only there for a user who may read all the data in it ({@link
 * #shownInPdf}), with the assets of its tables of all the assets of a type that its maker could
 * read, and the assets of which its tables show only the name.
 */
final class ReportData {

  /** An attribute of an asset that a report shows. */
  record AttributeRef(String assetId, String name) {}

  private ReportData() {}

  /** The attributes that the widgets of a report template show. */
  static Set<AttributeRef> shownBy(JsonNode template) {
    Set<AttributeRef> shown = new HashSet<>();
    for (JsonNode widget : template.path("widgets")) {
      JsonNode config = widget.path("widgetConfig");
      for (JsonNode ref : config.path("attributeRefs")) {
        shown.add(new AttributeRef(ref.path("id").asText(""), ref.path("name").asText("")));
      }
      for (String assetId : chosenAssets(config)) {
        for (JsonNode name : config.path("attributeNames")) {
          shown.add(new AttributeRef(assetId, name.asText("")));
        }
      }
    }
    return shown;
  }

  /**
   * What a PDF of the template shows when the user of the manager API has it made: the names of the
   * attributes that it shows by the ID of their asset, and no names for an asset of which it shows
   * only the name, as a table does that shows none of their attributes. A table of all the assets
   * of a type shows those that the user may read, which the manager is asked in one query for each
   * such table.
   */
  static Map<String, Set<String>> shownInPdf(ManagerApi maker, String realm, JsonNode template)
      throws IOException, InterruptedException {
    Map<String, Set<String>> shown = new TreeMap<>();
    for (AttributeRef ref : shownBy(template)) {
      namesOf(shown, ref.assetId()).add(ref.name());
    }
    for (JsonNode widget : template.path("widgets")) {
      JsonNode config = widget.path("widgetConfig");
      chosenAssets(config).forEach(assetId -> namesOf(shown, assetId));
      String type = config.path("assetType").asText("");
      if (config.path("allOfType").asBoolean(false) && Ids.NAME.matcher(type).matches()) {
        ObjectNode query = Json.object();
        query.putArray("types").add(type);
        Set<String> names = new TreeSet<>();
        config.path("attributeNames").forEach(name -> names.add(name.asText("")));
        names.removeIf(name -> !Ids.NAME.matcher(name).matches());
        assetsOf(maker, realm, query, names)
            .forEach((assetId, attributes) -> namesOf(shown, assetId).addAll(attributes));
      }
    }
    return shown;
  }

  /** The assets of a table of chosen assets, which it shows whatever the type of the table is. */
  private static List<String> chosenAssets(JsonNode config) {
    if (config.path("allOfType").asBoolean(true)) {
      return List.of();
    }
    JsonNode assetIds = config.path("assetIds");
    List<String> chosen = new ArrayList<>();
    for (JsonNode assetId : assetIds.isTextual() ? List.of(assetIds) : assetIds) {
      chosen.add(assetId.asText(""));
    }
    return chosen;
  }

  private static Set<String> namesOf(Map<String, Set<String>> shown, String assetId) {
    return shown.computeIfAbsent(assetId, id -> new TreeSet<>());
  }

  /**
   * The attributes of {@code refs} that the user of the manager API may read in the realm, in one
   * query: the manager gives the user the assets of it that they may read, with the attributes that
   * they may read. A user whom the manager refuses any asset may read none, and an attribute with a
   * name or an asset ID that is not valid is not asked for, so it cannot be read either.
   */
  static Set<AttributeRef> readable(ManagerApi manager, String realm, Collection<AttributeRef> refs)
      throws IOException, InterruptedException {
    Set<String> assetIds = new TreeSet<>();
    Set<String> names = new TreeSet<>();
    for (AttributeRef ref : refs) {
      if (Ids.ASSET_ID.matcher(ref.assetId()).matches() && Ids.NAME.matcher(ref.name()).matches()) {
        assetIds.add(ref.assetId());
        names.add(ref.name());
      }
    }
    Set<AttributeRef> readable = new HashSet<>();
    readableAssets(manager, realm, assetIds, names)
        .forEach(
            (assetId, attributes) ->
                attributes.forEach(name -> readable.add(new AttributeRef(assetId, name))));
    return readable;
  }

  /**
   * Which of the data of PDFs ({@link #shownInPdf}) the user of the manager API may read all of in
   * the realm: each asset, and each attribute of it that is shown. The manager is asked in one
   * query for all of them, and an asset ID or attribute name that is not valid cannot be read.
   */
  static Predicate<Map<String, Set<String>>> readsAll(
      ManagerApi manager, String realm, Collection<Map<String, Set<String>>> shown)
      throws IOException, InterruptedException {
    Set<String> assetIds = new TreeSet<>();
    Set<String> names = new TreeSet<>();
    for (Map<String, Set<String>> data : shown) {
      data.forEach(
          (assetId, attributes) -> {
            if (Ids.ASSET_ID.matcher(assetId).matches()) {
              assetIds.add(assetId);
              attributes.stream()
                  .filter(name -> Ids.NAME.matcher(name).matches())
                  .forEach(names::add);
            }
          });
    }
    Map<String, Set<String>> readable = readableAssets(manager, realm, assetIds, names);
    return data ->
        data.entrySet().stream()
            .allMatch(
                entry ->
                    readable.containsKey(entry.getKey())
                        && readable.get(entry.getKey()).containsAll(entry.getValue()));
  }

  /** The assets with the IDs that the user may read, as {@link #assetsOf} gives them. */
  private static Map<String, Set<String>> readableAssets(
      ManagerApi manager, String realm, Set<String> assetIds, Set<String> names)
      throws IOException, InterruptedException {
    if (assetIds.isEmpty()) {
      return Map.of();
    }
    ObjectNode query = Json.object();
    ArrayNode ids = query.putArray("ids");
    assetIds.forEach(ids::add);
    return assetsOf(manager, realm, query, names);
  }

  /**
   * The assets of the query in the realm that the user of the manager API may read, each with the
   * attributes of {@code names} that they may read of it, by asset ID. A user whom the manager
   * refuses any asset may read none.
   */
  private static Map<String, Set<String>> assetsOf(
      ManagerApi manager, String realm, ObjectNode query, Set<String> names)
      throws IOException, InterruptedException {
    query.putObject("realm").put("name", realm);
    ArrayNode attributes = query.putObject("select").putArray("attributes");
    names.forEach(attributes::add);

    JsonNode assets;
    try {
      assets = manager.request("POST", "/asset/query", query);
    } catch (HttpStatusException e) {
      if (e.status() == 403) {
        return Map.of();
      }
      throw e;
    }
    Map<String, Set<String>> readable = new HashMap<>();
    for (JsonNode asset : assets == null ? List.<JsonNode>of() : assets) {
      Set<String> readableNames = namesOf(readable, asset.path("id").asText(""));
      asset.path("attributes").fieldNames().forEachRemaining(readableNames::add);
    }
    return readable;
  }
}
