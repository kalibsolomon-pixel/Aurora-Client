package dev.phenomena.analytics;

/** Plain-language presentation helpers shared by the dashboard and reports. */
public final class Interpretation {
  private Interpretation() {}

  /** An item registry id as words: minecraft:diamond_sword reads "diamond sword". */
  public static String shortItem(String item) {
    if (item == null) return "unknown";
    int i = item.indexOf(':');
    return (i >= 0 ? item.substring(i + 1) : item).replace('_', ' ');
  }
}
