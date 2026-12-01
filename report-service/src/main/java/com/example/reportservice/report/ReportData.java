package com.example.reportservice.report;

import com.example.reportservice.json.Json;
import com.example.reportservice.openremote.HttpStatusException;
import com.example.reportservice.openremote.Ids;
import com.example.reportservice.openremote.ManagerApi;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.io.IOException;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;

/**
 * The data that a report shows, and which of it a user may read. As OpenRemote asked, a saved report is only there for
 * a user who may read all the assets and attributes that it shows, so a user may also only save a report whose data
 * they may read. The manager says what a user may read: it gives the assets of a query to a user as it does in its own
 * UI, so to a restricted user only the assets that are linked to them, with only the attributes that restricted users
 * may read.
 *
 * <p>A widget shows the attributes in its {@code attributeRefs}, and a table of chosen assets ({@code allOfType}
 * false) each of its {@code attributeNames} of each of its {@code assetIds}. A table of all the assets of a type shows
 * the ones that whoever reads it may read, so it shows nothing that a user may not read.
 */
final class ReportData {

    /** An attribute of an asset that a report shows. */
    record AttributeRef(String assetId, String name) { }

    private ReportData() { }

    /** The attributes that the widgets of a report template show. */
    static Set<AttributeRef> shownBy(JsonNode template) {
        Set<AttributeRef> shown = new HashSet<>();
        for (JsonNode widget : template.path("widgets")) {
            JsonNode config = widget.path("widgetConfig");
            for (JsonNode ref : config.path("attributeRefs")) {
                shown.add(new AttributeRef(ref.path("id").asText(""), ref.path("name").asText("")));
            }
            if (!config.path("allOfType").asBoolean(true)) {
                JsonNode assetIds = config.path("assetIds");
                for (JsonNode assetId : assetIds.isTextual() ? List.of(assetIds) : assetIds) {
                    for (JsonNode name : config.path("attributeNames")) {
                        shown.add(new AttributeRef(assetId.asText(""), name.asText("")));
                    }
                }
            }
        }
        return shown;
    }

    /**
     * The attributes of {@code refs} that the user of the manager API may read in the realm, in one query: the manager
     * gives the user the assets of it that they may read, with the attributes that they may read. A user whom the
     * manager refuses any asset may read none, and an attribute with a name or an asset ID that is not valid is not
     * asked for, so it cannot be read either.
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
        if (assetIds.isEmpty()) {
            return Set.of();
        }
        ObjectNode query = Json.object();
        ArrayNode ids = query.putArray("ids");
        assetIds.forEach(ids::add);
        query.putObject("realm").put("name", realm);
        ArrayNode attributes = query.putObject("select").putArray("attributes");
        names.forEach(attributes::add);

        JsonNode assets;
        try {
            assets = manager.request("POST", "/asset/query", query);
        } catch (HttpStatusException e) {
            if (e.status() == 403) {
                return Set.of();
            }
            throw e;
        }
        Set<AttributeRef> readable = new HashSet<>();
        for (JsonNode asset : assets == null ? List.<JsonNode>of() : assets) {
            String assetId = asset.path("id").asText("");
            asset.path("attributes").fieldNames()
                    .forEachRemaining(name -> readable.add(new AttributeRef(assetId, name)));
        }
        return readable;
    }
}
