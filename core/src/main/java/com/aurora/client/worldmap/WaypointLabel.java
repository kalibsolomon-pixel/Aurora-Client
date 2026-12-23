package com.aurora.client.worldmap;

/** Per-waypoint HUD choices. Empty text follows renames, empty item uses the map symbol. */
public record WaypointLabel(String text, String item, Layout layout, Background background,
                            boolean outline, boolean distance, int percent) {
    public enum Layout { STACKED, INLINE, ICON, TEXT, HIDDEN }
    public enum Background { TINT, DARK, NONE }

    public static final WaypointLabel DEFAULT = new WaypointLabel("", "", Layout.STACKED, Background.TINT,
            true, true, 100);

    public WaypointLabel {
        text = text == null ? "" : text.strip();
        item = item == null ? "" : item.strip();
        if (layout == null) layout = Layout.STACKED;
        if (background == null) background = Background.TINT;
        percent = Math.clamp(percent == 0 ? 100 : percent, 50, 200);
    }

    public boolean hasName() { return layout != Layout.ICON && layout != Layout.HIDDEN; }
    public boolean hasIcon() { return layout != Layout.TEXT && layout != Layout.HIDDEN; }
    public String caption(String name) {
        if (!hasName()) return "";
        if (!text.isEmpty()) return text;
        return name == null || name.isBlank() ? "Waypoint" : name;
    }

    public float scale(double global) { return (float) Math.clamp(global * percent / 100, .5, 3); }
}
