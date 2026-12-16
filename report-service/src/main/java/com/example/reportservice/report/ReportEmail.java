package com.example.reportservice.report;

import com.example.reportservice.figures.TimeFrame;
import com.example.reportservice.mail.Email;
import java.text.Normalizer;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.Function;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The emails of the schedule of a report. The PDF goes to all its recipients, with its subject and
 * message, in which the placeholders are filled in as the Schedule dialog fills them ({@code
 * fillPlaceholders} in js/model/schedule.js), and under the name that the web interface gives it
 * ({@code exportFileName} in js/model/exports.js). A report with AI text first goes to its report
 * admin, as a request to check its text in Report Studio in the manager, and a reminder each day
 * after that while it waits.
 */
final class ReportEmail {

  private static final Pattern PLACEHOLDER = Pattern.compile("\\{(\\w+)\\}");
  private static final String MASTER_REALM = "master";

  private ReportEmail() {}

  /** The email of the PDF of the report that its schedule made for the moment. */
  static Email of(SavedReport report, long at, byte[] pdf) {
    Schedule schedule = report.schedule();
    Instant moment = Instant.ofEpochMilli(at);
    ZoneId zone = ZoneId.of(schedule.timeZone());
    Map<String, String> values =
        Map.of(
            "report", report.name(),
            "period", TimeFrame.days(report.periodId(), moment, zone),
            "date", TimeFrame.date(moment, zone));
    return new Email(
        schedule.recipients(),
        fill(schedule.subject(), values),
        fill(schedule.message(), values),
        List.of(new Email.Attachment(fileName(report.name(), moment), "application/pdf", pdf)));
  }

  /**
   * The email to the report admin of a report with AI text, whose run waits for the text to be
   * checked: with the text that the AI wrote for it, or, when the AI could not write it with the
   * run, the AI writes it when the report is opened. It links to Report Studio in the manager,
   * whose toolbar lists the reports that wait for approval.
   *
   * @param managerLink the address that opens Report Studio in the manager for a user who logs in
   *     to the realm with that name
   * @param written whether the AI wrote the text with the run
   */
  static Email review(
      SavedReport report,
      long at,
      String realm,
      Function<String, String> managerLink,
      boolean written) {
    String title = title(report, at);
    String text =
        String.join(
            "\n",
            "Hello,",
            "",
            "the scheduled report "
                + title
                + " is ready to be checked. "
                + (written ? "The AI wrote its text" : "The AI writes its text when you open it")
                + ": approve, edit or remove each block of text, then choose Approve and send to"
                + " send the report to "
                + recipients(report)
                + ". Nothing is sent before that.",
            "",
            links(realm, managerLink),
            "",
            "This email was sent automatically by Report Studio.");
    return new Email(
        List.of(report.schedule().admin()),
        "Check " + title + " before it is sent",
        text,
        List.of());
  }

  /**
   * The email that reminds the report admin of a report with AI text that its run still waits for
   * the text to be checked, since the day that the run was made.
   *
   * @param managerLink as for {@link #review}
   */
  static Email reminder(
      SavedReport report, Run run, String realm, Function<String, String> managerLink) {
    String title = title(report, run.at());
    String since =
        TimeFrame.date(
            Instant.ofEpochMilli(run.createdAt()), ZoneId.of(report.schedule().timeZone()));
    String text =
        String.join(
            "\n",
            "Hello,",
            "",
            "the scheduled report "
                + title
                + " has waited since "
                + since
                + " for its text to be checked, and nothing is sent to "
                + recipients(report)
                + " until then: approve, edit or remove each block of text, then choose Approve"
                + " and send.",
            "",
            links(realm, managerLink),
            "",
            "This email was sent automatically by Report Studio, once a day until the report is"
                + " sent.");
    return new Email(
        List.of(report.schedule().admin()),
        "Reminder: check " + title + " before it is sent",
        text,
        List.of());
  }

  /** The name of the report and the days that its run is about, such as "Weekly" for 7 Dec ... */
  private static String title(SavedReport report, long at) {
    String days =
        TimeFrame.days(
            report.periodId(), Instant.ofEpochMilli(at), ZoneId.of(report.schedule().timeZone()));
    return "\u201c" + report.name() + "\u201d for " + days;
  }

  private static String recipients(SavedReport report) {
    int count = report.schedule().recipients().size();
    return count == 1 ? "its recipient" : "its " + count + " recipients";
  }

  /**
   * Where the report is checked: Report Studio in the manager, which a user of the realm logs in to
   * with the first link; a super user logs in to the master realm instead and chooses the realm
   * there, as the manager opens a global service for the realm that they choose.
   */
  private static String links(String realm, Function<String, String> managerLink) {
    String check =
        String.join(
            "\n",
            "Open Report Studio in the manager, whose toolbar lists the reports that wait:",
            managerLink.apply(realm));
    if (realm.equals(MASTER_REALM)) {
      return check;
    }
    return String.join(
        "\n",
        check,
        "",
        "As a super user of the master realm, open the manager here instead and choose the realm "
            + realm
            + ":",
        managerLink.apply(MASTER_REALM));
  }

  /** The text with each placeholder that has a value filled in; any other is left as it is. */
  static String fill(String text, Map<String, String> values) {
    return PLACEHOLDER
        .matcher(text)
        .replaceAll(
            placeholder ->
                Matcher.quoteReplacement(
                    values.getOrDefault(placeholder.group(1), placeholder.group())));
  }

  /**
   * The name of the PDF, such as {@code weekly-grid-report_2026-10-04.pdf}: the name of the report
   * without accents or anything that is not safe in a file name, and the date of the moment in UTC.
   */
  static String fileName(String name, Instant asOf) {
    String slug =
        Normalizer.normalize(name, Normalizer.Form.NFKD)
            .replaceAll("[\\u0300-\\u036f]", "")
            .toLowerCase(Locale.ROOT)
            .replaceAll("[^a-z0-9]+", "-")
            .replaceAll("^-+|-+$", "");
    return (slug.isEmpty() ? "report" : slug)
        + "_"
        + LocalDate.ofInstant(asOf, ZoneOffset.UTC)
        + ".pdf";
  }
}
