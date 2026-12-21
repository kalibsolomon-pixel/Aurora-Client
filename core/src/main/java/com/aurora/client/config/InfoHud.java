package com.aurora.client.config;

import java.util.ArrayList;
import java.util.List;

/** Shared by the in-game panels and their settings preview. */
public final class InfoHud {
    private InfoHud() {}

    public enum Group {
        PERFORMANCE, POSITION, WORLD;

        public int order(AuroraConfig c) {
            return switch (this) {
                case PERFORMANCE -> c.infoPerformanceOrder;
                case POSITION -> c.infoPositionOrder;
                case WORLD -> c.infoWorldOrder;
            };
        }

        public void order(AuroraConfig c, int order) {
            switch (this) {
                case PERFORMANCE -> c.infoPerformanceOrder = order;
                case POSITION -> c.infoPositionOrder = order;
                case WORLD -> c.infoWorldOrder = order;
            }
        }

        public Integer color(AuroraConfig c) {
            if (!c.infoSplit || !c.infoPanelStyles) return c.infoModuleTextColor;
            return switch (this) {
                case PERFORMANCE -> c.infoPerformanceColor;
                case POSITION -> c.infoPositionColor;
                case WORLD -> c.infoWorldColor;
            };
        }

        public AuroraConfig.HudBackground background(AuroraConfig c) {
            if (!c.infoSplit || !c.infoPanelStyles) return c.infoBgMode;
            return switch (this) {
                case PERFORMANCE -> c.infoPerformanceBgMode;
                case POSITION -> c.infoPositionBgMode;
                case WORLD -> c.infoWorldBgMode;
            };
        }

        public int fill(AuroraConfig c) {
            if (!c.infoSplit || !c.infoPanelStyles) return c.infoBgColor;
            return switch (this) {
                case PERFORMANCE -> c.infoPerformanceBgColor;
                case POSITION -> c.infoPositionBgColor;
                case WORLD -> c.infoWorldBgColor;
            };
        }
    }

    public static final List<Group> GROUPS = List.of(Group.values());

    // Each group stores a small permutation of stable, one-based row IDs.
    public enum Row {
        FPS(1,"FPS","FPS"), FRAME(2,"Frame time","Frame"), GRAPH(3,"Graph","FT"),
        CPU(4,"CPU","CPU"), GPU(5,"GPU frame","GPU"), MEMORY(6,"Memory","RAM"),
        XYZ(1,"XYZ","XYZ"), FACING(2,"Facing","Dir"), LOCAL(3,"In-chunk","Local"),
        CHUNK(4,"Chunk","Ch"), HEIGHT(5,"Sea level","Y"),
        BIOME(1,"Biome","Bio"), DIMENSION(2,"Dimension","Dim"), LIGHT(3,"Light","L"), PLAYED(4,"Playtime","Play");

        public final int id;
        public final String label;
        final String compact;
        Row(int id, String label, String compact) {
            this.id = id;
            this.label = label;
            this.compact = compact;
        }
    }

    public static Row[] choices(Group group) {
        return switch (group) {
            case PERFORMANCE -> new Row[]{Row.FPS, Row.FRAME, Row.GRAPH, Row.CPU, Row.GPU, Row.MEMORY};
            case POSITION -> new Row[]{Row.XYZ, Row.FACING, Row.LOCAL, Row.CHUNK, Row.HEIGHT};
            case WORLD -> new Row[]{Row.BIOME, Row.DIMENSION, Row.LIGHT, Row.PLAYED};
        };
    }

    public static int rank(int order, int id) {
        int index = 0;
        for (; order > 0; order /= 10) {
            if (order % 10 == id) return index;
            index++;
        }
        return -id;
    }

    public static int first(int order, int id) {
        int result = 0, place = 1;
        for (; order > 0; order /= 10) {
            if (order % 10 != id) {
                result += (order % 10) * place;
                place *= 10;
            }
        }
        return id * place + result;
    }

    public static boolean validOrder(int order, int size) {
        if (order < 1) return false;
        int seen = 0;
        while (order > 0) {
            int id = order % 10;
            if (id == 0 || id > size || (seen & (1 << id)) != 0) return false;
            seen |= 1 << id;
            order /= 10;
        }
        return seen == (2 << size) - 2;
    }

    /** Built at sampling time, never during individual draw calls. */
    public static final class Lines {
        private record Line(int rank, String text, boolean graph) {}
        private final ArrayList<Line> rows = new ArrayList<>(6);
        private final AuroraConfig cfg;
        public int graphIndex = -1;

        public Lines(AuroraConfig cfg) { this.cfg = cfg; }

        public void add(Row row, String text) {
            Group group = row.ordinal() < Row.XYZ.ordinal() ? Group.PERFORMANCE
                    : row.ordinal() < Row.BIOME.ordinal() ? Group.POSITION : Group.WORLD;
            if (cfg.infoCompact) {
                int end = text.indexOf(": ");
                text = row.compact + (end < 0 ? "" : " " + text.substring(end + 2));
            }
            rows.add(new Line(rank(group.order(cfg), row.id), text, row == Row.GRAPH));
        }

        public void flush(List<String> out) {
            rows.sort((a, b) -> Integer.compare(b.rank, a.rank));
            for (Line line : rows) {
                if (line.graph) graphIndex = out.size();
                out.add(line.text);
            }
            rows.clear();
        }
    }

    public enum Preset {
        CUSTOM, DEFAULT, PVP, SURVIVAL, PERFORMANCE, DEBUG;

        private static final Preset[] ALL = values();

        private boolean world() { return this == SURVIVAL || this == DEBUG; }
        private boolean hardware() { return this == PERFORMANCE || this == DEBUG; }
        private boolean facing() { return this == PVP || world(); }

        public static Preset current(AuroraConfig c) {
            if (!c.infoPerformance || !c.showFps) return CUSTOM;
            for (var p : ALL) {
                if (p != CUSTOM && c.infoPosition == (p != PERFORMANCE)
                        && c.infoWorld == (p.world() || p == DEFAULT)
                        && c.infoShowFrameTime == (p.hardware() || p == PVP)
                        && c.infoShowFacing == p.facing()
                        && c.showCoords == p.world() && c.infoShowBiome == p.world()
                        && c.infoShowDimension == p.world() && c.infoShowLightAtFeet == p.world()
                        && c.infoShowPlaytime == p.world() && c.infoFrameGraph == p.hardware()
                        && c.infoShowCpu == p.hardware() && c.infoShowGpu == p.hardware()
                        && c.infoShowMemory == p.hardware() && c.infoShowChunkLocal == (p == DEBUG)
                        && c.infoShowChunkCoords == (p == DEBUG) && c.infoShowYRelSea == (p == DEBUG)) return p;
            }
            return CUSTOM;
        }

        public void apply(AuroraConfig c) {
            if (this == CUSTOM) return;
            c.infoPerformance = c.showFps = true;
            c.infoPosition = this != PERFORMANCE;
            c.infoWorld = world() || this == DEFAULT;
            c.infoShowFrameTime = hardware() || this == PVP;
            c.infoShowFacing = facing();
            c.showCoords = c.infoShowBiome = c.infoShowDimension = c.infoShowLightAtFeet = c.infoShowPlaytime = world();
            c.infoFrameGraph = c.infoShowCpu = c.infoShowGpu = c.infoShowMemory = hardware();
            c.infoShowChunkLocal = c.infoShowChunkCoords = c.infoShowYRelSea = this == DEBUG;
        }
    }
}
