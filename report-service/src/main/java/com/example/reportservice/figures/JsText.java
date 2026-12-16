package com.example.reportservice.figures;

import com.fasterxml.jackson.databind.JsonNode;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * Values written as JavaScript writes them, where the web interface shows a value as JavaScript
 * makes it text: a number as {@code String(number)} and {@code toFixed} have it, and a value that
 * is an object as {@code JSON.stringify} has it.
 */
final class JsText {

  /** A property name that JavaScript puts first, in the order of its number. */
  private static final Pattern INDEX = Pattern.compile("0|[1-9][0-9]{0,9}");

  private static final long MAX_INDEX = 4_294_967_294L;

  private JsText() {}

  /** A number as {@code String(number)}: "936", "9.6", "1e+21", "1e-7". */
  static String number(double value) {
    if (Double.isNaN(value)) {
      return "NaN";
    }
    if (Double.isInfinite(value)) {
      return value > 0 ? "Infinity" : "-Infinity";
    }
    if (value == 0) {
      return "0";
    }
    BigDecimal shortest = new BigDecimal(Double.toString(Math.abs(value))).stripTrailingZeros();
    String digits = shortest.unscaledValue().toString();
    int count = digits.length();
    int exponent = count - shortest.scale();
    String sign = value < 0 ? "-" : "";
    if (count <= exponent && exponent <= 21) {
      return sign + digits + "0".repeat(exponent - count);
    }
    if (0 < exponent && exponent <= 21) {
      return sign + digits.substring(0, exponent) + "." + digits.substring(exponent);
    }
    if (-6 < exponent && exponent <= 0) {
      return sign + "0." + "0".repeat(-exponent) + digits;
    }
    String power = (exponent - 1 >= 0 ? "+" : "-") + Math.abs(exponent - 1);
    return sign + digits.charAt(0) + (count == 1 ? "" : "." + digits.substring(1)) + "e" + power;
  }

  /**
   * The number that {@code Number(value.toFixed(decimals))} gives: the value rounded half away from
   * zero to so many decimals. A value of 10<sup>21</sup> or more is kept as it is, as {@code
   * toFixed} keeps it.
   */
  static double toFixed(double value, int decimals) {
    if (!Double.isFinite(value) || Math.abs(value) >= 1e21) {
      return value;
    }
    return Double.parseDouble(
        new BigDecimal(value).setScale(decimals, RoundingMode.HALF_UP).toPlainString());
  }

  /** The value as {@code JSON.stringify} writes it. */
  static String json(JsonNode value) {
    StringBuilder text = new StringBuilder();
    write(value, text);
    return text.toString();
  }

  private static void write(JsonNode value, StringBuilder text) {
    if (value.isObject()) {
      text.append('{');
      boolean first = true;
      for (Map.Entry<String, JsonNode> property : properties(value)) {
        text.append(first ? "" : ",");
        first = false;
        string(property.getKey(), text);
        text.append(':');
        write(property.getValue(), text);
      }
      text.append('}');
    } else if (value.isArray()) {
      text.append('[');
      for (int index = 0; index < value.size(); index++) {
        text.append(index > 0 ? "," : "");
        write(value.get(index), text);
      }
      text.append(']');
    } else if (value.isNumber()) {
      double number = value.asDouble();
      text.append(Double.isFinite(number) ? number(number) : "null");
    } else if (value.isTextual()) {
      string(value.asText(), text);
    } else if (value.isBoolean()) {
      text.append(value.asBoolean());
    } else {
      text.append("null");
    }
  }

  /**
   * The properties of an object in the order of JavaScript: those that are named by an array index
   * first, by their number, then the others as they come.
   */
  private static List<Map.Entry<String, JsonNode>> properties(JsonNode object) {
    List<Map.Entry<String, JsonNode>> indexed = new ArrayList<>();
    List<Map.Entry<String, JsonNode>> named = new ArrayList<>();
    for (Map.Entry<String, JsonNode> property : object.properties()) {
      (isIndex(property.getKey()) ? indexed : named).add(property);
    }
    indexed.sort((a, b) -> new BigInteger(a.getKey()).compareTo(new BigInteger(b.getKey())));
    indexed.addAll(named);
    return indexed;
  }

  private static boolean isIndex(String name) {
    return INDEX.matcher(name).matches() && Long.parseLong(name) <= MAX_INDEX;
  }

  private static void string(String value, StringBuilder text) {
    text.append('"');
    for (int index = 0; index < value.length(); index++) {
      char c = value.charAt(index);
      switch (c) {
        case '"' -> text.append("\\\"");
        case '\\' -> text.append("\\\\");
        case '\b' -> text.append("\\b");
        case '\f' -> text.append("\\f");
        case '\n' -> text.append("\\n");
        case '\r' -> text.append("\\r");
        case '\t' -> text.append("\\t");
        default -> {
          if (c < 0x20) {
            text.append(String.format("\\u%04x", (int) c));
          } else {
            text.append(c);
          }
        }
      }
    }
    text.append('"');
  }
}
