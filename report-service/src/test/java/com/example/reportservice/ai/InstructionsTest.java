package com.example.reportservice.ai;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.example.reportservice.json.Json;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.Test;

class InstructionsTest {

  private static Instructions of(String json) throws IOException {
    return Instructions.of(Json.read(json.getBytes(StandardCharsets.UTF_8)));
  }

  @Test
  void theAiIsAskedOnlyWhenBothQuestionsAreAnswered() throws Exception {
    assertTrue(new Instructions("It shows the flow.", "Drops.", true, true).complete());
    assertFalse(of("{\"subject\":\"It shows the flow.\",\"focus\":\" \\n\"}").complete());
    assertFalse(new Instructions("", "Drops.", true, true).complete());
    assertFalse(of("{}").complete());
  }

  @Test
  void theSwitchesAreOnUnlessTheyAreOffAndTheAnswersAreKeptWithoutTheSpacesAroundThem()
      throws Exception {
    assertEquals(new Instructions("", "", true, true), of("{}"));
    assertEquals(new Instructions("", "", true, true), Instructions.of(null));
    assertEquals(
        new Instructions("Flow", "", false, true),
        of(
            "{\"subject\":\" Flow \",\"focus\":7,\"beyondWidgets\":false,\"previousPeriod\":\"no\"}"));
    assertEquals(
        new Instructions("Flow", "Drops", true, true),
        of("{\"subject\":\"Flow\",\"focus\":\"Drops\",\"extra\":1}"),
        "nothing else is kept");
  }
}
