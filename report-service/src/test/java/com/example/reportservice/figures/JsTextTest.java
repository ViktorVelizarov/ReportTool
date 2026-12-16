package com.example.reportservice.figures;

import static org.junit.jupiter.api.Assertions.assertEquals;

import com.example.reportservice.json.Json;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.Test;

/** Values written as JavaScript writes them, as the widgets show them. */
class JsTextTest {

  @Test
  void writesANumberAsJavaScriptDoes() {
    assertEquals("936", JsText.number(936));
    assertEquals("9.6", JsText.number(9.6));
    assertEquals("0", JsText.number(-0.0));
    assertEquals("0.0000015", JsText.number(0.0000015));
    assertEquals("-1e-7", JsText.number(-1e-7));
    assertEquals("123456789012345680000", JsText.number(123456789012345680000.0));
    assertEquals("1e+21", JsText.number(1e21));
    assertEquals("1.5e+300", JsText.number(1.5e300));
    assertEquals("NaN", JsText.number(Double.NaN));
    assertEquals("-Infinity", JsText.number(Double.NEGATIVE_INFINITY));
  }

  @Test
  void roundsAsToFixedDoesFromTheExactValue() {
    assertEquals(1.0, JsText.toFixed(1.005, 2), "1.005 is a little less than that");
    assertEquals(2.67, JsText.toFixed(2.675, 2));
    assertEquals(937, JsText.toFixed(936.5, 0), "half away from zero");
    assertEquals("0", JsText.number(JsText.toFixed(-0.04, 1)), "a negative zero is written as 0");
    assertEquals(1e21, JsText.toFixed(1e21, 2), "kept as it is");
  }

  @Test
  void writesAValueAsJsonStringifyDoes() throws IOException {
    String json =
        "{\"b\":1,\"a\":[51.0,1e21,1e-7,null,true],\"2\":\"x\",\"10\":\"y\",\"01\":\"z\","
            + "\"c\":\"line\\nbreak\\u2028\\u0001\\\"\\\\\"}";

    assertEquals(
        "{\"2\":\"x\",\"10\":\"y\",\"b\":1,\"a\":[51,1e+21,1e-7,null,true],\"01\":\"z\","
            + "\"c\":\"line\\nbreak\u2028\\u0001\\\"\\\\\"}",
        JsText.json(Json.read(json.getBytes(StandardCharsets.UTF_8))),
        "the properties named by an index first, by their number");
  }
}
