package com.example.reportservice.report;

import static com.example.reportservice.support.TestServer.json;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.example.reportservice.auth.User;
import com.example.reportservice.json.Json;
import com.example.reportservice.openremote.ManagerApi;
import com.example.reportservice.support.Logins;
import com.example.reportservice.support.TestServer;
import com.example.reportservice.web.Router;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.stream.Stream;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class ReportEndpointsTest {

    private static final long SAVED_AT = 1_700_000_000_000L;

    /** "Zurich - water report" with an umlaut, a dash and Japanese characters; the sources of the service are ASCII. */
    private static final String UNICODE_NAME = "Z\u00fcrich \u2013 \u6c34\u306e\u5831\u544a";

    private static final String REPORT = """
            {"name":"Weekly","periodId":"last30","template":{"id":"t","widgets":[{"id":"w1"}]},
             "instructions":{"subject":"The irrigation","focus":"Low tanks"},"schedule":null}""";

    @TempDir
    Path folder;

    private TestServer server;

    /** What each user may read, as the manager gives it to them: the names of the attributes by asset ID. */
    private final Map<String, Map<String, List<String>>> readableBy = new ConcurrentHashMap<>();
    /** The users that the manager was asked for, one for each query. */
    private final List<String> askedFor = new CopyOnWriteArrayList<>();

    /** The manager's API as the user: the assets of a query that the user may read, with those attributes. */
    private ManagerApi managerAs(User user) {
        return (method, path, query) -> {
            askedFor.add(user.name());
            Map<String, List<String>> readable = readableBy.getOrDefault(user.name(), Map.of());
            ArrayNode assets = Json.object().arrayNode();
            for (JsonNode id : query.path("ids")) {
                List<String> names = readable.get(id.asText());
                if (names != null) {
                    ObjectNode attributes = assets.addObject().put("id", id.asText()).putObject("attributes");
                    query.path("select").path("attributes").forEach(name -> {
                        if (names.contains(name.asText())) attributes.putObject(name.asText());
                    });
                }
            }
            return assets;
        };
    }

    @BeforeEach
    void setUp() throws Exception {
        Router router = new Router(Logins.as(Logins.ADMIN));
        new ReportEndpoints(folder, Clock.fixed(Instant.ofEpochMilli(SAVED_AT), ZoneOffset.UTC), this::managerAs)
                .register(router);
        server = new TestServer(router::register);
    }

    @AfterEach
    void tearDown() {
        server.close();
    }

    private static String report(String name) {
        return "{\"name\":\"" + name + "\",\"periodId\":\"last7\",\"template\":{\"widgets\":[]}}";
    }

    /** Saves the report as a new one and gives the ID it got. */
    private String save(String path, String body) throws Exception {
        HttpResponse<String> response = server.post(path, body);
        assertEquals(200, response.statusCode(), response.body());
        return json(response).get("id").asText();
    }

    private List<String> names(String path) throws Exception {
        return json(server.get(path)).findValuesAsText("name");
    }

    @Test
    void savesAReportAndOpensItAgainWithEverythingThatWasSaved() throws Exception {
        HttpResponse<String> saved = server.post("/reports?realm=manufacturer", REPORT);

        assertEquals(200, saved.statusCode());
        JsonNode summary = json(saved);
        String id = summary.get("id").asText();
        assertEquals("Weekly", summary.get("name").asText());
        assertEquals(SAVED_AT, summary.get("updatedAt").asLong());
        assertEquals(3, summary.size(), "the answer is the summary and not the whole report");

        JsonNode opened = json(server.get("/reports/" + id + "?realm=manufacturer"));
        assertEquals(id, opened.get("id").asText());
        assertEquals("Weekly", opened.get("name").asText());
        assertEquals("last30", opened.get("periodId").asText());
        assertEquals("w1", opened.get("template").get("widgets").get(0).get("id").asText());
        assertEquals("Low tanks", opened.get("instructions").get("focus").asText());
        assertTrue(opened.get("schedule").isNull());
        assertEquals(SAVED_AT, opened.get("createdAt").asLong());
        assertEquals(SAVED_AT, opened.get("updatedAt").asLong());
    }

    @Test
    void listsTheSavedReportsOfARealmByName() throws Exception {
        assertEquals("[]", server.get("/reports?realm=manufacturer").body());
        save("/reports?realm=manufacturer", report("beta"));
        save("/reports?realm=manufacturer", report("Alpha"));
        save("/reports?realm=smartcity", report("Gamma"));

        assertEquals(List.of("Alpha", "beta"), names("/reports?realm=manufacturer"));
        assertEquals(List.of("Gamma"), names("/reports?realm=smartcity"));
        JsonNode first = json(server.get("/reports?realm=manufacturer")).get(0);
        assertEquals(3, first.size(), "a summary has no more than an ID, a name and a time");
        assertTrue(first.has("id") && first.has("name") && first.has("updatedAt"));
    }

    @Test
    void savesAReportAgainOverItselfUnderItsNewName() throws Exception {
        String id = save("/reports?realm=manufacturer", REPORT);

        HttpResponse<String> response = server.put("/reports/" + id + "?realm=manufacturer",
                REPORT.replace("Weekly", "Monthly").replace("last30", "lastMonth"));

        assertEquals(200, response.statusCode());
        assertEquals(id, json(response).get("id").asText());
        assertEquals(List.of("Monthly"), names("/reports?realm=manufacturer"));
        JsonNode opened = json(server.get("/reports/" + id + "?realm=manufacturer"));
        assertEquals("lastMonth", opened.get("periodId").asText());
    }

    @Test
    void removesASavedReportSoThatItIsNotListedAndCannotBeOpenedOrSavedOverAnymore() throws Exception {
        String weekly = save("/reports?realm=manufacturer", REPORT);
        String monthly = save("/reports?realm=manufacturer", report("Monthly"));

        HttpResponse<String> removed = server.send("DELETE", "/reports/" + weekly + "?realm=manufacturer");

        assertEquals(204, removed.statusCode());
        assertEquals("", removed.body());
        assertEquals(List.of("Monthly"), names("/reports?realm=manufacturer"));
        assertEquals(404, server.get("/reports/" + weekly + "?realm=manufacturer").statusCode());
        assertEquals(404, server.put("/reports/" + weekly + "?realm=manufacturer", REPORT).statusCode(),
                "saving over a removed report does not bring it back");
        assertEquals(404, server.send("DELETE", "/reports/" + weekly + "?realm=manufacturer").statusCode());
        assertFalse(Files.exists(folder.resolve("manufacturer").resolve(weekly + ".json")));
        assertEquals(200, server.get("/reports/" + monthly + "?realm=manufacturer").statusCode());
        assertEquals(200, server.post("/reports?realm=manufacturer", REPORT).statusCode(), "its name is free again");
    }

    @Test
    void letsAUserWhoIsNotASuperUserReadOnlyTheReportsOfTheirRealmAndSaveOnlyWithTheRoleWriteServices()
            throws Exception {
        String weekly = save("/reports?realm=smartcity", REPORT);
        String other = save("/reports?realm=manufacturer", report("Monthly"));
        Clock clock = Clock.fixed(Instant.ofEpochMilli(SAVED_AT), ZoneOffset.UTC);
        Router readerRouter = new Router(Logins.as(Logins.CITY_READER));
        Router writerRouter = new Router(Logins.as(Logins.CITY_WRITER));
        new ReportEndpoints(folder, clock, this::managerAs).register(readerRouter);
        new ReportEndpoints(folder, clock, this::managerAs).register(writerRouter);

        try (TestServer reader = new TestServer(readerRouter::register);
             TestServer writer = new TestServer(writerRouter::register)) {
            assertEquals(List.of("Weekly"), json(reader.get("/reports")).findValuesAsText("name"));
            assertEquals(200, reader.get("/reports/" + weekly).statusCode());
            for (HttpResponse<String> refused : List.of(
                    reader.get("/reports?realm=manufacturer"),
                    reader.get("/reports/" + other + "?realm=manufacturer"),
                    reader.post("/reports", report("Daily")),
                    reader.put("/reports/" + weekly, REPORT),
                    reader.send("DELETE", "/reports/" + weekly),
                    writer.send("DELETE", "/reports/" + other + "?realm=manufacturer"))) {
                assertEquals(403, refused.statusCode(), refused.body());
            }

            assertEquals(200, writer.post("/reports", report("Daily")).statusCode());
            assertEquals(204, writer.send("DELETE", "/reports/" + weekly).statusCode());
        }
        assertEquals(List.of("Daily"), names("/reports?realm=smartcity"));
        assertEquals(List.of("Monthly"), names("/reports?realm=manufacturer"));
    }

    /** A report of a line chart of these attributes, each written as {@code assetId:name}. */
    private static String withData(String name, String... attributes) {
        StringBuilder refs = new StringBuilder();
        for (String attribute : attributes) {
            String[] parts = attribute.split(":");
            refs.append(refs.isEmpty() ? "" : ",").append("{\"id\":\"").append(parts[0]).append("\",\"name\":\"")
                    .append(parts[1]).append("\"}");
        }
        return "{\"name\":\"" + name + "\",\"periodId\":\"last7\",\"template\":{\"widgets\":[{\"id\":\"w1\","
                + "\"widgetTypeId\":\"linechart\",\"widgetConfig\":{\"attributeRefs\":[" + refs + "]}}]}}";
    }

    @Test
    void showsAReportOnlyToAUserWhoMayReadAllItsDataButEveryReportToASuperUser() throws Exception {
        String lab = "5gONhfos3F5M9v8JcZSUoF";
        String hall = "2bMjSx0iy1usC9KKhT24h9";
        String rooms = save("/reports?realm=smartcity", withData("Rooms", lab + ":temperature", hall + ":humidity"));
        String climate = save("/reports?realm=smartcity", withData("Lab", lab + ":temperature"));
        save("/reports?realm=smartcity", report("Notes"));
        readableBy.put("reader", Map.of(lab, List.of("temperature"), hall, List.of("co2")));
        readableBy.put("writer", Map.of(lab, List.of("temperature")));
        Clock clock = Clock.fixed(Instant.ofEpochMilli(SAVED_AT), ZoneOffset.UTC);
        Router readerRouter = new Router(Logins.as(Logins.CITY_READER));
        Router writerRouter = new Router(Logins.as(Logins.CITY_WRITER));
        new ReportEndpoints(folder, clock, this::managerAs).register(readerRouter);
        new ReportEndpoints(folder, clock, this::managerAs).register(writerRouter);

        try (TestServer reader = new TestServer(readerRouter::register);
             TestServer writer = new TestServer(writerRouter::register)) {
            assertEquals(List.of("Lab", "Notes"), json(reader.get("/reports")).findValuesAsText("name"),
                    "not Rooms, whose humidity the reader may not read");
            assertEquals(1, askedFor.size(), "the manager is asked once for all the reports");
            assertEquals(200, reader.get("/reports/" + climate).statusCode());
            for (HttpResponse<String> hidden : List.of(
                    reader.get("/reports/" + rooms),
                    writer.put("/reports/" + rooms, withData("Rooms", lab + ":temperature")),
                    writer.send("DELETE", "/reports/" + rooms))) {
                assertEquals(404, hidden.statusCode(), hidden.body());
            }

            HttpResponse<String> unreadable = writer.post("/reports", withData("Hall", hall + ":humidity"));
            assertEquals(403, unreadable.statusCode());
            assertEquals("the report shows data that you may not read", json(unreadable).get("error").asText());
            assertEquals(403, writer.put("/reports/" + climate, withData("Lab", hall + ":humidity")).statusCode());
            assertEquals(200, writer.put("/reports/" + climate, withData("Lab", lab + ":temperature")).statusCode());
        }
        askedFor.clear();
        assertEquals(List.of("Lab", "Notes", "Rooms"), names("/reports?realm=smartcity"), "a super user sees all");
        assertEquals(List.of(), askedFor, "without asking the manager");
    }

    @Test
    void usesTheRealmOfTheUserWhenTheRequestNamesNone() throws Exception {
        String id = save("/reports", REPORT);

        assertEquals(List.of("Weekly"), names("/reports"));
        assertEquals(List.of("Weekly"), names("/reports?realm=master"));
        assertEquals(List.of(), names("/reports?realm=manufacturer"));
        assertEquals(200, server.get("/reports/" + id).statusCode());
        assertEquals(404, server.get("/reports/" + id + "?realm=manufacturer").statusCode());
        assertEquals(404, server.put("/reports/" + id + "?realm=manufacturer", REPORT).statusCode());
        assertEquals(404, server.send("DELETE", "/reports/" + id + "?realm=manufacturer").statusCode());
        assertTrue(Files.isRegularFile(folder.resolve("master").resolve(id + ".json")));

        assertEquals(204, server.send("DELETE", "/reports/" + id).statusCode());
        assertEquals(List.of(), names("/reports"));
    }

    @Test
    void refusesARealmThatIsNotARealmName() throws Exception {
        String id = UUID.randomUUID().toString();
        for (String realm : List.of("a%2Fb", "..", "a%20b", "a.b")) {
            assertEquals(400, server.get("/reports?realm=" + realm).statusCode(), realm);
            assertEquals(400, server.post("/reports?realm=" + realm, REPORT).statusCode(), realm);
            assertEquals(400, server.get("/reports/" + id + "?realm=" + realm).statusCode(), realm);
            HttpResponse<String> put = server.put("/reports/" + id + "?realm=" + realm, REPORT);
            assertEquals(400, put.statusCode(), realm);
            assertEquals("invalid realm", json(put).get("error").asText(), realm);
            assertEquals(400, server.send("DELETE", "/reports/" + id + "?realm=" + realm).statusCode(), realm);
        }
        try (Stream<Path> written = Files.list(folder)) {
            assertEquals(0, written.count(), "nothing was written");
        }
    }

    /**
     * A body with these properties, each given as JSON (a string with its quotes); one that is null is left out, and
     * {@code more} is more properties written out.
     */
    private static String body(String name, String periodId, String template, String more) {
        List<String> properties = new ArrayList<>();
        if (name != null) {
            properties.add("\"name\":" + name);
        }
        if (periodId != null) {
            properties.add("\"periodId\":" + periodId);
        }
        if (template != null) {
            properties.add("\"template\":" + template);
        }
        if (more != null) {
            properties.add(more);
        }
        return "{" + String.join(",", properties) + "}";
    }

    @Test
    void refusesWhatIsNotAReportThatCanBeOpened() throws Exception {
        String name = "\"A\"";
        String period = "\"last7\"";
        String template = "{\"widgets\":[]}";
        List<List<String>> invalid = List.of(
                List.of("invalid name", body(null, period, template, null)),
                List.of("invalid name", body("\"\"", period, template, null)),
                List.of("invalid name", body("\"   \"", period, template, null)),
                List.of("invalid name", body("5", period, template, null)),
                List.of("invalid name", body("\"" + "x".repeat(81) + "\"", period, template, null)),
                List.of("invalid name", body("\"two\\nlines\"", period, template, null)),
                List.of("invalid periodId", body(name, null, template, null)),
                List.of("invalid periodId", body(name, "\" \"", template, null)),
                List.of("invalid periodId", body(name, "7", template, null)),
                List.of("invalid template", body(name, period, null, null)),
                List.of("invalid template", body(name, period, "[]", null)),
                List.of("invalid template", body(name, period, "{}", null)),
                List.of("invalid template", body(name, period, "{\"widgets\":{}}", null)),
                List.of("invalid instructions", body(name, period, template, "\"instructions\":[]")),
                List.of("invalid schedule", body(name, period, template, "\"schedule\":\"daily\"")));
        String id = save("/reports", report("Existing"));

        for (List<String> entry : invalid) {
            HttpResponse<String> created = server.post("/reports", entry.get(1));
            HttpResponse<String> replaced = server.put("/reports/" + id, entry.get(1));

            assertEquals(400, created.statusCode(), entry.get(1));
            assertEquals(entry.get(0), json(created).get("error").asText(), entry.get(1));
            assertEquals(400, replaced.statusCode(), entry.get(1));
            assertEquals(entry.get(0), json(replaced).get("error").asText(), entry.get(1));
        }
        assertEquals(List.of("Existing"), names("/reports"), "nothing was saved or changed");
        assertEquals(400, server.post("/reports", "[]").statusCode());
    }

    @Test
    void acceptsTheLongestNameAndAReportWithoutInstructionsOrSchedule() throws Exception {
        String name = "x".repeat(80);

        String id = save("/reports", body("\"  " + name + "  \"", "\"last7\"", "{\"widgets\":[]}", null));

        JsonNode opened = json(server.get("/reports/" + id));
        assertEquals(name, opened.get("name").asText(), "the spaces around a name are not part of it");
        assertTrue(opened.get("instructions").isNull());
        assertTrue(opened.get("schedule").isNull());
    }

    @Test
    void leavesOutWhatIsNotPartOfAReportSoThatTheClientCannotChooseIt() throws Exception {
        String chosen = UUID.randomUUID().toString();
        String own = "\"id\":\"" + chosen + "\",\"createdAt\":5,\"updatedAt\":6,\"realm\":\"smartcity\",\"extra\":1";
        String id = save("/reports", body("\"Weekly\"", "\"last7\"", "{\"widgets\":[]}", own));

        JsonNode opened = json(server.get("/reports/" + id));

        assertNotEquals(chosen, id);
        assertEquals(SAVED_AT, opened.get("createdAt").asLong());
        assertEquals(SAVED_AT, opened.get("updatedAt").asLong());
        assertFalse(opened.has("extra"));
        assertFalse(opened.has("realm"));
        assertEquals(List.of(), names("/reports?realm=smartcity"));
    }

    @Test
    void answersAReportThatIsNotThereWithNotFoundAndAnIdThatIsNoIdWithBadRequest() throws Exception {
        String unknown = UUID.randomUUID().toString();

        HttpResponse<String> opened = server.get("/reports/" + unknown);
        HttpResponse<String> replaced = server.put("/reports/" + unknown, REPORT);
        HttpResponse<String> removed = server.send("DELETE", "/reports/" + unknown);
        assertEquals(404, opened.statusCode());
        assertEquals("report not found", json(opened).get("error").asText());
        assertEquals(404, replaced.statusCode());
        assertEquals(404, removed.statusCode());
        assertEquals("report not found", json(removed).get("error").asText());
        assertEquals(List.of(), names("/reports"), "a report is not made by saving over an unknown one");

        for (String id : List.of("not-an-id", "1", unknown.toUpperCase(), unknown + "x")) {
            HttpResponse<String> response = server.get("/reports/" + id);
            assertEquals(400, response.statusCode(), id);
            assertEquals("invalid report id", json(response).get("error").asText(), id);
            assertEquals(400, server.put("/reports/" + id, REPORT).statusCode(), id);
            assertEquals(400, server.send("DELETE", "/reports/" + id).statusCode(), id);
        }
    }

    @Test
    void refusesANameThatAnotherReportOfTheRealmHasAndSaysSo() throws Exception {
        save("/reports", REPORT);
        String monthly = save("/reports", report("Monthly"));

        HttpResponse<String> added = server.post("/reports", report("WEEKLY"));
        HttpResponse<String> renamed = server.put("/reports/" + monthly, report("weekly"));

        assertEquals(409, added.statusCode());
        assertEquals("a report with this name exists already", json(added).get("error").asText());
        assertEquals(409, renamed.statusCode());
        assertEquals(List.of("Monthly", "Weekly"), names("/reports"));
        assertEquals(200, server.post("/reports?realm=smartcity", report("Weekly")).statusCode());
    }

    @Test
    void keepsNamesInAnyScriptAsTheyAre() throws Exception {
        String id = save("/reports", report(UNICODE_NAME));

        assertEquals(UNICODE_NAME, json(server.get("/reports/" + id)).get("name").asText());
        assertEquals(List.of(UNICODE_NAME), names("/reports"));
    }

    @Test
    void onlyTakesTheMethodsThatItsPathsHave() throws Exception {
        String id = save("/reports", REPORT);

        HttpResponse<String> patched = server.send("PATCH", "/reports/" + id, REPORT);
        HttpResponse<String> put = server.put("/reports", REPORT);
        HttpResponse<String> removedAll = server.send("DELETE", "/reports");

        assertEquals(405, patched.statusCode());
        assertEquals("DELETE, GET, PUT", patched.headers().firstValue("Allow").orElse(null));
        assertEquals(405, put.statusCode());
        assertEquals("GET, POST", put.headers().firstValue("Allow").orElse(null));
        assertEquals(405, removedAll.statusCode(), "there is no way to remove all the reports at once");
        assertEquals("GET, POST", removedAll.headers().firstValue("Allow").orElse(null));
        assertEquals(List.of("Weekly"), names("/reports"), "the report is still there");
    }

    @Test
    void answersInternalErrorWithoutDetailsWhenTheReportCannotBeWritten() throws Exception {
        Files.writeString(folder.resolve("manufacturer"), "a file where the folder of the realm should be");

        HttpResponse<String> response = server.post("/reports?realm=manufacturer", REPORT);

        assertEquals(500, response.statusCode());
        assertEquals("internal error", json(response).get("error").asText());
        assertFalse(response.body().contains(folder.toString()));
    }
}
