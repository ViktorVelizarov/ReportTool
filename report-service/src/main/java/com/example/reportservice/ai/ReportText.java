package com.example.reportservice.ai;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * The text that the AI wrote for a report, as the web interface shows it for the author to check:
 * each widget has its description under its ID.
 *
 * @param introduction what the report is about
 * @param findings what stands out in the figures
 * @param descriptions a description of each widget by the ID of the widget, in the order of the
 *     report
 * @param conclusion what follows from the findings
 */
public record ReportText(
    String introduction, String findings, Map<String, String> descriptions, String conclusion) {

  /**
   * The text of the answer of the model, which describes the widgets in the order of the prompt.
   *
   * @param widgetIds the IDs of the widgets in the order of the prompt
   */
  static ReportText of(TextAnswer answer, List<String> widgetIds) {
    Map<String, String> descriptions = new LinkedHashMap<>();
    for (int index = 0; index < widgetIds.size(); index++) {
      descriptions.put(widgetIds.get(index), answer.descriptions().get(index));
    }
    return new ReportText(
        answer.introduction(),
        answer.findings(),
        Collections.unmodifiableMap(descriptions),
        answer.conclusion());
  }
}
