package com.example.reportservice.report;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.example.reportservice.json.Json;
import com.example.reportservice.web.ApiException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.fasterxml.jackson.databind.node.TextNode;
import java.io.IOException;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.function.Consumer;
import org.junit.jupiter.api.Test;

class ScheduleTest {

  /** Every Monday at 08:00 in Amsterdam, from Monday 14 December 2026, as the dialog saves it. */
  private static final String SCHEDULE =
      """
      {"enabled":true,
       "event":{"start":1797231600000,"end":1797235200000,"recurrence":"FREQ=WEEKLY;BYDAY=MO"},
       "timeZone":"Europe/Amsterdam","width":1280,"aiText":true,"admin":"admin@example.com",
       "recipients":["ops@example.com","Anna.K@plant.example.org"],"subject":"{report}: {period}",
       "message":"Hello,\\n\\nattached is the {report}.\\n\\tReport Studio","formats":["pdf","csv"]}""";

  /** 08:00 on Monday 14 December 2026 in Amsterdam: the first time of the schedule. */
  private static final Instant MONDAY = Instant.parse("2026-12-14T07:00:00Z");

  private static ObjectNode schedule() throws IOException {
    return (ObjectNode) Json.read(SCHEDULE.getBytes(UTF_8));
  }

  private static ObjectNode schedule(Consumer<ObjectNode> change) throws IOException {
    ObjectNode schedule = schedule();
    change.accept(schedule);
    return schedule;
  }

  private static ObjectNode event(ObjectNode schedule) {
    return (ObjectNode) schedule.get("event");
  }

  /** The schedule with this first time and rule, or a single time when the rule is null. */
  private static Schedule starting(Instant start, String rule) throws IOException {
    return Schedule.of(
        schedule(
            s -> {
              ObjectNode event = event(s);
              event.put("start", start.toEpochMilli()).put("end", start.toEpochMilli() + 3_600_000);
              if (rule == null) {
                event.remove("recurrence");
              } else {
                event.put("recurrence", rule);
              }
            }));
  }

  /** The message that the schedule is refused with, which must be a 400. */
  private static String refusal(JsonNode schedule) {
    ApiException refused = assertThrows(ApiException.class, () -> Schedule.of(schedule));
    assertEquals(400, refused.status(), refused.getMessage());
    return refused.getMessage();
  }

  private static ArrayNode recipients(ObjectNode schedule, int count) {
    ArrayNode recipients = schedule.putArray("recipients");
    for (int i = 1; i <= count; i++) {
      recipients.add("reader" + i + "@example.com");
    }
    return recipients;
  }

  @Test
  void readsAScheduleAndLeavesOutWhatIsNotPartOfOne() throws Exception {
    Schedule read = Schedule.of(schedule());

    assertEquals(
        new Schedule(
            true,
            new Schedule.Event(1797231600000L, 1797235200000L, "FREQ=WEEKLY;BYDAY=MO"),
            "Europe/Amsterdam",
            1280,
            true,
            "admin@example.com",
            List.of("ops@example.com", "Anna.K@plant.example.org"),
            "{report}: {period}",
            "Hello,\n\nattached is the {report}.\n\tReport Studio"),
        read);
    JsonNode written = Json.read(Json.write(read));
    assertFalse(written.has("formats"), "a PDF is the only file, so the files are not kept");
    assertEquals(read, Schedule.of(written), "what is written is read back the same");
  }

  @Test
  void leavesOutTheRuleOfASingleTimeAsTheSchedulerDoes() throws Exception {
    for (ObjectNode once :
        List.of(
            schedule(s -> event(s).remove("recurrence")),
            schedule(s -> event(s).putNull("recurrence")))) {
      Schedule read = Schedule.of(once);

      assertEquals(new Schedule.Event(1797231600000L, 1797235200000L, null), read.event());
      assertFalse(Json.read(Json.write(read)).get("event").has("recurrence"));
    }
    assertEquals(
        1797231600000L,
        Schedule.of(schedule(s -> event(s).put("end", 1797231600000L))).event().end(),
        "an event may end when it starts");
  }

  @Test
  void asksForTheReportAdminOnlyWithAiText() throws Exception {
    ObjectNode withoutAi = schedule(s -> s.put("aiText", false).put("admin", ""));
    assertEquals("", Schedule.of(withoutAi).admin());
    withoutAi.remove("admin");
    assertEquals("", Schedule.of(withoutAi).admin(), "without AI text the admin may be left out");
    withoutAi.putNull("admin");
    assertEquals("", Schedule.of(withoutAi).admin());

    assertEquals(
        "invalid schedule: admin",
        refusal(schedule(s -> s.put("aiText", false))),
        "without AI text nobody checks a report, so an admin would be kept for nothing");
    for (String admin : List.of("", "admin@example", "admin example.com")) {
      assertEquals("invalid schedule: admin", refusal(schedule(s -> s.put("admin", admin))));
    }
    assertEquals("invalid schedule: admin", refusal(schedule(s -> s.remove("admin"))));
  }

  @Test
  void readsTheRulesOfTheSchedulerAndRefusesRulesThatRunMoreThanOnceADay() throws Exception {
    List<String> readable =
        List.of(
            "FREQ=DAILY",
            "FREQ=DAILY;COUNT=2",
            "FREQ=WEEKLY;INTERVAL=2;BYDAY=MO,WE",
            "FREQ=MONTHLY;BYMONTHDAY=15;UNTIL=20261231T230000",
            "FREQ=MONTHLY;BYDAY=2TU",
            "FREQ=YEARLY");
    for (String rule : readable) {
      assertEquals(
          rule, Schedule.of(schedule(s -> event(s).put("recurrence", rule))).event().recurrence());
    }
    List<String> refused =
        List.of(
            "",
            "BYDAY=MO",
            "FREQ=SOMETIMES",
            "FREQ=DAILY;FOO=1",
            "FREQ=DAILY;COUNT=x",
            "FREQ=DAILY;UNTIL=soon",
            "FREQ=WEEKLY;BYDAY=XX",
            "RRULE:FREQ=DAILY",
            "FREQ=HOURLY",
            "FREQ=MINUTELY",
            "FREQ=SECONDLY",
            "FREQ=DAILY;BYHOUR=8,17",
            "FREQ=DAILY;BYMINUTE=0,30",
            "FREQ=DAILY;BYSECOND=0,30",
            "FREQ=DAILY;" + "INTERVAL=1;".repeat(50));
    for (String rule : refused) {
      assertEquals(
          "invalid schedule: event.recurrence",
          refusal(schedule(s -> event(s).put("recurrence", rule))),
          rule);
    }
    assertEquals(
        "invalid schedule: event.recurrence",
        refusal(schedule(s -> event(s).put("recurrence", 7))));
  }

  @Test
  void refusesWhatIsNotASchedule() throws Exception {
    assertEquals("invalid schedule", refusal(null));
    assertEquals("invalid schedule", refusal(new TextNode("daily")));
    assertEquals("invalid schedule", refusal(Json.object().arrayNode()));

    List<String> properties = List.of("enabled", "aiText", "event", "timeZone", "width");
    for (String property : properties) {
      assertEquals("invalid schedule: " + property, refusal(schedule(s -> s.remove(property))));
      assertEquals("invalid schedule: " + property, refusal(schedule(s -> s.put(property, "x"))));
    }
    assertEquals("invalid schedule: enabled", refusal(schedule(s -> s.put("enabled", 1))));

    assertEquals("invalid schedule: event.start", refusal(schedule(s -> event(s).remove("start"))));
    assertEquals("invalid schedule: event.start", refusal(schedule(s -> event(s).put("start", 0))));
    assertEquals(
        "invalid schedule: event.start", refusal(schedule(s -> event(s).put("start", 1.5))));
    assertEquals("invalid schedule: event.end", refusal(schedule(s -> event(s).put("end", "x"))));
    assertEquals(
        "invalid schedule: event.end",
        refusal(schedule(s -> event(s).put("end", 1797231599999L))),
        "an event does not end before it starts");
  }

  @Test
  void takesATimeZoneThatABrowserKnowsAndAWidthThatAPdfCanHave() throws Exception {
    assertEquals("UTC", Schedule.of(schedule(s -> s.put("timeZone", "UTC"))).timeZone());
    for (String zone : List.of("", "Mars/Olympus", "Europe/Amsterdam/North", "+01:00", "UTC+1")) {
      assertEquals("invalid schedule: timeZone", refusal(schedule(s -> s.put("timeZone", zone))));
    }

    assertEquals(524, Schedule.of(schedule(s -> s.put("width", 524))).width());
    assertEquals(4000, Schedule.of(schedule(s -> s.put("width", 4000))).width());
    assertEquals("invalid schedule: width", refusal(schedule(s -> s.putNull("width"))));
    assertEquals("invalid schedule: width", refusal(schedule(s -> s.put("width", 523))));
    assertEquals("invalid schedule: width", refusal(schedule(s -> s.put("width", 4001))));
    assertEquals("invalid schedule: width", refusal(schedule(s -> s.put("width", 1280.5))));
  }

  @Test
  void refusesAnEmailThatCouldNotBeSent() throws Exception {
    assertEquals(
        Schedule.MAX_RECIPIENTS,
        Schedule.of(schedule(s -> recipients(s, Schedule.MAX_RECIPIENTS))).recipients().size());
    String longest = "x".repeat(Schedule.MAX_SUBJECT_LENGTH);
    assertEquals(longest, Schedule.of(schedule(s -> s.put("subject", longest))).subject());
    assertEquals("", Schedule.of(schedule(s -> s.put("message", ""))).message());

    List<Consumer<ObjectNode>> badRecipients =
        List.of(
            s -> s.remove("recipients"),
            s -> s.put("recipients", "ops@example.com"),
            s -> recipients(s, 0),
            s -> recipients(s, Schedule.MAX_RECIPIENTS + 1),
            s -> recipients(s, 1).add("READER1@example.com"),
            s -> recipients(s, 1).add("anna@example"),
            s -> recipients(s, 1).add("anna k@example.com"),
            s -> recipients(s, 1).add("anna\u00a0k@example.com"),
            s -> recipients(s, 1).add("anna\u0007@example.com"),
            s -> recipients(s, 1).add("x".repeat(243) + "@example.com"),
            s -> recipients(s, 1).add(5));
    for (Consumer<ObjectNode> change : badRecipients) {
      assertEquals("invalid schedule: recipients", refusal(schedule(change)));
    }

    for (String subject :
        List.of("", "   ", longest + "x", "Weekly\r\nBcc: everyone@example.com", "Tab\there")) {
      assertEquals("invalid schedule: subject", refusal(schedule(s -> s.put("subject", subject))));
    }
    assertEquals("invalid schedule: subject", refusal(schedule(s -> s.remove("subject"))));

    for (String message : List.of("x".repeat(Schedule.MAX_MESSAGE_LENGTH + 1), "Bell \u0007")) {
      assertEquals("invalid schedule: message", refusal(schedule(s -> s.put("message", message))));
    }
    assertEquals("invalid schedule: message", refusal(schedule(s -> s.remove("message"))));
  }

  @Test
  void makesTheLastMomentOfATimeFrameOnTheWallClockOfItsTimeZone() throws Exception {
    Schedule weekly = Schedule.of(schedule());

    assertEquals(Optional.of(MONDAY), weekly.lastMoment(MONDAY, MONDAY), "both ends count");
    assertEquals(
        Optional.empty(),
        weekly.lastMoment(MONDAY.plusMillis(1), Instant.parse("2026-12-21T06:59:59Z")),
        "none between two Mondays");
    assertEquals(
        Optional.of(Instant.parse("2026-12-28T07:00:00Z")),
        weekly.lastMoment(MONDAY, Instant.parse("2027-01-03T00:00:00Z")),
        "the last of three");
    assertEquals(
        Optional.of(Instant.parse("2027-03-29T06:00:00Z")),
        weekly.lastMoment(
            Instant.parse("2027-03-28T00:00:00Z"), Instant.parse("2027-04-01T00:00:00Z")),
        "still 08:00 in Amsterdam once summer time has started");
    assertEquals(Optional.empty(), weekly.lastMoment(MONDAY, MONDAY.minusMillis(1)));
  }

  @Test
  void countsAsTheDialogFromAFirstTimeThatIsNotOnADayOfTheRule() throws Exception {
    // Saturday 12 December 2026 at 08:00 in Amsterdam, with a rule for two Mondays
    Instant saturday = Instant.parse("2026-12-12T07:00:00Z");
    Schedule twice = starting(saturday, "FREQ=WEEKLY;BYDAY=MO;COUNT=2");

    assertEquals(Optional.empty(), twice.lastMoment(saturday, MONDAY.minusMillis(1)));
    assertEquals(Optional.of(MONDAY), twice.lastMoment(saturday, MONDAY));
    assertEquals(
        Optional.of(Instant.parse("2026-12-21T07:00:00Z")),
        twice.lastMoment(saturday, Instant.parse("2027-06-01T00:00:00Z")),
        "two Mondays and no more");
  }

  @Test
  void endsWhereTheSchedulerSaysAsTheDialogReadsIt() throws Exception {
    // the scheduler writes the end as the time in UTC without the Z: Wednesday at 08:00 there
    Instant wednesday = Instant.parse("2026-12-16T07:00:00Z");
    Instant later = Instant.parse("2027-01-01T00:00:00Z");

    for (String rule :
        List.of("FREQ=DAILY;UNTIL=20261216T070000", "FREQ=DAILY;UNTIL=20261216T070000Z")) {
      assertEquals(Optional.of(wednesday), starting(MONDAY, rule).lastMoment(MONDAY, later), rule);
    }
    assertEquals(
        Optional.of(Instant.parse("2026-12-15T07:00:00Z")),
        starting(MONDAY, "FREQ=DAILY;UNTIL=20261216T065959").lastMoment(MONDAY, later),
        "a second before Wednesday's time");
  }

  @Test
  void makesASingleTimeInATimeFrameThatHasIt() throws Exception {
    Schedule once = starting(MONDAY, null);

    assertEquals(Optional.of(MONDAY), once.lastMoment(MONDAY, MONDAY));
    assertEquals(Optional.of(MONDAY), once.lastMoment(Instant.EPOCH, Instant.MAX));
    assertEquals(Optional.empty(), once.lastMoment(MONDAY.plusMillis(1), Instant.MAX));
    assertEquals(Optional.empty(), once.lastMoment(Instant.EPOCH, MONDAY.minusMillis(1)));
  }

  @Test
  void makesItsReportsAtTheSameMomentsWhenItIsOnWithTheSameEventInTheSameTimeZone()
      throws Exception {
    Schedule weekly = Schedule.of(schedule());
    Schedule paused = Schedule.of(schedule(s -> s.put("enabled", false)));

    assertTrue(weekly.sameMomentsAs(Schedule.of(schedule())));
    assertTrue(
        weekly.sameMomentsAs(Schedule.of(schedule(s -> recipients(s, 3).add("ops@example.com")))),
        "to whom it is sent does not count");
    assertFalse(weekly.sameMomentsAs(null), "a new schedule");
    assertFalse(weekly.sameMomentsAs(paused), "switched on");
    assertFalse(paused.sameMomentsAs(paused), "a paused schedule has no moments");
    assertFalse(
        weekly.sameMomentsAs(Schedule.of(schedule(s -> s.put("timeZone", "Europe/London")))));
    assertFalse(
        weekly.sameMomentsAs(
            Schedule.of(schedule(s -> event(s).put("recurrence", "FREQ=WEEKLY;BYDAY=TU")))));
    assertFalse(weekly.sameMomentsAs(starting(MONDAY.plusSeconds(60), "FREQ=WEEKLY;BYDAY=MO")));
  }

  @Test
  void makesReportsWhenItIsOnUnlessItWasKeptBeforeSchedulesRan() throws Exception {
    // version 0.2.0 kept the schedule as the dialog sent it then: with files, without a time zone
    JsonNode kept =
        Json.read(
            """
            {"enabled":true,
             "event":{"start":1797231600000,"end":1797235200000,"recurrence":"FREQ=WEEKLY;BYDAY=MO"},
             "recipients":["ops@example.com"],"subject":"{report}","message":"","formats":["pdf"]}"""
                .getBytes(UTF_8));

    assertTrue(Schedule.of(schedule()).makesReports());
    assertFalse(Schedule.of(schedule(s -> s.put("enabled", false))).makesReports(), "paused");
    assertFalse(
        Json.convert(kept, new TypeReference<Schedule>() {}).makesReports(),
        "read from the file of its report template");
  }
}
