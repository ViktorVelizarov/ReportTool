package com.example.reportservice.ai;

import com.fasterxml.jackson.databind.JsonNode;

/**
 * What the author tells the AI before it writes, as the web interface asks it (js/model/
 * instructions.js) and saves it with a report: what the report shows, what to look out for in its
 * results, and with two switches which figures the AI is given besides those that the widgets show.
 *
 * @param subject the answer to "What does this report show?", without the spaces around it
 * @param focus the answer to "What should the AI look out for?", without the spaces around it
 * @param beyondWidgets whether the AI also gets the figures that the widgets do not show
 * @param previousPeriod whether the AI also gets the figures of the time before, to compare with
 */
public record Instructions(
    String subject, String focus, boolean beyondWidgets, boolean previousPeriod) {

  /**
   * The instructions in a value as a report keeps them: an answer that is not text is not given,
   * and a switch is on unless it is off, as in a report that was saved before there were switches.
   */
  public static Instructions of(JsonNode value) {
    return new Instructions(
        answer(value, "subject"),
        answer(value, "focus"),
        on(value, "beyondWidgets"),
        on(value, "previousPeriod"));
  }

  /** Whether both questions are answered: the AI is not asked before. */
  public boolean complete() {
    return !subject.isEmpty() && !focus.isEmpty();
  }

  private static String answer(JsonNode value, String name) {
    JsonNode answer = value == null ? null : value.get(name);
    return answer != null && answer.isTextual() ? answer.asText().strip() : "";
  }

  private static boolean on(JsonNode value, String name) {
    JsonNode on = value == null ? null : value.get(name);
    return on == null || !on.isBoolean() || on.booleanValue();
  }
}
