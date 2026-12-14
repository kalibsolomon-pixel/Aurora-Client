package com.aurora.client.ui.util;

import com.aurora.client.ui.util.GuiVertexRecorder.Vertex;
import java.util.ArrayList;
import net.minecraft.client.gui.navigation.ScreenRectangle;
import org.joml.Matrix3x2f;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class TriangleBatchTest {
    @Test void deferredTrianglePreservesDeviceCoordinatesCoverageAndWinding() {
        var pose = new Matrix3x2f().scale(0.5f);
        int color = 0xe0181a1f;
        var expected = new ArrayList<Vertex>();
        ShapeRasterizer.drawTriangleAA((left, top, right, bottom, ink) -> {
            expected.add(new Vertex(right, bottom, ink));
            expected.add(new Vertex(right, top, ink));
            expected.add(new Vertex(left, top, ink));
            expected.add(new Vertex(left, bottom, ink));
        }, 2, -1.5f, 2, 4, 1.125f, 7.25f, 6.625f, color);
        var batch = new TriangleBatch(pose, -3, 4, 8, 2.25f, 14.5f, 13.25f, color,
                null, new ScreenRectangle(-2, 1, 10, 6));
        var vertices = GuiVertexRecorder.record(pose, batch::buildVertices);
        assertFalse(expected.isEmpty());
        assertEquals(expected, vertices);
    }
}
