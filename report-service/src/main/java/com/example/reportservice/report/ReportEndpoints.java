package com.example.reportservice.report;

import com.example.reportservice.auth.Access;
import com.example.reportservice.auth.User;
import com.example.reportservice.export.PdfEndpoints;
import com.example.reportservice.export.PdfRenderer;
import com.example.reportservice.openremote.ManagerApi;
import com.example.reportservice.report.ReportData.AttributeRef;
import com.example.reportservice.web.ApiException;
import com.example.reportservice.web.Binary;
import com.example.reportservice.web.NoContent;
import com.example.reportservice.web.Request;
import com.example.reportservice.web.Router;
import com.fasterxml.jackson.databind.JsonNode;
import java.io.IOException;
import java.nio.file.Path;
import java.time.Clock;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.function.Predicate;

/**
 * The endpoints of the report templates: {@code GET /reports} and {@code GET /reports/{id}} for
 * users with the role {@code read:services}, and {@code POST /reports}, {@code PUT /reports/{id}}
 * and {@code DELETE /reports/{id}} for users with the role {@code write:services}. And of their
 * saved reports, the PDFs that were made of them and are kept with them: {@code GET
 * /reports/{id}/finished} and {@code GET /reports/{id}/finished/{finishedId}} for users with the
 * role {@code read:services}, and {@code POST /reports/{id}/finished} for users with the role
 * {@code write:services}. They work on the reports of the realm of the {@code realm} query
 * parameter, or of the realm of the user if there is none, and keep them in a {@link ReportStore}
 * and a {@link FinishedReportStore}. A report template that is removed takes its saved reports and
 * the runs of its schedule ({@link RunStore}) with it.
 *
 * <p>The report templates of a realm are shared by everyone who may use the realm, but a report is
 * only there for a user who may read all the data that it shows ({@link ReportData}): the others do
 * not see it in the list, and cannot open, save over or delete it (404). A user may save a report
 * only when they may read all its data (403 otherwise). A super user may read every asset there is,
 * so every report is there for them, also one with an asset that was deleted, which they can then
 * mend or delete.
 *
 * <p>A saved report shows what its maker could read to everyone who opens it, so it is there for a
 * user who sees its report template only when they may read all the data in it as well ({@link
 * ReportData#shownInPdf}); a super user sees them all.
 */
public final class ReportEndpoints {

  private final ReportStore store;
  private final FinishedReportStore finished;
  private final RunStore runs;
  private final Clock clock;
  private final Function<User, ManagerApi> managerAs;
  private final PdfRenderer renderer;

  /**
   * @param folder where the reports are kept; it is made if it is not there
   * @param clock the time that a report is saved at, and that a PDF is made at
   * @param managerAs the manager's API as the user, which gives what data the user may read
   * @param renderer what makes the PDFs that are kept
   * @throws IOException if the folder cannot be made
   */
  public ReportEndpoints(
      Path folder, Clock clock, Function<User, ManagerApi> managerAs, PdfRenderer renderer)
      throws IOException {
    this.store = new ReportStore(folder, clock);
    this.finished = new FinishedReportStore(folder);
    this.runs = new RunStore(folder);
    this.clock = clock;
    this.managerAs = managerAs;
    this.renderer = renderer;
  }

  public void register(Router router) {
    router.get("/reports", Access.READ, this::list);
    router.post("/reports", Access.WRITE, this::create);
    router.get("/reports/{id}", Access.READ, this::open);
    router.put("/reports/{id}", Access.WRITE, this::replace);
    router.delete("/reports/{id}", Access.WRITE, this::remove);
    router.get("/reports/{id}/finished", Access.READ, this::listFinished);
    router.post("/reports/{id}/finished", Access.WRITE, this::finish);
    router.get("/reports/{id}/finished/{finishedId}", Access.READ, this::openFinished);
  }

  /**
   * {@code GET /reports?realm=}: the report templates of the realm that are there for the user, by
   * name, each as {@code {id, name, updatedAt}}.
   */
  private Object list(Request request) throws IOException, InterruptedException {
    List<SavedReport> reports = store.list(request.realm());
    return reports.stream().filter(shownTo(request, reports)).map(SavedReport::summary).toList();
  }

  /**
   * {@code POST /reports?realm=}: saves the report in the body as a new report. The body has the
   * {@code name}, {@code periodId} and {@code template} of the report, and its {@code instructions}
   * and {@code schedule} if it has any. The answer is the {@code {id, name, updatedAt}} of the
   * report; a name that another report of the realm has is a 409.
   */
  private Object create(Request request) throws IOException, InterruptedException {
    ReportDraft draft = ReportDraft.of(request.jsonBody());
    requireReadable(request, draft.template());
    return store.create(request.realm(), draft);
  }

  /** {@code GET /reports/{id}?realm=}: the report template with everything that was saved of it. */
  private Object open(Request request) throws IOException, InterruptedException {
    return shownReport(request);
  }

  /**
   * {@code PUT /reports/{id}?realm=}: saves the report in the body over the report template with
   * the ID, under the name the body gives it. Answers like {@code POST /reports}; an ID that the
   * realm does not have is a 404.
   */
  private Object replace(Request request) throws IOException, InterruptedException {
    SavedReport saved = shownReport(request);
    ReportDraft draft = ReportDraft.of(request.jsonBody());
    requireReadable(request, draft.template());
    return store.update(request.realm(), saved.id(), draft);
  }

  /**
   * {@code DELETE /reports/{id}?realm=}: removes the report template with the ID, whose name is
   * then free again, and then its saved reports and the runs of its schedule. The answer has no
   * body; an ID that the realm does not have is a 404.
   */
  private Object remove(Request request) throws IOException, InterruptedException {
    String realm = request.realm();
    String id = shownReport(request).id();
    store.delete(realm, id);
    finished.deleteAll(realm, id);
    runs.deleteAll(realm, id);
    return new NoContent();
  }

  /**
   * {@code GET /reports/{id}/finished?realm=}: the saved reports of the report template that are
   * there for the user, newest first, each as {@code {id, name, periodId, asOf, createdAt,
   * createdBy, runId}}: {@code runId} names the run of the schedule that made it, and is null for a
   * PDF that a user had made.
   */
  private Object listFinished(Request request) throws IOException, InterruptedException {
    List<FinishedReport> reports = finished.list(request.realm(), shownReport(request).id());
    return reports.stream()
        .filter(finishedShownTo(request, reports))
        .map(FinishedReport::summary)
        .toList();
  }

  /**
   * {@code POST /reports/{id}/finished?realm=}: makes the PDF of the report in the body, as {@code
   * POST /export/pdf} does, and keeps it as a saved report of the report template with the ID. The
   * body is the report as it is on the page, also when it has changes that are not saved, and the
   * answer is its PDF. A user may only keep a PDF whose data they may all read (403 otherwise).
   */
  private Object finish(Request request) throws IOException, InterruptedException {
    String realm = request.realm();
    String reportId = shownReport(request).id();
    JsonNode body = request.jsonBody();
    PdfRequest report = PdfRequest.of(body);
    int width = PdfEndpoints.widthOf(body.get("width"));
    String timeZone = PdfEndpoints.timeZoneOf(body.get("timeZone"));
    requireReadable(request, report.template());
    User user = request.user();
    Map<String, Set<String>> shows =
        ReportData.shownInPdf(managerAs.apply(user), realm, report.template());

    byte[] pdf = renderer.render(realm, width, timeZone, body, user.token());
    finished.keep(
        realm,
        reportId,
        new FinishedReport(
            UUID.randomUUID().toString(),
            report.name(),
            report.periodId(),
            report.asOf(),
            clock.millis(),
            user.name(),
            null,
            shows),
        pdf);
    // a report template that was removed while its PDF was made takes the PDF with it
    if (store.find(realm, reportId).isEmpty()) {
      finished.deleteAll(realm, reportId);
      throw new ApiException(404, "report template not found");
    }
    return new Binary("application/pdf", pdf);
  }

  /**
   * {@code GET /reports/{id}/finished/{finishedId}?realm=}: the PDF of the saved report. One that
   * the report template does not have, or that is not there for the user, is a 404.
   */
  private Object openFinished(Request request) throws IOException, InterruptedException {
    String realm = request.realm();
    String reportId = shownReport(request).id();
    String id = request.path("finishedId", ReportStore.ID, "saved report id");
    FinishedReport report = finished.find(realm, reportId, id).orElse(null);
    if (report == null || !finishedShownTo(request, List.of(report)).test(report)) {
      throw new ApiException(404, "saved report not found");
    }
    return new Binary("application/pdf", finished.pdf(realm, reportId, id));
  }

  /**
   * The report template with the ID of the path, when it is there for the user.
   *
   * @throws ApiException 404 if the realm has no such report, or it is not there for the user
   */
  private SavedReport shownReport(Request request) throws IOException, InterruptedException {
    SavedReport report =
        store.find(request.realm(), request.path("id", ReportStore.ID, "report id")).orElse(null);
    if (report == null || !shownTo(request, List.of(report)).test(report)) {
      throw new ApiException(404, "report template not found");
    }
    return report;
  }

  /**
   * Which of the reports are there for the user who asks: all of them for a super user, else those
   * they may read.
   */
  private Predicate<SavedReport> shownTo(Request request, List<SavedReport> reports)
      throws IOException, InterruptedException {
    User user = request.user();
    if (user.superUser()) {
      return report -> true;
    }
    Set<AttributeRef> shown = new HashSet<>();
    reports.forEach(report -> shown.addAll(ReportData.shownBy(report.template())));
    Set<AttributeRef> readable = ReportData.readable(managerAs.apply(user), request.realm(), shown);
    return report -> readable.containsAll(ReportData.shownBy(report.template()));
  }

  /**
   * Which of the saved reports are there for the user who asks: all of them for a super user, else
   * those whose data they may all read.
   */
  private Predicate<FinishedReport> finishedShownTo(Request request, List<FinishedReport> reports)
      throws IOException, InterruptedException {
    User user = request.user();
    if (user.superUser()) {
      return report -> true;
    }
    Predicate<Map<String, Set<String>>> readsAll =
        ReportData.readsAll(
            managerAs.apply(user),
            request.realm(),
            reports.stream().map(FinishedReport::shows).toList());
    return report -> readsAll.test(report.shows());
  }

  /**
   * @throws ApiException 403 if the template shows data that the user who asks may not read
   */
  private void requireReadable(Request request, JsonNode template)
      throws IOException, InterruptedException {
    User user = request.user();
    Set<AttributeRef> shown = ReportData.shownBy(template);
    if (!user.superUser()
        && !shown.isEmpty()
        && !ReportData.readable(managerAs.apply(user), request.realm(), shown).containsAll(shown)) {
      throw new ApiException(403, "the report shows data that you may not read");
    }
  }
}
