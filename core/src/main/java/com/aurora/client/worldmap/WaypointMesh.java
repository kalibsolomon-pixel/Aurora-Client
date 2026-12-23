package com.aurora.client.worldmap;

import com.aurora.client.worldmap.WaypointBlocks.Offset;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;

/** The exposed surface of a painted shape. Computed only when the immutable offsets change. */
public final class WaypointMesh {
    private final WaypointBlocks shape;
    private final double centerX, top, centerZ;
    private List<Face> faces;
    public record Vertex(double x, double y, double z) {}
    public record Face(Vertex a, Vertex b, Vertex c, Vertex d, boolean firstEdge, boolean lastEdge) {}
    private static final double LIFT = .01;

    public WaypointMesh(WaypointBlocks shape) {
        this.shape = shape;
        double x = 0, z = 0;
        int highest = 0;
        var offsets = shape.offsets();
        for (int i = 0; i < offsets.size(); i++) {
            var cell = offsets.get(i);
            x += cell.x();
            z += cell.z();
            highest = Math.max(highest, cell.y());
        }
        centerX = .5 + x / (offsets.size() + 1);
        centerZ = .5 + z / (offsets.size() + 1);
        top = highest + 1;
    }

    public double centerX() { return centerX; }
    public double centerZ() { return centerZ; }
    public double top() { return top; }

    /** HUD-only points need just the anchor. Build geometry only inside the world draw budget. */
    public List<Face> faces() {
        if (faces != null) return faces;
        var cells = new HashSet<>(shape.offsets());
        cells.add(new Offset(0, 0, 0));
        var surface = new ArrayList<Face>();
        for (var cell : cells) {
            for (int axis = 0; axis < 3; axis++) {
                for (int sign = -1; sign <= 1; sign += 2) {
                    var outside = shift(cell, axis, sign);
                    if (cells.contains(outside)) continue;
                    // Each crease belongs to exactly one perpendicular face. Omit coplanar seams.
                    int across = (axis + 1) % 3;
                    boolean low = !cells.contains(shift(cell, across, -1)) || cells.contains(shift(outside, across, -1));
                    boolean high = !cells.contains(shift(cell, across, 1)) || cells.contains(shift(outside, across, 1));
                    surface.add(new Face(corner(cell, axis, sign, 0, 0), corner(cell, axis, sign, 0, 1),
                            corner(cell, axis, sign, 1, 1), corner(cell, axis, sign, 1, 0), low, high));
                }
            }
        }
        faces = List.copyOf(surface);
        return faces;
    }

    private static Offset shift(Offset p, int axis, int sign) {
        return new Offset(p.x() + (axis == 0 ? sign : 0), p.y() + (axis == 1 ? sign : 0),
                p.z() + (axis == 2 ? sign : 0));
    }

    private static Vertex corner(Offset p, int axis, int sign, int u, int v) {
        double plane = sign > 0 ? 1 + LIFT : -LIFT;
        return switch (axis) {
            case 0 -> new Vertex(p.x() + plane, p.y() + u, p.z() + v);
            case 1 -> new Vertex(p.x() + v, p.y() + plane, p.z() + u);
            default -> new Vertex(p.x() + u, p.y() + v, p.z() + plane);
        };
    }
}
