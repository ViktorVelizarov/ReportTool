package com.example.reportservice.report;

import com.example.reportservice.web.ApiException;
import com.fasterxml.jackson.databind.JsonNode;

/**
 * What the web interface sends to have the PDF of a report template made and kept: the report as it
 * is on the page, which the page that is printed reads (see {@code model/exports.js} in the
 * frontend). The service checks what it keeps of it, and the template, whose data decides who may
 * see the PDF; the page that is printed checks the rest.
 *
 * @param name the name of the report without the spaces around it, which is the title of the PDF;
 *     it may be empty, as the field of the name may be
 * @param periodId the time frame of the report
 * @param asOf the moment that the report is made for, Unix milliseconds
 * @param template the layout and the widgets
 */
record PdfRequest(String name, String periodId, long asOf, JsonNode template) {

  /**
   * @throws ApiException 400 if the body is not a report that a PDF can be made of
   */
  static PdfRequest of(JsonNode body) {
    return new PdfRequest(
        name(body.get("name")),
        ReportDraft.periodId(body.get("periodId")),
        asOf(body.get("asOf")),
        ReportDraft.template(body.get("template")));
  }

  private static String name(JsonNode node) {
    if (node == null || node.isNull()) {
      return "";
    }
    String name = node.isTextual() ? node.asText().strip() : null;
    if (name == null
        || name.length() > ReportDraft.MAX_NAME_LENGTH
        || name.chars().anyMatch(Character::isISOControl)) {
      throw new ApiException(400, "invalid name");
    }
    return name;
  }

  private static long asOf(JsonNode node) {
    if (node == null
        || !node.isIntegralNumber()
        || !node.canConvertToLong()
        || node.asLong() <= 0) {
      throw new ApiException(400, "invalid asOf");
    }
    return node.asLong();
  }
}
