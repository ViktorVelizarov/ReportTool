package com.example.reportservice.figures;

import com.fasterxml.jackson.databind.JsonNode;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The scale of a gauge with its coloured zones, as OpenRemote's gauge ({@code or-gauge} 1.32.2)
 * draws them, and where a value lies on it.
 *
 * <p>Original: Copyright 2026, OpenRemote Inc., AGPL-3.0-or-later
 * (https://github.com/openremote/openremote).
 */
public final class Gauge {

  /** The scale of a gauge, with its zones from low to high. */
  public record Scale(double min, double max, List<Zone> zones) {}

  /** A coloured zone of a scale. */
  public record Zone(double from, double to, String colour) {}

  /**
   * Where a value lies on a scale: {@code outside} it ("below" or "above", where the needle stops
   * at its end), or in a zone, which is null when no zone covers it.
   */
  public record Place(String outside, Zone zone) {}

  private static final Pattern HEX =
      Pattern.compile("#([0-9a-f]{3}|[0-9a-f]{6})", Pattern.CASE_INSENSITIVE);

  /** The names of the colours by hue: each up to the hue, in degrees, after it. */
  private static final double[] HUE_LIMITS = {15, 45, 70, 160, 200, 260, 290, 345, 360};

  private static final String[] HUE_NAMES = {
    "red", "orange", "yellow", "green", "cyan", "blue", "purple", "pink", "red"
  };

  private Gauge() {}

  /**
   * The scale of the gauge of a config: from {@code min} (0) to {@code max} (100), with a zone for
   * each threshold ({@code [from value, colour]}) up to the next one or to the maximum, cut to the
   * scale; a zone that lies outside the scale has no length and is left out.
   */
  static Scale scale(JsonNode config) {
    double min = number(config.path("min"), 0);
    double max = number(config.path("max"), 100);
    List<JsonNode> thresholds = new ArrayList<>();
    config.path("thresholds").forEach(thresholds::add);
    thresholds.sort(Comparator.comparingDouble(threshold -> threshold.path(0).asDouble()));
    List<Zone> zones = new ArrayList<>();
    for (int index = 0; index < thresholds.size(); index++) {
      double from = Math.min(Math.max(thresholds.get(index).path(0).asDouble(), min), max);
      double next =
          index + 1 < thresholds.size() ? number(thresholds.get(index + 1).path(0), max) : max;
      double to = Math.min(Math.max(next, min), max);
      if (from < to) {
        zones.add(new Zone(from, to, thresholds.get(index).path(1).asText("")));
      }
    }
    return new Scale(min, max, zones);
  }

  private static double number(JsonNode node, double fallback) {
    return node.isMissingNode() || node.isNull() ? fallback : node.asDouble();
  }

  /** Where a value lies on the scale; at the border of two zones it is in the higher one. */
  static Place place(double value, Scale scale) {
    if (value < scale.min()) {
      return new Place("below", null);
    }
    if (value > scale.max()) {
      return new Place("above", null);
    }
    Zone found = null;
    for (Zone zone : scale.zones()) {
      if (value >= zone.from() && value <= zone.to()) {
        found = zone;
      }
    }
    return new Place(null, found);
  }

  /** A plain name for a colour written as #rgb or #rrggbb, such as "green"; any other as it is. */
  public static String colourName(String colour) {
    Matcher hex = HEX.matcher(colour.strip());
    if (!hex.matches()) {
      return colour;
    }
    String digits = hex.group(1);
    if (digits.length() == 3) {
      digits = digits.replaceAll("(.)", "$1$1");
    }
    double red = Integer.parseInt(digits.substring(0, 2), 16) / 255.0;
    double green = Integer.parseInt(digits.substring(2, 4), 16) / 255.0;
    double blue = Integer.parseInt(digits.substring(4, 6), 16) / 255.0;
    double high = Math.max(red, Math.max(green, blue));
    double low = Math.min(red, Math.min(green, blue));
    double chroma = high - low;
    if (chroma < 0.1) {
      double lightness = (high + low) / 2;
      return lightness < 0.2 ? "black" : lightness > 0.85 ? "white" : "grey";
    }
    double sector =
        high == red
            ? (green - blue) / chroma
            : high == green ? (blue - red) / chroma + 2 : (red - green) / chroma + 4;
    double hue = (sector * 60 + 360) % 360;
    for (int index = 0; index < HUE_LIMITS.length; index++) {
      if (hue < HUE_LIMITS[index]) {
        return HUE_NAMES[index];
      }
    }
    return HUE_NAMES[HUE_NAMES.length - 1];
  }
}
