package com.example.reportservice.ai;

import static org.junit.jupiter.api.Assertions.assertEquals;

import com.example.reportservice.json.Json;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.ZoneId;
import org.junit.jupiter.api.Test;

/** The report in a request for its text; what is not a report is in {@link AiEndpointsTest}. */
class TextRequestTest {

  private static TextRequest of(String json) throws Exception {
    return TextRequest.of(Json.read(json.getBytes(StandardCharsets.UTF_8)));
  }

  @Test
  void takesTheReportAsTheWebInterfaceSendsIt() throws Exception {
    TextRequest report =
        of(
            "{\"name\":\"  Irrigation  \",\"periodId\":\"lastMonth\",\"asOf\":1791100000000,"
                + "\"timeZone\":\"Asia/Kolkata\",\"template\":{\"widgets\":[]},"
                + "\"instructions\":{\"subject\":\" Flow \",\"focus\":\"Drops\"}}");

    assertEquals("Irrigation", report.name());
    assertEquals("lastMonth", report.periodId());
    assertEquals(Instant.ofEpochMilli(1791100000000L), report.asOf());
    assertEquals(ZoneId.of("Asia/Kolkata"), report.zone());
    assertEquals("{\"widgets\":[]}", report.template().toString());
    assertEquals(new Instructions("Flow", "Drops", true, true), report.instructions());
  }

  @Test
  void aReportWithoutANameOrATimeZoneIsUntitledAndInUtc() throws Exception {
    TextRequest report =
        of(
            "{\"name\":null,\"periodId\":\"last7\",\"asOf\":1791100000000,"
                + "\"template\":{\"widgets\":[]},\"instructions\":{}}");

    assertEquals("", report.name());
    assertEquals(ZoneId.of("UTC"), report.zone());
    assertEquals(
        "",
        of("{\"periodId\":\"last7\",\"asOf\":1,\"template\":{\"widgets\":[]},"
                + "\"instructions\":{}}")
            .name());
  }
}
