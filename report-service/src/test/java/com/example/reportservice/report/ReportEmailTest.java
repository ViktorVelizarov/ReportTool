package com.example.reportservice.report;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.example.reportservice.json.Json;
import com.example.reportservice.mail.Email;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * The emails of a scheduled report: that of its PDF, as the web interface has its text and the name
 * of its PDF, and those that ask its report admin to check its AI text and remind them of it.
 */
class ReportEmailTest {

  /** The moment of the tests of the web interface. */
  private static final Instant NOW = Instant.parse("2026-10-04T15:30:00Z");

  private static final Map<String, String> VALUES =
      Map.of("report", "Weekly grid report", "period", "28 Sept \u2013 4 Oct 2026");

  /** Where Report Studio opens in the manager for a user who logs in to the realm. */
  private static final Function<String, String> LINK =
      realm -> "https://example.com/manager/?realm=" + realm + "#/services/report-service";

  @TempDir Path folder;

  /** The report template "Weekly" of the last 7 days, with AI text, for two recipients. */
  private SavedReport weekly() throws Exception {
    ObjectNode body =
        (ObjectNode)
            Json.read(
                """
                {"name":"Weekly","periodId":"last7","template":{"widgets":[]},"schedule":{
                 "enabled":true,"event":{"start":1797231600000,"end":1797235200000},
                 "timeZone":"Europe/Amsterdam","width":1100,"aiText":true,
                 "admin":"admin@example.com","recipients":["ops@example.com","anna@example.com"],
                 "subject":"{report}","message":""}}"""
                    .getBytes(UTF_8));
    ReportStore store = new ReportStore(folder, Clock.fixed(NOW, ZoneOffset.UTC));
    return store.find("smartcity", store.create("smartcity", ReportDraft.of(body)).id()).get();
  }

  @Test
  void asksTheReportAdminToCheckTheTextInReportStudioInTheManager() throws Exception {
    Email email = ReportEmail.review(weekly(), NOW.toEpochMilli(), "smartcity", LINK, false);

    assertEquals(List.of("admin@example.com"), email.to());
    assertEquals(
        "Check \u201cWeekly\u201d for 27 Sept \u2013 4 Oct 2026 before it is sent",
        email.subject());
    assertEquals(
        """
        Hello,

        the scheduled report \u201cWeekly\u201d for 27 Sept \u2013 4 Oct 2026 is ready to be \
        checked. The AI writes its text when you open it: approve, edit or remove each block of \
        text, then choose Approve and send to send the report to its 2 recipients. Nothing is \
        sent before that.

        Open Report Studio in the manager, whose toolbar lists the reports that wait:
        https://example.com/manager/?realm=smartcity#/services/report-service

        As a super user of the master realm, open the manager here instead and choose the realm \
        smartcity:
        https://example.com/manager/?realm=master#/services/report-service

        This email was sent automatically by Report Studio.""",
        email.text());
    assertEquals(List.of(), email.attachments(), "no PDF before the text is checked");
  }

  @Test
  void saysThatTheTextIsReadyWhenTheAiWroteItAsTheRunWasMade() throws Exception {
    Email email = ReportEmail.review(weekly(), NOW.toEpochMilli(), "smartcity", LINK, true);

    assertTrue(
        email
            .text()
            .contains(
                " is ready to be checked. The AI wrote its text: approve, edit or remove each"
                    + " block of text, then choose Approve and send to send the report to its 2"
                    + " recipients. Nothing is sent before that.\n"),
        email.text());
  }

  @Test
  void hasOneLinkForAReportOfTheMasterRealm() throws Exception {
    Email email = ReportEmail.review(weekly(), NOW.toEpochMilli(), "master", LINK, true);

    assertTrue(
        email
            .text()
            .endsWith(
                "\nhttps://example.com/manager/?realm=master#/services/report-service\n\n"
                    + "This email was sent automatically by Report Studio."),
        email.text());
    assertFalse(email.text().contains("super user"), email.text());
  }

  @Test
  void remindsTheReportAdminSinceWhenTheReportWaits() throws Exception {
    SavedReport report = weekly();
    Run run =
        new Run(
            "8a1f6c84-1d7e-4a41-9bd3-3f0a6ad3c9a2",
            report.id(),
            NOW.toEpochMilli(),
            "last7",
            true,
            Run.State.WAITING,
            NOW.toEpochMilli(),
            null,
            null,
            null,
            null,
            null,
            null);

    Email email = ReportEmail.reminder(report, run, "smartcity", LINK);

    assertEquals(List.of("admin@example.com"), email.to());
    assertEquals(
        "Reminder: check \u201cWeekly\u201d for 27 Sept \u2013 4 Oct 2026 before it is sent",
        email.subject());
    assertEquals(
        """
        Hello,

        the scheduled report \u201cWeekly\u201d for 27 Sept \u2013 4 Oct 2026 has waited since 4 \
        Oct 2026 for its text to be checked, and nothing is sent to its 2 recipients until then: \
        approve, edit or remove each block of text, then choose Approve and send.

        Open Report Studio in the manager, whose toolbar lists the reports that wait:
        https://example.com/manager/?realm=smartcity#/services/report-service

        As a super user of the master realm, open the manager here instead and choose the realm \
        smartcity:
        https://example.com/manager/?realm=master#/services/report-service

        This email was sent automatically by Report Studio, once a day until the report is sent.""",
        email.text());
    assertEquals(List.of(), email.attachments());
  }

  @Test
  void fillsInThePlaceholdersThatHaveAValueAndLeavesTheOthers() {
    assertEquals(
        "Weekly grid report: 28 Sept \u2013 4 Oct 2026",
        ReportEmail.fill("{report}: {period}", VALUES));
    assertEquals(
        "{date} {other} { report } {report",
        ReportEmail.fill("{date} {other} { report } {report", VALUES));
  }

  @Test
  void fillsInAValueAsItIs() {
    assertEquals(
        "Costs $1 \\ more", ReportEmail.fill("{report}", Map.of("report", "Costs $1 \\ more")));
  }

  @Test
  void namesThePdfAsTheExportOfTheWebInterface() {
    assertEquals(
        "weekly-grid-report_2026-10-04.pdf", ReportEmail.fileName("Weekly grid report", NOW));
    assertEquals("report_2026-10-04.pdf", ReportEmail.fileName("  ", NOW));
    assertEquals(
        "cafe-q3-netherlands_2026-10-04.pdf",
        ReportEmail.fileName("Caf\u00e9 \u2013 Q3 / \"Netherlands\"!", NOW));
    assertEquals(
        "weekly_2026-10-04.pdf",
        ReportEmail.fileName("Weekly", Instant.parse("2026-10-04T23:30:00Z")),
        "the date in UTC, as the web interface names it");
  }
}
