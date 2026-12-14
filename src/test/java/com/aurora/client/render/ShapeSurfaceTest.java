package com.aurora.client.render;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

class ShapeSurfaceTest {

    private static final double[] CUBE = {0, 0, 0, 1, 1, 1};
    /** A north-facing stair: a bottom slab and the back half of the top. */
    private static final double[] STAIR = {0, 0, 0, 1, 0.5, 1, 0, 0.5, 0.5, 1, 1, 1};

    private static int faces(double[] quads) {
        return quads.length / ShapeSurface.FACE_STRIDE;
    }

    private static double area(double[] quads) {
        double total = 0;
        for (int f = 0; f < quads.length; f += ShapeSurface.FACE_STRIDE) {
            double ax = quads[f + 3] - quads[f], ay = quads[f + 4] - quads[f + 1], az = quads[f + 5] - quads[f + 2];
            double bx = quads[f + 9] - quads[f], by = quads[f + 10] - quads[f + 1], bz = quads[f + 11] - quads[f + 2];
            double cx = ay * bz - az * by, cy = az * bx - ax * bz, cz = ax * by - ay * bx;
            total += Math.sqrt(cx * cx + cy * cy + cz * cz);
        }
        return total;
    }

    @Test
    void singleBoxKeepsTheGridPathsCornerOrderAndInflation() {
        double[] box = {-0.25, 0.5, 0.25, 0.75, 0.875, 1.125};
        double[] twice = new double[2 * box.length];
        System.arraycopy(box, 0, twice, 0, box.length);
        System.arraycopy(box, 0, twice, box.length, box.length);
        assertArrayEquals(ShapeSurface.exteriorFaces(twice, 2, 0.001),
                ShapeSurface.exteriorFaces(box, 1, 0.001));
    }

    @Test
    void cubeHasItsSixFacesMovedOutward() {
        double[] quads = ShapeSurface.exteriorFaces(CUBE, 1, 0.25);
        assertEquals(6, faces(quads));
        for (double value : quads) {
            assertEquals(0.5, Math.abs(value - 0.5), 0.25 + 1e-9, "every corner within the inflated cube");
        }
        // Each face sits on its own plane, a quarter outside the block.
        int onPlanes = 0;
        for (double value : quads) if (value == -0.25 || value == 1.25) onPlanes++;
        assertEquals(6 * 4, onPlanes);
    }

    @Test
    void stairKeepsOnlyItsOutsideAndNotTheSeamBetweenItsBoxes() {
        double[] quads = ShapeSurface.exteriorFaces(STAIR, 2, 0);
        // An L-shaped prism: perimeter 4 times depth 1, plus two L ends of 0.75 each.
        assertEquals(5.5, area(quads), 1e-9);
        for (int f = 0; f < quads.length; f += ShapeSurface.FACE_STRIDE) {
            boolean horizontalAtSeam = quads[f + 1] == 0.5 && quads[f + 4] == 0.5
                    && quads[f + 7] == 0.5 && quads[f + 10] == 0.5;
            if (horizontalAtSeam) {
                // The only y = 0.5 face is the exposed step tread at the front.
                for (int c = 0; c < 4; c++) assertEquals(0.25, Math.abs(quads[f + c * 3 + 2] - 0.25), 1e-9);
            }
        }
    }

    @Test
    void overlappingBoxesFillOnce() {
        double[] twice = {0, 0, 0, 1, 1, 1, 0, 0, 0, 1, 1, 1};
        assertEquals(6, faces(ShapeSurface.exteriorFaces(twice, 2, 0)));
        double[] crossing = {0, 0, 0, 1, 1, 1, 0.5, 0, 0, 1.5, 1, 1};
        assertEquals(2 * (1.5 + 1.5 + 1), area(ShapeSurface.exteriorFaces(crossing, 2, 0)), 1e-9);
    }

    @Test
    void emptyAndFlatShapesHaveNoFaces() {
        assertEquals(0, ShapeSurface.exteriorFaces(new double[0], 0, 0).length);
        assertEquals(0, ShapeSurface.exteriorFaces(new double[]{0, 0, 0, 1, 0, 1}, 1, 0).length);
    }

    @Test
    void separateBoxesKeepTheGapBetweenThem() {
        double[] apart = {0, 0, 0, 0.25, 1, 1, 0.75, 0, 0, 1, 1, 1};
        double[] quads = ShapeSurface.exteriorFaces(apart, 2, 0);
        assertEquals(12, faces(quads));
        for (int f = 0; f < quads.length; f += ShapeSurface.FACE_STRIDE) {
            assertFalse(quads[f] > 0.25 && quads[f] < 0.75, "nothing drawn inside the gap");
        }
    }
}
