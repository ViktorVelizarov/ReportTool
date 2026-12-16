package com.example.reportservice.export;

import com.example.reportservice.auth.Access;
import com.example.reportservice.web.ApiException;
import com.example.reportservice.web.Binary;
import com.example.reportservice.web.Request;
import com.example.reportservice.web.Router;
import com.fasterxml.jackson.databind.JsonNode;
import java.time.ZoneId;
import java.util.Set;

/**
 * The export endpoint: {@code POST /export/pdf}. A PDF of a report template that is kept with it is
 * made by the endpoints of the report templates, in the same way.
 */
public final class PdfEndpoints {

  /** The width of the layout of a report that does not say which width it has in Preview. */
  static final int DEFAULT_WIDTH = 1280;

  /**
   * The widths that a report can be laid out in. A page is printed at most at twice its size, and a
   * window wider than 4000 pixels is not one that a report is made in.
   */
  static final int MIN_WIDTH = 524;

  static final int MAX_WIDTH = 4000;

  /** The time zone of a report that does not say which one its author has. */
  static final String DEFAULT_TIME_ZONE = "UTC";

  /**
   * The time zones that a report can be made in: those of the time zone database, which the
   * browsers know by the same names.
   */
  private static final Set<String> TIME_ZONES = ZoneId.getAvailableZoneIds();

  /** Stands in for the renderer when there is no browser to make PDFs with. */
  public static final PdfRenderer UNAVAILABLE =
      (realm, width, timeZone, report, token) -> {
        throw new ApiException(
            503, "PDF export needs Playwright's Chromium, which is not installed (see the README)");
      };

  private final PdfRenderer renderer;

  public PdfEndpoints(PdfRenderer renderer) {
    this.renderer = renderer;
  }

  public void register(Router router) {
    router.post("/export/pdf", Access.READ, this::exportPdf);
  }

  /**
   * {@code POST /export/pdf}: the PDF of the report in the body, for users with the role {@code
   * read:services}. The body is a JSON object that has the realm that the report is about as {@code
   * realm} (the realm of the user when it names none), and the width that the report has in Preview
   * as {@code width}, a whole number of pixels from 524 to 4000 (1280 when it is left out), and the
   * time zone of the browser of its author as {@code timeZone}, such as {@code Europe/Amsterdam}
   * (UTC when it is left out). The rest of the report is passed to the page that is printed, which
   * checks it, and which reads the data of the report as the user.
   */
  private Object exportPdf(Request request) throws InterruptedException {
    JsonNode report = request.jsonBody();
    JsonNode realm = report.get("realm");
    String realmName = request.realm(realm == null || realm.isNull() ? null : realm.asText());
    byte[] pdf =
        renderer.render(
            realmName,
            widthOf(report.get("width")),
            timeZoneOf(report.get("timeZone")),
            report,
            request.user().token());
    return new Binary("application/pdf", pdf);
  }

  /**
   * The width that a request for a PDF gives the report: a whole number of pixels from 524 to 4000,
   * or 1280 when it gives none.
   *
   * @throws ApiException 400 for any other width
   */
  public static int widthOf(JsonNode width) {
    if (width == null || width.isNull()) {
      return DEFAULT_WIDTH;
    }
    if (!width.isIntegralNumber()
        || !width.canConvertToInt()
        || width.asInt() < MIN_WIDTH
        || width.asInt() > MAX_WIDTH) {
      throw new ApiException(400, "invalid width");
    }
    return width.asInt();
  }

  /**
   * The time zone that a request for a PDF gives the report: a name of the time zone database, such
   * as {@code Europe/Amsterdam}, which is what a browser calls its time zone, or UTC when it gives
   * none.
   *
   * @throws ApiException 400 for any other time zone
   */
  public static String timeZoneOf(JsonNode timeZone) {
    if (timeZone == null || timeZone.isNull()) {
      return DEFAULT_TIME_ZONE;
    }
    if (!timeZone.isTextual() || !TIME_ZONES.contains(timeZone.asText())) {
      throw new ApiException(400, "invalid timeZone");
    }
    return timeZone.asText();
  }
}
