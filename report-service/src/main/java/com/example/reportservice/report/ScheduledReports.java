package com.example.reportservice.report;

import com.example.reportservice.ai.Instructions;
import com.example.reportservice.ai.ReportText;
import com.example.reportservice.ai.TextRequest;
import com.example.reportservice.ai.TextWriter;
import com.example.reportservice.export.PdfRenderer;
import com.example.reportservice.json.Json;
import com.example.reportservice.mail.Mailer;
import com.example.reportservice.openremote.ManagerApi;
import com.example.reportservice.web.ApiException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.io.IOException;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.function.Function;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Makes the reports of the schedules of the report templates. Every minute it looks for the
 * schedules that make reports ({@link Schedule#makesReports}) and have a moment that is due, and
 * makes a run for each ({@link Run}), one at a time, as a PDF takes much of the memory of the
 * service:
 *
 * <ul>
 *   <li>a report without AI text is made as a PDF and kept as a saved report of its report
 *       template, as the report is at the moment of the schedule, in the width and the time zone of
 *       its schedule, with the data that the service user may read; then it is emailed to the
 *       recipients of the schedule ({@link ReportEmail}), when email is set up;
 *   <li>a report with AI text waits for its text to be checked: the AI writes the text from the
 *       answers saved with the report, as the service user reads its data, and its report admin
 *       gets an email that asks for the check, with a link to Report Studio in the manager. The web
 *       interface lists the reports that wait ({@link #waiting}), and someone who may change the
 *       reports opens one there and approves, edits or removes each block of its text. When the AI
 *       cannot write the text with the run, the web interface has it written then. Then {@link
 *       #send} makes the report as one without AI text is made, with the text, and emails it.
 *       Nothing is sent before that, and the report admin gets a reminder each day while it waits.
 * </ul>
 *
 * <p>A moment is due once it has passed, unless the schedule got its moments later ({@link
 * SavedReport#scheduledSince}) or there was a run for it or a later moment already. When more than
 * one moment of a schedule is due, as after the service was down, only the last of them is made. A
 * run that fails is kept as failed and not tried again, and neither is an email that fails: the
 * report is kept all the same.
 *
 * <p>It reads and writes the files of the report templates in the folder of the service as the
 * endpoints of the report templates do ({@link ReportEndpoints}); each of their files is written in
 * one step, so neither sees a file of the other half written.
 */
public final class ScheduledReports implements AutoCloseable {

  /** Gives a new access token of the service user, with which the page of a PDF reads its data. */
  @FunctionalInterface
  public interface ServiceLogin {
    String newToken() throws IOException, InterruptedException;
  }

  private static final Logger LOG = LoggerFactory.getLogger(ScheduledReports.class);
  private static final Duration EVERY = Duration.ofMinutes(1);

  /**
   * How long after the start of a minute the schedules are checked, so that a moment at the start
   * of that minute has passed on the clock of the service by then.
   */
  private static final Duration AFTER_THE_MINUTE = Duration.ofSeconds(1);

  /** How long after the last email the report admin of a report that waits is reminded of it. */
  static final Duration REMIND_AFTER = Duration.ofDays(1);

  private final ReportStore reports;
  private final FinishedReportStore finished;
  private final RunStore runs;
  private final Clock clock;
  private final ManagerApi serviceUser;
  private final ServiceLogin login;
  private final PdfRenderer renderer;
  private final Mailer mailer;
  private final TextWriter texts;
  private final Function<String, String> managerLink;

  /** The runs that are being sent, by realm and ID, so that a run is sent only once. */
  private final Set<String> sending = ConcurrentHashMap.newKeySet();

  /**
   * The moment of the last run of each report template by its ID, for each realm: read from the
   * files of the runs when the realm is first checked, and kept up to date after. Only the timer
   * uses it.
   */
  private final Map<String, Map<String, Long>> lastRuns = new HashMap<>();

  private ScheduledExecutorService timer;

  /**
   * @param folder the folder of the report templates
   * @param clock the time that decides which moments are due, and that a run is made at
   * @param serviceUser the manager's API as the service user, which reads the data of the reports
   * @param login gives the token of the service user that the page of a PDF reads its data with
   * @param renderer what makes the PDFs
   * @param mailer what emails the PDFs to the recipients of the schedules; null when email is not
   *     set up, and then the PDFs are only kept
   * @param texts what has the AI write the text of a report
   * @param managerLink the address that opens Report Studio in the manager for a user who logs in
   *     to the realm with that name, which the emails to a report admin link to
   * @throws IOException if the folder cannot be made
   */
  public ScheduledReports(
      Path folder,
      Clock clock,
      ManagerApi serviceUser,
      ServiceLogin login,
      PdfRenderer renderer,
      Mailer mailer,
      TextWriter texts,
      Function<String, String> managerLink)
      throws IOException {
    this.reports = new ReportStore(folder, clock);
    this.finished = new FinishedReportStore(folder);
    this.runs = new RunStore(folder);
    this.clock = clock;
    this.serviceUser = serviceUser;
    this.login = login;
    this.renderer = renderer;
    this.mailer = mailer;
    this.texts = texts;
    this.managerLink = managerLink;
  }

  /** Checks the schedules every minute, from the start of the next minute on. */
  public synchronized void start() {
    if (timer != null) {
      return;
    }
    timer =
        Executors.newSingleThreadScheduledExecutor(
            Thread.ofPlatform().name("scheduled-reports").daemon().factory());
    long every = EVERY.toMillis();
    long delay = every - clock.millis() % every + AFTER_THE_MINUTE.toMillis();
    timer.scheduleAtFixedRate(this::checkOnTime, delay, every, TimeUnit.MILLISECONDS);
    LOG.info("Checking the schedules of the report templates every minute");
  }

  /** Stops the timer; a run that is being made is broken off. */
  @Override
  public synchronized void close() {
    if (timer != null) {
      timer.shutdownNow();
    }
  }

  /**
   * Checks the schedules for the timer, which would stop for good if a check threw: a check that
   * fails is logged, and the next one comes as planned.
   */
  private void checkOnTime() {
    try {
      check();
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
    } catch (RuntimeException e) {
      LOG.error("Cannot check the schedules of the report templates: {}", e.toString());
    }
  }

  /**
   * Makes a run for each schedule that makes reports and has a moment that is due: the last one.
   * Then it reminds the report admins of the reports that wait for approval when they were last
   * emailed about them a day ago or more. A report template whose schedule cannot be checked is
   * logged and does not keep the others from being checked.
   */
  void check() throws InterruptedException {
    Instant now = clock.instant();
    for (String realm : reports.realms()) {
      Map<String, Long> last = lastRuns.computeIfAbsent(realm, runs::lastRuns);
      for (SavedReport report : reports.list(realm)) {
        try {
          check(realm, report, last, now);
        } catch (RuntimeException e) {
          LOG.error(
              "Cannot check the schedule of the report template {} of the realm {}: {}",
              report.id(),
              realm,
              e.toString());
        }
      }
      remind(realm, now);
    }
  }

  /**
   * The runs of the realm that wait for approval, oldest moment first, each with its report
   * template: those whose report can still be sent, as its template is there and has a schedule
   * that is on ({@link #send}).
   */
  List<Waiting> waiting(String realm) {
    Map<String, SavedReport> scheduled = new HashMap<>();
    for (SavedReport report : reports.list(realm)) {
      if (report.schedule() != null && report.schedule().makesReports()) {
        scheduled.put(report.id(), report);
      }
    }
    return runs.list(realm).stream()
        .filter(run -> run.state() == Run.State.WAITING && scheduled.containsKey(run.reportId()))
        .map(run -> new Waiting(run, scheduled.get(run.reportId())))
        .sorted(Comparator.comparingLong(waiting -> waiting.run().at()))
        .toList();
  }

  /** A run that waits for approval, with its report template as it is saved now. */
  record Waiting(Run run, SavedReport report) {}

  /**
   * Reminds the report admin of each report of the realm that waits for approval, when they were
   * last emailed about it {@link #REMIND_AFTER} ago or more, when email is set up. The reminder is
   * noted on the run, also when it fails, so that the next one follows a day later.
   */
  private void remind(String realm, Instant now) {
    if (mailer == null) {
      return;
    }
    for (Waiting waiting : waiting(realm)) {
      Run run = waiting.run();
      SavedReport report = waiting.report();
      String admin = report.schedule().admin();
      if (admin == null
          || admin.isBlank()
          || now.toEpochMilli() - run.lastAskedAt() < REMIND_AFTER.toMillis()
          || sending.contains(realm + "/" + run.id())) {
        continue;
      }
      String error = null;
      try {
        mailer.send(ReportEmail.reminder(report, run, realm, managerLink));
        LOG.info(
            "Reminded the report admin of the scheduled report {} of the realm {} that it waits for"
                + " approval",
            report.id(),
            realm);
      } catch (IOException | RuntimeException e) {
        error = reason(e);
        LOG.warn(
            "Cannot remind the report admin of the scheduled report {} of the realm {} that it waits"
                + " for approval: {}",
            report.id(),
            realm,
            error);
      }
      runs.keepIfWaiting(realm, run.reminded(now.toEpochMilli(), error));
    }
  }

  private void check(String realm, SavedReport report, Map<String, Long> last, Instant now)
      throws InterruptedException {
    Schedule schedule = report.schedule();
    if (schedule == null || !schedule.makesReports()) {
      return;
    }
    // a schedule that was saved before the service noted since when counts from that save
    long since = report.scheduledSince() != null ? report.scheduledSince() : report.updatedAt();
    Long lastRun = last.get(report.id());
    long from = lastRun == null ? since : Math.max(since, lastRun + 1);
    Optional<Instant> due = schedule.lastMoment(Instant.ofEpochMilli(from), now);
    if (due.isPresent()) {
      // the moment is taken before the run is made, so that a run that fails is not made again
      last.put(report.id(), due.get().toEpochMilli());
      run(realm, report, due.get().toEpochMilli());
    }
  }

  /** Makes the run of the moment, and keeps it, whether it worked or not. */
  private void run(String realm, SavedReport report, long at) throws InterruptedException {
    Schedule schedule = report.schedule();
    String id = UUID.randomUUID().toString();
    ZonedDateTime moment = Instant.ofEpochMilli(at).atZone(ZoneId.of(schedule.timeZone()));
    if (schedule.aiText()) {
      waitForReview(realm, report, at, id, moment);
    } else {
      runs.keep(realm, make(realm, report, at, id, moment));
    }
    // a report template that was removed while it ran takes the run and its PDF with it
    if (reports.find(realm, report.id()).isEmpty()) {
      runs.deleteAll(realm, report.id());
      finished.deleteAll(realm, report.id());
    }
  }

  /**
   * Keeps the run of a report with AI text as one that waits for its text to be checked, with the
   * text that the AI wrote for it, then emails its report admin the link to check it, when email is
   * set up: the run is kept first, so that the link finds it however soon it is opened. An email
   * that fails is noted on the run.
   */
  private void waitForReview(
      String realm, SavedReport report, long at, String id, ZonedDateTime moment)
      throws InterruptedException {
    ReportText text = writeText(realm, report, moment);
    Run run = run(id, report, at, Run.State.WAITING, null, null, text);
    runs.keep(realm, run);
    if (mailer == null) {
      LOG.info(
          "The scheduled report {} of the realm {} for {} waits for its AI text to be checked; its"
              + " report admin is not emailed, as email is not set up",
          report.id(),
          realm,
          moment);
      return;
    }
    try {
      mailer.send(ReportEmail.review(report, at, realm, managerLink, text != null));
    } catch (IOException | RuntimeException e) {
      String error = reason(e);
      LOG.warn(
          "The scheduled report {} of the realm {} for {} waits for its AI text to be checked, but"
              + " its report admin cannot be emailed: {}",
          report.id(),
          realm,
          moment,
          error);
      runs.keep(realm, run.with(Run.State.WAITING, null, error, null));
      return;
    }
    LOG.info(
        "The scheduled report {} of the realm {} for {} waits for its AI text to be checked; its"
            + " report admin is emailed",
        report.id(),
        realm,
        moment);
  }

  /**
   * The text that the AI writes for the report of the moment, in the time zone of its schedule, as
   * the service user reads its data; null when it cannot be written now, as when its questions for
   * the AI are not answered or the AI is busy: the web interface then has it written when the link
   * in the email is opened.
   */
  private ReportText writeText(String realm, SavedReport report, ZonedDateTime moment)
      throws InterruptedException {
    TextRequest request =
        new TextRequest(
            report.name(),
            report.periodId(),
            moment.toInstant(),
            moment.getZone(),
            report.template(),
            Instructions.of(report.instructions()));
    try {
      return texts.write(serviceUser, realm, request);
    } catch (IOException | RuntimeException e) {
      LOG.warn(
          "Cannot have the AI write the text of the scheduled report {} of the realm {} for {}, so"
              + " it is written when its report admin opens it: {}",
          report.id(),
          realm,
          moment,
          reason(e));
      return null;
    }
  }

  /** Makes the PDF of the run and keeps it, then emails it when email is set up. */
  private Run make(String realm, SavedReport report, long at, String id, ZonedDateTime moment)
      throws InterruptedException {
    String finishedId = UUID.randomUUID().toString();
    byte[] pdf;
    try {
      pdf = makePdf(realm, report, at, id, finishedId, Map.of());
    } catch (IOException | RuntimeException e) {
      String error = reason(e);
      LOG.warn(
          "Cannot make the scheduled report {} of the realm {} for {}: {}",
          report.id(),
          realm,
          moment,
          error);
      return run(id, report, at, Run.State.FAILED, null, error, null);
    }
    return deliver(
        realm, report, run(id, report, at, Run.State.MADE, finishedId, null, null), pdf, moment);
  }

  /**
   * Emails the PDF of a run, which is kept, to the recipients of the schedule, when email is set up
   * and the report template was not removed while the PDF was made; gives the run as it is then.
   */
  private Run deliver(
      String realm, SavedReport report, Run made, byte[] pdf, ZonedDateTime moment) {
    if (mailer == null) {
      LOG.info(
          "Made the scheduled report {} of the realm {} for {}; it is not emailed, as email is not"
              + " set up",
          report.id(),
          realm,
          moment);
      return made;
    }
    // a report template that was removed while its PDF was made is not emailed any more
    if (reports.find(realm, report.id()).isEmpty()) {
      return made;
    }
    try {
      mailer.send(ReportEmail.of(report, made.at(), pdf));
    } catch (IOException | RuntimeException e) {
      String error = reason(e);
      LOG.warn(
          "Made the scheduled report {} of the realm {} for {}, but cannot email it: {}",
          report.id(),
          realm,
          moment,
          error);
      return made.with(Run.State.MADE, made.finishedId(), error, made.approvedBy());
    }
    LOG.info(
        "Made the scheduled report {} of the realm {} for {} and emailed it to {} recipient(s)",
        report.id(),
        realm,
        moment,
        report.schedule().recipients().size());
    return made.with(Run.State.SENT, made.finishedId(), null, made.approvedBy());
  }

  /** The run of the realm with the ID, in whatever state it is. */
  Optional<Run> find(String realm, String runId) {
    return runs.find(realm, runId);
  }

  /** The report template of the run, as it is saved now; empty when it was removed. */
  Optional<SavedReport> reportOf(String realm, Run run) {
    return reports.find(realm, run.reportId());
  }

  /**
   * Makes, keeps and emails the report of a run that waits for its AI text to be checked, with the
   * text that was checked: as a report without AI text is made ({@link #make}), of the report
   * template as it is saved, as of the moment of the run, with the blocks of text that were
   * approved. Until then nothing of the run is sent. One request at a time can send a run.
   *
   * @param text the approved blocks of text by their IDs, as the web interface names them ({@code
   *     pdfRequest} in js/model/exports.js); a block that was removed is not there
   * @param updatedAt when the report template was last saved as the page that checked the text read
   *     it, as the text is about the report as it was then
   * @param user the name of the user who approved the text
   * @return the run as it is then: sent, or made when its PDF was kept but not emailed
   * @throws ApiException 404 if the realm has no such run; 409 if the run does not wait (any more),
   *     is being sent, or its report template was saved again or has no schedule that is on; 400 if
   *     a block of text is not one of the report; as the PDF export when the PDF cannot be made,
   *     and the run then still waits
   */
  Run send(String realm, String runId, Map<String, String> text, long updatedAt, String user)
      throws IOException, InterruptedException {
    String key = realm + "/" + runId;
    if (!sending.add(key)) {
      throw new ApiException(409, "the report is being sent");
    }
    try {
      Run run = runs.find(realm, runId).orElseThrow(() -> new ApiException(404, "run not found"));
      if (run.state() != Run.State.WAITING) {
        throw new ApiException(409, "the report was made already");
      }
      SavedReport report =
          reports
              .find(realm, run.reportId())
              .orElseThrow(() -> new ApiException(404, "run not found"));
      if (report.updatedAt() != updatedAt) {
        throw new ApiException(409, "the report was saved again since its text was written");
      }
      Schedule schedule = report.schedule();
      if (schedule == null || !schedule.makesReports()) {
        throw new ApiException(409, "the schedule of the report is paused or removed");
      }
      requireBlocksOf(report.template(), text.keySet());
      ZonedDateTime moment = Instant.ofEpochMilli(run.at()).atZone(ZoneId.of(schedule.timeZone()));
      LOG.info(
          "{} approved the AI text of the scheduled report {} of the realm {} for {}",
          user,
          report.id(),
          realm,
          moment);
      String finishedId = UUID.randomUUID().toString();
      byte[] pdf = makePdf(realm, report, run.at(), runId, finishedId, text);
      Run made = run.with(Run.State.MADE, finishedId, null, user);
      Run sent = deliver(realm, report, made, pdf, moment);
      runs.keep(realm, sent);
      // a report template that was removed while its PDF was made takes the run and the PDF with it
      if (reports.find(realm, report.id()).isEmpty()) {
        runs.deleteAll(realm, report.id());
        finished.deleteAll(realm, report.id());
        throw new ApiException(404, "run not found");
      }
      return sent;
    } finally {
      sending.remove(key);
    }
  }

  /**
   * Refuses a block of text that the report does not have: the introduction, the findings, the
   * conclusion and a description of each of its widgets ({@code desc:} and the ID of the widget).
   */
  private static void requireBlocksOf(JsonNode template, Set<String> blocks) {
    Set<String> known = new HashSet<>(Set.of("introduction", "findings", "conclusion"));
    template.path("widgets").forEach(widget -> known.add("desc:" + widget.path("id").asText()));
    if (!known.containsAll(blocks)) {
      throw new ApiException(400, "invalid text");
    }
  }

  private static String reason(Exception e) {
    return e.getMessage() == null ? e.toString() : e.getMessage();
  }

  /** A new run of the report, with the text that the AI wrote for it as the report is saved. */
  private Run run(
      String id,
      SavedReport report,
      long at,
      Run.State state,
      String finishedId,
      String error,
      ReportText text) {
    return new Run(
        id,
        report.id(),
        at,
        report.periodId(),
        report.schedule().aiText(),
        state,
        clock.millis(),
        finishedId,
        error,
        null,
        text,
        text == null ? null : report.updatedAt(),
        null);
  }

  /**
   * Makes the PDF of the report as it is at the moment, with the blocks of text, as the service
   * user, and keeps it as the saved report of the ID, which the run made; gives the PDF.
   */
  private byte[] makePdf(
      String realm, SavedReport report, long at, String runId, String id, Map<String, String> text)
      throws IOException, InterruptedException {
    Schedule schedule = report.schedule();
    ObjectNode request =
        Json.object().put("name", report.name()).put("periodId", report.periodId()).put("asOf", at);
    request.set("template", report.template());
    ObjectNode blocks = request.putObject("text");
    text.forEach(blocks::put);
    Map<String, Set<String>> shows = ReportData.shownInPdf(serviceUser, realm, report.template());

    byte[] pdf =
        renderer.render(realm, schedule.width(), schedule.timeZone(), request, login.newToken());
    finished.keep(
        realm,
        report.id(),
        new FinishedReport(
            id, report.name(), report.periodId(), at, clock.millis(), null, runId, shows),
        pdf);
    return pdf;
  }
}
