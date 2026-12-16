package com.example.reportservice.ai;

import com.example.reportservice.export.PdfEndpoints;
import com.example.reportservice.figures.TimeFrame;
import com.example.reportservice.web.ApiException;
import com.fasterxml.jackson.databind.JsonNode;
import java.time.Instant;
import java.time.ZoneId;

/**
 * A report to write the text of: the report as the web interface has it open, or as a schedule
 * makes it.
 *
 * @param name the name of the report, without the spaces around it; it may be empty
 * @param periodId the time frame of the report
 * @param asOf the moment that the report is made for
 * @param zone the time zone of the report, on whose clock its time frame, its days and its dates
 *     are counted and written
 * @param template the layout and the widgets
 * @param instructions what the author tells the AI
 */
public record TextRequest(
    String name,
    String periodId,
    Instant asOf,
    ZoneId zone,
    JsonNode template,
    Instructions instructions) {

  /**
   * The report in the body of {@code POST /ai/text}: {@code {name, periodId, asOf, timeZone,
   * template, instructions}}, as a request for a PDF has them, with the time zone of the browser
   * and the instructions of the report. The name only goes into the prompt, whose length is
   * limited.
   *
   * @throws ApiException 400 if the body is not such a report
   */
  static TextRequest of(JsonNode body) {
    return new TextRequest(
        name(body.get("name")),
        periodId(body.get("periodId")),
        asOf(body.get("asOf")),
        ZoneId.of(PdfEndpoints.timeZoneOf(body.get("timeZone"))),
        template(body.get("template")),
        instructions(body.get("instructions")));
  }

  private static String name(JsonNode node) {
    if (node == null || node.isNull()) {
      return "";
    }
    if (!node.isTextual()) {
      throw new ApiException(400, "invalid name");
    }
    return node.asText().strip();
  }

  private static String periodId(JsonNode node) {
    if (node == null || !node.isTextual() || !TimeFrame.exists(node.asText())) {
      throw new ApiException(400, "invalid periodId");
    }
    return node.asText();
  }

  private static Instant asOf(JsonNode node) {
    if (node == null
        || !node.isIntegralNumber()
        || !node.canConvertToLong()
        || node.asLong() <= 0) {
      throw new ApiException(400, "invalid asOf");
    }
    return Instant.ofEpochMilli(node.asLong());
  }

  /** A template has a list of widgets, which may be empty. */
  private static JsonNode template(JsonNode node) {
    if (node == null || !node.isObject() || !node.path("widgets").isArray()) {
      throw new ApiException(400, "invalid template");
    }
    return node;
  }

  private static Instructions instructions(JsonNode node) {
    if (node == null || !node.isObject()) {
      throw new ApiException(400, "invalid instructions");
    }
    return Instructions.of(node);
  }
}
