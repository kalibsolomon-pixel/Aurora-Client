package com.aurora.client.config;

/** The feature switch and its key never rewrite these per-entity choices. */
public final class HitboxSettings {
    public enum Type {
        PLAYERS("Players"), PASSIVE("Passive mobs"), NEUTRAL("Neutral mobs"), HOSTILE("Hostile mobs"),
        ITEMS("Dropped items"), PROJECTILES("Projectiles"), VEHICLES("Vehicles"), OTHER("Other entities");

        public final String label;
        Type(String label) { this.label = label; }
    }

    public enum Target { CUSTOM, NORMAL, HIDDEN }

    /** Eye position in the box's coordinate system. Measure to the nearest face, edge or corner. */
    public static boolean withinReach(double x, double y, double z, double minX, double minY, double minZ,
                                      double maxX, double maxY, double maxZ, double rangeSquared) {
        double dx = Math.max(0, Math.max(minX - x, x - maxX));
        double dy = Math.max(0, Math.max(minY - y, y - maxY));
        double dz = Math.max(0, Math.max(minZ - z, z - maxZ));
        return dx * dx + dy * dy + dz * dz <= rangeSquared;
    }

    public static final class Style {
        public int color;
        public boolean fill;
        public int fillColor;
        public boolean changeInReach;
        public int reachColor = 0x6000FF80;

        public double width = 2;
        public boolean eyeLine;
        public boolean lookDirection;
        public double lookLength = 0.1;

        public Style() { this(0xFFFFF521); }
        Style(int color) { this.color = color; fillColor = 0x40000000 | (color & 0xFFFFFF); }

        public int fillArgb(boolean inReach) {
            if (!fill) return 0;
            return changeInReach && inReach ? reachColor : fillColor;
        }

        private void copyTo(Style to) {
            to.color = color;
            to.fill = fill;
            to.fillColor = fillColor;
            to.changeInReach = changeInReach;
            to.reachColor = reachColor;
            to.width = width;
            to.eyeLine = eyeLine;
            to.lookDirection = lookDirection;
            to.lookLength = lookLength;
        }

        boolean valid() {
            return width >= 0.5 && width <= 6 && lookLength >= 0.1 && lookLength <= 20;
        }
    }

    public static final class Group {
        public boolean enabled = true;
        public boolean showNormal = true;
        public Target target = Target.CUSTOM;
        public Style normal = new Style();
        public Style targeted = new Style(0xFFA00000);

        /** Null means no geometry. No copies or allocations on the render path. */
        public Style resolve(boolean picked) {
            if (!enabled) return null;
            if (picked && target != Target.NORMAL) return target == Target.CUSTOM ? targeted : null;
            return showNormal ? normal : null;
        }

        boolean valid() {
            return target != null && normal != null && normal.valid() && targeted != null && targeted.valid();
        }
    }

    public Group players = new Group();
    public Group passive = new Group();
    public Group neutral = new Group();
    public Group hostile = new Group();
    public Group items = new Group();
    public Group projectiles = new Group();
    public Group vehicles = new Group();
    public Group other = new Group();

    public HitboxSettings() {
        projectiles.normal.color = projectiles.targeted.color = 0xFFFFFF00;
        projectiles.normal.fillColor = projectiles.targeted.fillColor = 0x40FFFF00;
    }

    private static final Type[] TYPES = Type.values();

    public boolean hasFill() {
        for (Type type : TYPES) {
            Group g = group(type);
            if (g.enabled && ((g.showNormal && g.normal.fill) || (g.target == Target.CUSTOM && g.targeted.fill)))
                return true;
        }
        return false;
    }

    public Group group(Type type) {
        return switch (type) {
            case PLAYERS -> players;
            case PASSIVE -> passive;
            case NEUTRAL -> neutral;
            case HOSTILE -> hostile;
            case ITEMS -> items;
            case PROJECTILES -> projectiles;
            case VEHICLES -> vehicles;
            case OTHER -> other;
        };
    }

    HitboxSettings snapshotCopy() {
        var copy = new HitboxSettings();
        for (Type type : Type.values()) {
            Group from = group(type), to = copy.group(type);
            to.enabled = from.enabled;
            to.showNormal = from.showNormal;
            to.target = from.target;
            from.normal.copyTo(to.normal);
            from.targeted.copyTo(to.targeted);
        }
        return copy;
    }

    public boolean valid() {
        for (Type type : Type.values()) {
            Group group = group(type);
            if (group == null || !group.valid()) return false;
        }
        return true;
    }
}
