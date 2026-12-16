package com.example.reportservice.report;

import com.example.reportservice.auth.Access;
import com.example.reportservice.auth.User;
import com.example.reportservice.openremote.ManagerApi;
import com.example.reportservice.report.ReportData.AttributeRef;
import com.example.reportservice.web.ApiException;
import com.example.reportservice.web.Request;
import com.example.reportservice.web.Router;
import com.fasterxml.jackson.databind.JsonNode;
import java.io.IOException;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;

/**
 * The endpoints of the runs of the schedules ({@link ScheduledReports}), with which the reports of
 * runs with AI text are found, checked and sent: {@code GET /runs}, {@code GET /runs/{id}} and
 * {@code POST /runs/{id}/send}, all for users with the role {@code write:services}, as checking the
 * text is part of making a report. The web interface lists the runs that wait for approval, and
 * opens one to check its text. They work on the runs of the realm of the {@code realm} query
 * parameter, or of the realm of the user if there is none.
 *
 * <p>A run is there for a user when its report template is ({@link ReportEndpoints}): for a super
 * user, and for a user who may read all the data that the report shows. For the others it is a 404,
 * as is a run whose report template was removed.
 */
public final class RunEndpoints {

  private final ScheduledReports schedules;
  private final Function<User, ManagerApi> managerAs;

  /**
   * @param schedules the scheduled reports, which keep the runs and send their reports
   * @param managerAs the manager's API as the user, which gives what data the user may read
   */
  public RunEndpoints(ScheduledReports schedules, Function<User, ManagerApi> managerAs) {
    this.schedules = schedules;
    this.managerAs = managerAs;
  }

  public void register(Router router) {
    router.get("/runs", Access.WRITE, this::listWaiting);
    router.get("/runs/{id}", Access.WRITE, this::open);
    router.post("/runs/{id}/send", Access.WRITE, this::send);
  }

  /**
   * {@code GET /runs?realm=}: the runs of the realm that wait for approval and are there for the
   * user, oldest moment first ({@link ScheduledReports#waiting}), as {@code [{id, reportId, name,
   * at, periodId, createdAt}]}, with the name and the time frame of the report template as it is
   * saved now, as its report is made with them.
   */
  private Object listWaiting(Request request) throws IOException, InterruptedException {
    String realm = request.realm();
    List<ScheduledReports.Waiting> waiting = schedules.waiting(realm);
    User user = request.user();
    Set<AttributeRef> readable = Set.of();
    if (!user.superUser()) {
      Set<AttributeRef> shown = new HashSet<>();
      waiting.forEach(run -> shown.addAll(ReportData.shownBy(run.report().template())));
      readable = ReportData.readable(managerAs.apply(user), realm, shown);
    }
    Set<AttributeRef> mayRead = readable;
    return waiting.stream()
        .filter(
            run ->
                user.superUser()
                    || mayRead.containsAll(ReportData.shownBy(run.report().template())))
        .map(WaitingRun::of)
        .toList();
  }

  /** A run that waits for approval, as the web interface lists it. */
  private record WaitingRun(
      String id, String reportId, String name, long at, String periodId, long createdAt) {

    static WaitingRun of(ScheduledReports.Waiting waiting) {
      Run run = waiting.run();
      return new WaitingRun(
          run.id(),
          run.reportId(),
          waiting.report().name(),
          run.at(),
          waiting.report().periodId(),
          run.createdAt());
    }
  }

  /**
   * {@code GET /runs/{id}?realm=}: the run, as {@code {id, reportId, at, periodId, aiText, state,
   * createdAt, finishedId, error, approvedBy, text, writtenFor, remindedAt}} ({@link Run}). While
   * its {@code state} is {@code waiting}, the web interface opens its report template as of the
   * moment {@code at}, with the {@code text} that the AI wrote for it when the report was not saved
   * again since ({@code writtenFor}), or else has the text written then.
   */
  private Object open(Request request) throws IOException, InterruptedException {
    return shownRun(request);
  }

  /**
   * {@code POST /runs/{id}/send?realm=}: makes the report of a run that waits with the text that
   * was checked, keeps it and emails it to the recipients of its schedule ({@link
   * ScheduledReports#send}). The body has the blocks of text that were approved as {@code text},
   * {@code {block id: text}}, as the web interface sends them for a PDF, and the {@code updatedAt}
   * of the report template that the text was written for. The answer is the run as it is then:
   * {@code sent}, or {@code made} when the report was kept but not emailed. A run that does not
   * wait any more, or whose report template was saved again or has no schedule that is on, is a
   * 409.
   */
  private Object send(Request request) throws IOException, InterruptedException {
    Run run = shownRun(request);
    JsonNode body = request.jsonBody();
    Map<String, String> text = textOf(body.get("text"));
    long updatedAt = updatedAtOf(body.get("updatedAt"));
    return schedules.send(request.realm(), run.id(), text, updatedAt, request.user().name());
  }

  /**
   * The run with the ID of the path, when it is there for the user.
   *
   * @throws ApiException 404 if the realm has no such run, or it is not there for the user
   */
  private Run shownRun(Request request) throws IOException, InterruptedException {
    String realm = request.realm();
    Run run = schedules.find(realm, request.path("id", ReportStore.ID, "run id")).orElse(null);
    SavedReport report = run == null ? null : schedules.reportOf(realm, run).orElse(null);
    if (report == null || !shownTo(request.user(), realm, report)) {
      throw new ApiException(404, "run not found");
    }
    return run;
  }

  /**
   * Whether the report template is there for the user: a super user, or one who may read its data.
   */
  private boolean shownTo(User user, String realm, SavedReport report)
      throws IOException, InterruptedException {
    if (user.superUser()) {
      return true;
    }
    Set<AttributeRef> shown = ReportData.shownBy(report.template());
    return ReportData.readable(managerAs.apply(user), realm, shown).containsAll(shown);
  }

  /** The blocks of text by their IDs: each is a text that is not blank. */
  private static Map<String, String> textOf(JsonNode node) {
    if (node == null || !node.isObject()) {
      throw new ApiException(400, "invalid text");
    }
    Map<String, String> text = new LinkedHashMap<>();
    for (Map.Entry<String, JsonNode> block : node.properties()) {
      JsonNode value = block.getValue();
      if (!value.isTextual() || value.asText().isBlank()) {
        throw new ApiException(400, "invalid text");
      }
      text.put(block.getKey(), value.asText());
    }
    return text;
  }

  private static long updatedAtOf(JsonNode node) {
    if (node == null || !node.isIntegralNumber() || !node.canConvertToLong()) {
      throw new ApiException(400, "invalid updatedAt");
    }
    return node.asLong();
  }
}
