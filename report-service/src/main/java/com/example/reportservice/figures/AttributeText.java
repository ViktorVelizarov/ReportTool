package com.example.reportservice.figures;

import com.fasterxml.jackson.databind.JsonNode;
import java.util.ArrayList;
import java.util.Currency;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * How the widgets name an attribute, write its units and show its value, as OpenRemote's {@code
 * util.ts} does it ({@code getAttributeLabel}, {@code resolveUnits} and {@code
 * getAttributeValueAsString}, which the web interface has in js/data/util.js), with the symbols of
 * the units of OpenRemote (js/data/units.js).
 *
 * <p>Original: Copyright 2026, OpenRemote Inc., AGPL-3.0-or-later
 * (https://github.com/openremote/openremote).
 */
final class AttributeText {

  /** The symbols of the parts that the units of OpenRemote are made of. */
  private static final Map<String, String> SYMBOLS =
      Map.ofEntries(
          Map.entry("per", "/"),
          Map.entry("squared", "\u00b2"),
          Map.entry("cubed", "\u00b3"),
          Map.entry("peak", "p"),
          Map.entry("mega", "M"),
          Map.entry("giga", "G"),
          Map.entry("tera", "T"),
          Map.entry("kilo", "k"),
          Map.entry("centi", "c"),
          Map.entry("hecto", "h"),
          Map.entry("milli", "m"),
          Map.entry("micro", "\u00b5"),
          Map.entry("percentage", "%"),
          Map.entry("acre", "acre"),
          Map.entry("hectare", "ha"),
          Map.entry("decibel", "dB"),
          Map.entry("decibel_attenuated", "dB(A)"),
          Map.entry("celsius", "\u00b0C"),
          Map.entry("fahrenheit", "\u00b0F"),
          Map.entry("kelvin", "K"),
          Map.entry("year", "yr"),
          Map.entry("month", "month"),
          Map.entry("week", "wk"),
          Map.entry("day", "day"),
          Map.entry("hour", "h"),
          Map.entry("minute", "min"),
          Map.entry("second", "s"),
          Map.entry("metre", "m"),
          Map.entry("mile", "mi"),
          Map.entry("yard", "yd"),
          Map.entry("foot", "ft"),
          Map.entry("inch", "in"),
          Map.entry("mile_scandinavian", "mil"),
          Map.entry("gram", "g"),
          Map.entry("ounce", "oz"),
          Map.entry("pound", "lb"),
          Map.entry("stone", "st"),
          Map.entry("degree", "\u00b0"),
          Map.entry("radian", "rad"),
          Map.entry("knot", "kn"),
          Map.entry("litre", "l"),
          Map.entry("gallon", "gal"),
          Map.entry("fluid_ounce", "fl.oz"),
          Map.entry("joule", "J"),
          Map.entry("btu", "BTU"),
          Map.entry("watt", "W"),
          Map.entry("lux", "lx"),
          Map.entry("lumen", "lm"),
          Map.entry("pascal", "Pa"),
          Map.entry("bar", "bar"),
          Map.entry("inch_mercury", "inHg"),
          Map.entry("volt", "V"),
          Map.entry("ohm", "\u03a9"),
          Map.entry("amp", "A"),
          Map.entry("hertz", "Hz"),
          Map.entry("rpm", "rpm"),
          Map.entry("carbon", "CO2"),
          Map.entry("ppm", "ppm"),
          Map.entry("var", "var"));

  private AttributeText() {}

  /**
   * The units of an attribute as they follow a value, such as "l/h" for {@code ["litre", "per",
   * "hour"]}: a part of three capitals is a currency, with its symbol as it is written in Britain.
   */
  static String units(List<String> parts) {
    StringBuilder text = new StringBuilder();
    parts.forEach(part -> text.append(symbol(part)));
    return text.toString();
  }

  private static String symbol(String part) {
    if (part.length() == 3 && part.equals(part.toUpperCase(Locale.ROOT))) {
      try {
        return Currency.getInstance(part).getSymbol(Locale.UK);
      } catch (IllegalArgumentException e) {
        return part;
      }
    }
    return SYMBOLS.getOrDefault(part, part);
  }

  /** The label of an attribute: the one of its meta, or its name in words ("Oil temp"). */
  static String label(String name, Map<String, JsonNode> meta) {
    JsonNode label = meta == null ? null : meta.get("label");
    return label != null && !label.isNull() ? label.asText() : sentenceCase(name);
  }

  /**
   * A name written in camel case as words, as OpenRemote's {@code camelCaseToSentenceCase} writes
   * it: "oilTemp" becomes "Oil temp", "co2Level" "Co 2 level". Each capital and each digit is a
   * part of its own, between the words around it, as JavaScript's {@code split(/([A-Z]|\d)/)} makes
   * them.
   */
  static String sentenceCase(String name) {
    if (name == null) {
      return "";
    }
    List<String> parts = new ArrayList<>();
    int start = 0;
    for (int index = 0; index < name.length(); index++) {
      char c = name.charAt(index);
      if ((c >= 'A' && c <= 'Z') || (c >= '0' && c <= '9')) {
        parts.add(name.substring(start, index));
        parts.add(String.valueOf(c));
        start = index + 1;
      }
    }
    parts.add(name.substring(start));

    StringBuilder text = new StringBuilder();
    boolean started = false;
    for (int index = 0; index < parts.size(); index++) {
      String part = parts.get(index);
      if (part.isEmpty()) {
        continue;
      }
      if (!started) {
        started = true;
        text.append(part.substring(0, 1).toUpperCase(Locale.ROOT)).append(part.substring(1));
        continue;
      }
      if (part.equals("_")) {
        text.append(' ');
        continue;
      }
      if (part.length() == 1 && part.equals(part.toUpperCase(Locale.ROOT))) {
        boolean previousCapital = isEmpty(parts, index - 1) || parts.get(index - 1).equals("_");
        boolean nextWord = !isEmpty(parts, index + 1) && !parts.get(index + 1).equals("_");
        boolean nextTwoCapitalsOrEnd =
            index + 3 > parts.size() || (isEmpty(parts, index + 1) && isEmpty(parts, index + 3));
        if (!previousCapital || nextWord) {
          part = " " + part;
        }
        if (nextWord || (!previousCapital && !nextTwoCapitalsOrEnd)) {
          part = part.toLowerCase(Locale.ROOT);
        }
      }
      text.append(part);
    }
    return text.toString().strip();
  }

  private static boolean isEmpty(List<String> parts, int index) {
    return index < 0 || index >= parts.size() || parts.get(index).isEmpty();
  }

  /**
   * A value as OpenRemote shows it, with its units after a number: "41.8 MW" (at most two
   * decimals), "On" or "Off" for a flag, the JSON of an object or a list, and any other value as it
   * is.
   */
  static String value(JsonNode value, String units) {
    if (value.isNumber()) {
      String number = Writing.number(value.asDouble(), 2);
      return units.isEmpty() ? number : number + " " + units;
    }
    if (value.isBoolean()) {
      return value.asBoolean() ? "On" : "Off";
    }
    return value.isContainerNode() ? JsText.json(value) : value.asText();
  }
}
