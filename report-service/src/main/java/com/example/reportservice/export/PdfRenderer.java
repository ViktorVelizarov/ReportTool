package com.example.reportservice.export;

import com.fasterxml.jackson.databind.JsonNode;

/** Makes the PDF of a report. */
@FunctionalInterface
public interface PdfRenderer {

  /**
   * @param realm the realm whose data the report shows
   * @param width the width in pixels that the report is laid out in, which is the width that it has
   *     in Preview
   * @param timeZone the time zone that the report is made in, such as {@code Europe/Amsterdam}: its
   *     time frame and its times are those of that zone, as they are in the browser of its author
   * @param report the report as the web interface posts it (see {@code model/exports.js} in the
   *     frontend)
   * @param token the access token of the user who asks for the PDF, which the page that is printed
   *     sends with its calls to the service, so that it reads what the user may read; null when no
   *     login is required
   * @return the PDF
   * @throws com.example.reportservice.web.ApiException 502 when the PDF could not be made, 503 when
   *     there is nothing to make it with or too many are being made
   */
  byte[] render(String realm, int width, String timeZone, JsonNode report, String token)
      throws InterruptedException;
}
