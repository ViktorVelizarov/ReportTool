package com.example.reportservice.export;

import com.example.reportservice.auth.Access;
import com.example.reportservice.web.ApiException;
import com.example.reportservice.web.Binary;
import com.example.reportservice.web.Request;
import com.example.reportservice.web.Router;
import com.fasterxml.jackson.databind.JsonNode;

/**
 * The export endpoint: {@code POST /export/pdf}. A PDF of a saved report that is kept with it is
 * made by the endpoints of the saved reports, in the same way.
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

  /** Stands in for the renderer when there is no browser to make PDFs with. */
  public static final PdfRenderer UNAVAILABLE =
      (realm, width, report, token) -> {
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
   * as {@code width}, a whole number of pixels from 524 to 4000 (1280 when it is left out). The
   * rest of the report is passed to the page that is printed, which checks it, and which reads the
   * data of the report as the user.
   */
  private Object exportPdf(Request request) throws InterruptedException {
    JsonNode report = request.jsonBody();
    JsonNode realm = report.get("realm");
    String realmName = request.realm(realm == null || realm.isNull() ? null : realm.asText());
    byte[] pdf =
        renderer.render(realmName, widthOf(report.get("width")), report, request.user().token());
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
}
