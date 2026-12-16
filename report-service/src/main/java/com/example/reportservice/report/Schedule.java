package com.example.reportservice.report;

import com.example.reportservice.export.PdfEndpoints;
import com.example.reportservice.web.ApiException;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.databind.JsonNode;
import java.time.DateTimeException;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.time.temporal.Temporal;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;
import net.fortuna.ical4j.model.Recur;
import net.fortuna.ical4j.transform.recurrence.Frequency;

/**
 * The schedule of a report template: when the report is made by itself, how it is laid out, whether
 * the AI writes its text, and who gets it by email. The web interface makes it in its Schedule
 * dialog. The service checks it whenever a report is saved, because the service is what runs it
 * ({@link ScheduledReports}).
 *
 * <p>The moments of a schedule are counted as the dialog counts them: on the wall clock of its time
 * zone, so a report of Monday 08:00 is made at 08:00 also after summer time starts, and a first
 * time that is not on a day of the rule is not a moment of it.
 *
 * @param enabled whether reports are made; false while the author has paused the schedule
 * @param event when the report is made, as OpenRemote's scheduler edits it
 * @param timeZone the time zone that the times of the event are counted in, and the report is made
 *     in, such as {@code Europe/Amsterdam}: that of the browser in which the schedule was saved
 * @param width the width in pixels that the report is laid out in: that of Preview when the
 *     schedule was saved
 * @param aiText whether the AI writes the text of each report, which the report admin checks before
 *     the report is sent
 * @param admin the email address of the report admin with AI text; empty without
 * @param recipients the email addresses that every report is sent to
 * @param subject the subject of the email, in which placeholders such as {@code {report}} are
 *     filled in
 * @param message the text of the email, with the same placeholders; it may be empty
 */
record Schedule(
    boolean enabled,
    Event event,
    String timeZone,
    int width,
    boolean aiText,
    String admin,
    List<String> recipients,
    String subject,
    String message) {

  /**
   * When the report is made: a calendar event of OpenRemote ({@code CalendarEvent}).
   *
   * @param start the first time the report is made, Unix milliseconds
   * @param end the end of that time, which a report does not need, Unix milliseconds
   * @param recurrence the rule that repeats the event (RFC 5545), such as {@code
   *     FREQ=WEEKLY;BYDAY=MO}; null for a single time, and then left out of the JSON, as the
   *     scheduler leaves it out
   */
  @JsonInclude(JsonInclude.Include.NON_NULL)
  record Event(long start, long end, String recurrence) {}

  /** The most recipients of a schedule. */
  static final int MAX_RECIPIENTS = 50;

  /** The longest subject; the field of the dialog has the same limit. */
  static final int MAX_SUBJECT_LENGTH = 150;

  /** The longest message; the field of the dialog has the same limit. */
  static final int MAX_MESSAGE_LENGTH = 1000;

  /** The longest rule that is read; the scheduler's rules are far shorter. */
  private static final int MAX_RULE_LENGTH = 500;

  /** The longest email address that mail servers take (RFC 5321). */
  private static final int MAX_ADDRESS_LENGTH = 254;

  /** A name, an @ and a domain with a dot: the check of the dialog. */
  private static final Pattern ADDRESS =
      Pattern.compile("[^\\s@]+@[^\\s@]+\\.[^\\s@]+", Pattern.UNICODE_CHARACTER_CLASS);

  /**
   * A report is made at most once a day: the dialog offers no more often, and leaves out the parts
   * of a rule that would (BYHOUR, BYMINUTE and BYSECOND).
   */
  private static final Set<Frequency> FREQUENCIES =
      EnumSet.of(Frequency.DAILY, Frequency.WEEKLY, Frequency.MONTHLY, Frequency.YEARLY);

  /**
   * The schedule in the JSON, checked. Properties that are not part of a schedule are left out. A
   * schedule that has ended is not refused, so that a report with one can still be saved.
   *
   * @throws ApiException 400 if the JSON is not a schedule; the message names the property
   */
  static Schedule of(JsonNode node) {
    if (node == null || !node.isObject()) {
      throw new ApiException(400, "invalid schedule");
    }
    boolean aiText = bool(node, "aiText");
    return new Schedule(
        bool(node, "enabled"),
        event(node.get("event")),
        timeZone(node.get("timeZone")),
        width(node.get("width")),
        aiText,
        admin(node.get("admin"), aiText),
        recipients(node.get("recipients")),
        subject(node.get("subject")),
        message(node.get("message")));
  }

  /**
   * Whether the service makes the reports of the schedule: it is on, and has the time zone that its
   * reports are made in. A schedule that version 0.2.0 kept, when schedules did not run yet, has
   * none: it makes no report until it is saved again in the dialog.
   */
  boolean makesReports() {
    return enabled && timeZone != null;
  }

  /**
   * The last moment from {@code from} up to {@code to}, both included, at which the schedule makes
   * a report, if there is one. Whether the schedule makes reports is not asked.
   */
  Optional<Instant> lastMoment(Instant from, Instant to) {
    Instant start = Instant.ofEpochMilli(event.start());
    if (event.recurrence() == null) {
      return start.isBefore(from) || start.isAfter(to) ? Optional.empty() : Optional.of(start);
    }
    if (from.isAfter(to)) {
      return Optional.empty();
    }
    ZoneId zone = ZoneId.of(timeZone);
    return rule(zone).getDates(start.atZone(zone), from.atZone(zone), to.atZone(zone)).stream()
        .map(Instant::from)
        .max(Comparator.naturalOrder());
  }

  /**
   * The rule of the event, which ends when the scheduler says: it writes UNTIL as the time in UTC
   * without the Z, and the dialog reads it so, while ical4j would read it as a time of the time
   * zone.
   */
  private Recur<Temporal> rule(ZoneId zone) {
    Recur<Temporal> rule = new Recur<>(event.recurrence());
    Temporal until = rule.getUntil();
    if (until == null) {
      return rule;
    }
    Instant end =
        switch (until) {
          case LocalDateTime time -> time.toInstant(ZoneOffset.UTC);
          case LocalDate date -> date.atStartOfDay(ZoneOffset.UTC).toInstant();
          default -> Instant.from(until);
        };
    return new Recur.Builder<>(rule).until(ZonedDateTime.ofInstant(end, zone)).build();
  }

  /**
   * Whether the schedule makes its reports at the moments that the other one makes them at: both
   * are on, with the same event in the same time zone. What is sent, and to whom, does not count.
   */
  boolean sameMomentsAs(Schedule other) {
    return other != null
        && enabled
        && other.enabled
        && event.equals(other.event)
        && timeZone.equals(other.timeZone);
  }

  private static ApiException invalid(String property) {
    return new ApiException(400, "invalid schedule: " + property);
  }

  private static boolean bool(JsonNode node, String property) {
    JsonNode value = node.get(property);
    if (value == null || !value.isBoolean()) {
      throw invalid(property);
    }
    return value.asBoolean();
  }

  private static Event event(JsonNode node) {
    if (node == null || !node.isObject()) {
      throw invalid("event");
    }
    long start = millis(node.get("start"), "event.start");
    long end = millis(node.get("end"), "event.end");
    if (end < start) {
      throw invalid("event.end");
    }
    JsonNode rule = node.get("recurrence");
    return new Event(start, end, rule == null || rule.isNull() ? null : recurrence(rule));
  }

  private static long millis(JsonNode node, String property) {
    if (node == null
        || !node.isIntegralNumber()
        || !node.canConvertToLong()
        || node.asLong() <= 0) {
      throw invalid(property);
    }
    return node.asLong();
  }

  /** The rule as it was sent, if ical4j can read it and it makes a report at most once a day. */
  private static String recurrence(JsonNode node) {
    if (!node.isTextual() || node.asText().length() > MAX_RULE_LENGTH) {
      throw invalid("event.recurrence");
    }
    Recur<Temporal> recur;
    try {
      recur = new Recur<>(node.asText());
    } catch (IllegalArgumentException | DateTimeException e) {
      throw invalid("event.recurrence");
    }
    if (!FREQUENCIES.contains(recur.getFrequency())
        || !recur.getHourList().isEmpty()
        || !recur.getMinuteList().isEmpty()
        || !recur.getSecondList().isEmpty()) {
      throw invalid("event.recurrence");
    }
    return node.asText();
  }

  /** The time zone of a PDF, which is what the report is made as: required here. */
  private static String timeZone(JsonNode node) {
    if (node == null || node.isNull()) {
      throw invalid("timeZone");
    }
    try {
      return PdfEndpoints.timeZoneOf(node);
    } catch (ApiException e) {
      throw invalid("timeZone");
    }
  }

  /** The width of a PDF, which is what the report is made as: required here. */
  private static int width(JsonNode node) {
    if (node == null || node.isNull()) {
      throw invalid("width");
    }
    try {
      return PdfEndpoints.widthOf(node);
    } catch (ApiException e) {
      throw invalid("width");
    }
  }

  /** An address with AI text; without, the admin is empty, and may be left out. */
  private static String admin(JsonNode node, boolean aiText) {
    if (!aiText && (node == null || node.isNull())) {
      return "";
    }
    if (node == null || !node.isTextual()) {
      throw invalid("admin");
    }
    String admin = node.asText();
    if (aiText ? !isAddress(admin) : !admin.isEmpty()) {
      throw invalid("admin");
    }
    return admin;
  }

  /** One address or more, each once: the case of the letters does not count. */
  private static List<String> recipients(JsonNode node) {
    if (node == null || !node.isArray() || node.isEmpty() || node.size() > MAX_RECIPIENTS) {
      throw invalid("recipients");
    }
    List<String> recipients = new ArrayList<>();
    Set<String> seen = new HashSet<>();
    for (JsonNode recipient : node) {
      if (!recipient.isTextual()
          || !isAddress(recipient.asText())
          || !seen.add(recipient.asText().toLowerCase(Locale.ROOT))) {
        throw invalid("recipients");
      }
      recipients.add(recipient.asText());
    }
    return List.copyOf(recipients);
  }

  /** One line: a line break in the subject of an email would start a header of its own. */
  private static String subject(JsonNode node) {
    if (node == null || !node.isTextual()) {
      throw invalid("subject");
    }
    String subject = node.asText();
    if (subject.isBlank()
        || subject.length() > MAX_SUBJECT_LENGTH
        || subject.chars().anyMatch(Character::isISOControl)) {
      throw invalid("subject");
    }
    return subject;
  }

  private static String message(JsonNode node) {
    if (node == null || !node.isTextual()) {
      throw invalid("message");
    }
    String message = node.asText();
    if (message.length() > MAX_MESSAGE_LENGTH
        || message
            .chars()
            .anyMatch(c -> Character.isISOControl(c) && c != '\n' && c != '\r' && c != '\t')) {
      throw invalid("message");
    }
    return message;
  }

  private static boolean isAddress(String text) {
    return text.length() <= MAX_ADDRESS_LENGTH
        && text.chars().noneMatch(Character::isISOControl)
        && ADDRESS.matcher(text).matches();
  }
}
