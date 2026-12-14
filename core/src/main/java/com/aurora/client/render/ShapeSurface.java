package com.aurora.client.render;

import java.util.Arrays;

/**
 * The outside of a shape made of axis-aligned boxes, as quads on the faces it exposes.
 *
 * <p>A block's shape is a union of boxes that touch or overlap (a stair is two, a lectern
 * several). Filling each box separately draws the faces where boxes meet inside the shape,
 * and a translucent fill blends twice wherever they overlap. Here the boxes' own coordinates
 * cut space into a grid; a cell is solid when its centre lies in some box, and only the faces
 * between a solid cell and an empty one are kept. Neighbouring quads share exact corner
 * values, so they rasterize without seams or overlap.
 *
 * <p>No Minecraft imports: this class belongs to the Minecraft-free core (ADR 0003).
 */
public final class ShapeSurface {
    private ShapeSurface() {}

    /** Values per box in the input: minX, minY, minZ, maxX, maxY, maxZ. */
    public static final int BOX_STRIDE = 6;
    /** Values per face in the output: four corners of x, y, z. */
    public static final int FACE_STRIDE = 12;

    /**
     * The exterior faces of the union of {@code count} boxes.
     *
     * @param inflate distance each face moves outward along its normal, so a fill drawn over
     *                the block's own faces does not z-fight with them
     */
    public static double[] exteriorFaces(double[] boxes, int count, double inflate) {
        if (count == 1) return singleBox(boxes, inflate);
        double[][] cuts = {cuts(boxes, count, 0), cuts(boxes, count, 1), cuts(boxes, count, 2)};
        int nx = cuts[0].length - 1, ny = cuts[1].length - 1, nz = cuts[2].length - 1;
        if (nx <= 0 || ny <= 0 || nz <= 0) return new double[0];

        boolean[] solid = new boolean[nx * ny * nz];
        for (int x = 0; x < nx; x++) {
            double cx = (cuts[0][x] + cuts[0][x + 1]) * 0.5;
            for (int y = 0; y < ny; y++) {
                double cy = (cuts[1][y] + cuts[1][y + 1]) * 0.5;
                for (int z = 0; z < nz; z++) {
                    double cz = (cuts[2][z] + cuts[2][z + 1]) * 0.5;
                    solid[(x * ny + y) * nz + z] = inside(boxes, count, cx, cy, cz);
                }
            }
        }

        int[] size = {nx, ny, nz};
        int[] cell = new int[3];
        double[] out = new double[FACE_STRIDE * 6];
        int used = 0;
        for (int x = 0; x < nx; x++) {
            for (int y = 0; y < ny; y++) {
                for (int z = 0; z < nz; z++) {
                    if (!solid[(x * ny + y) * nz + z]) continue;
                    cell[0] = x; cell[1] = y; cell[2] = z;
                    for (int axis = 0; axis < 3; axis++) {
                        for (int side = 0; side < 2; side++) {
                            int neighbour = cell[axis] + (side == 0 ? -1 : 1);
                            if (neighbour >= 0 && neighbour < size[axis]) {
                                int saved = cell[axis];
                                cell[axis] = neighbour;
                                boolean covered = solid[(cell[0] * ny + cell[1]) * nz + cell[2]];
                                cell[axis] = saved;
                                if (covered) continue;
                            }
                            if (used + FACE_STRIDE > out.length) out = Arrays.copyOf(out, out.length * 2);
                            face(out, used, cuts, cell, axis, side, inflate);
                            used += FACE_STRIDE;
                        }
                    }
                }
            }
        }
        return used == out.length ? out : Arrays.copyOf(out, used);
    }

    /** Cubes and slabs have no internal seams to resolve. Keep the same cell-centre test. */
    private static double[] singleBox(double[] box, double inflate) {
        if (!inside(box, 1, (box[0] + box[3]) * .5, (box[1] + box[4]) * .5, (box[2] + box[5]) * .5))
            return new double[0];
        double[] out = new double[6 * FACE_STRIDE];
        for (int axis = 0; axis < 3; axis++) {
            int u = (axis + 1) % 3, v = (axis + 2) % 3;
            int at = 2 * axis * FACE_STRIDE;
            quad(out, at, axis, box[axis] - inflate, box[u], box[u + 3], box[v], box[v + 3]);
            quad(out, at + FACE_STRIDE, axis, box[axis + 3] + inflate, box[u], box[u + 3], box[v], box[v + 3]);
        }
        return out;
    }

    /** The sorted distinct coordinates of every box edge on one axis. */
    private static double[] cuts(double[] boxes, int count, int axis) {
        double[] all = new double[count * 2];
        for (int i = 0; i < count; i++) {
            all[i * 2] = boxes[i * BOX_STRIDE + axis];
            all[i * 2 + 1] = boxes[i * BOX_STRIDE + 3 + axis];
        }
        Arrays.sort(all);
        int distinct = 0;
        for (int i = 0; i < all.length; i++) {
            if (distinct == 0 || all[i] != all[distinct - 1]) all[distinct++] = all[i];
        }
        return distinct == all.length ? all : Arrays.copyOf(all, distinct);
    }

    private static boolean inside(double[] boxes, int count, double x, double y, double z) {
        for (int i = 0; i < count; i++) {
            int b = i * BOX_STRIDE;
            if (x > boxes[b] && x < boxes[b + 3] && y > boxes[b + 1] && y < boxes[b + 4]
                    && z > boxes[b + 2] && z < boxes[b + 5]) {
                return true;
            }
        }
        return false;
    }

    /** One cell face: {@code axis} is its normal, {@code side} 0 the low and 1 the high face. */
    private static void face(double[] out, int at, double[][] cuts, int[] cell,
                             int axis, int side, double inflate) {
        int u = (axis + 1) % 3, v = (axis + 2) % 3;
        double plane = cuts[axis][cell[axis] + side] + (side == 0 ? -inflate : inflate);
        double u0 = cuts[u][cell[u]], u1 = cuts[u][cell[u] + 1];
        double v0 = cuts[v][cell[v]], v1 = cuts[v][cell[v] + 1];
        quad(out, at, axis, plane, u0, u1, v0, v1);
    }

    private static void quad(double[] out, int at, int axis, double plane,
                             double u0, double u1, double v0, double v1) {
        int u = (axis + 1) % 3, v = (axis + 2) % 3;
        for (int corner = 0; corner < 4; corner++) {
            int c = at + corner * 3;
            out[c + axis] = plane;
            out[c + u] = corner == 1 || corner == 2 ? u1 : u0;
            out[c + v] = corner < 2 ? v0 : v1;
        }
    }
}
