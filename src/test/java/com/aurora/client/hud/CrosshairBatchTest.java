package com.aurora.client.hud;

import com.aurora.client.ui.util.GuiVertexRecorder;
import com.aurora.client.ui.util.GuiVertexRecorder.Vertex;
import java.util.List;
import org.joml.Matrix3x2f;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class CrosshairBatchTest {
    private static List<Vertex> vertices(CrosshairBatch batch, int color, boolean invert) {
        var pose = new Matrix3x2f().translate(12.5f, 4).scale(0.5f);
        return GuiVertexRecorder.record(pose, out -> batch.emit(out, pose, color, invert));
    }

    @Test void sharesGeometryAcrossTintsAndPreservesFillOrderAndCoverage() {
        var batch = new CrosshairBatch(List.of(new CrosshairRaster.Run(-4, -2, 3, 5, 128),
                new CrosshairRaster.Run(2, 3, 1, 1, 1)));
        int ink = 0x407f80ff;
        assertEquals(List.of(new Vertex(-1, 3, ink), new Vertex(-1, -2, ink),
                new Vertex(-4, -2, ink), new Vertex(-4, 3, ink)), vertices(batch, 0x7f7f80ff, false));
        var inverted = vertices(batch, 0xffffffff, true);
        assertEquals(8, inverted.size());
        assertEquals(new Vertex(-1, 3, 0xff808080), inverted.getFirst());
        assertEquals(new Vertex(2, 4, 0xff010101), inverted.getLast());
        assertTrue(vertices(batch, 0x00ffffff, true).isEmpty());
        assertTrue(vertices(new CrosshairBatch(List.of()), -1, false).isEmpty());
    }

    @Test void inlineOffsetAndZoomPoseMatchesPushedTranslateScale() {
        var batch = new CrosshairBatch(List.of(new CrosshairRaster.Run(-3, -3, 6, 6, 255)));
        var src = new Matrix3x2f().translate(5.5f, 3.25f).scale(1.5f);
        float offsetX = 128.5f, offsetY = 72.0f, zoom = 1.25f;
        double scale = 2.0;

        var pushed = new Matrix3x2f(src).translate(offsetX, offsetY).scale(zoom, zoom).scale((float) (1.0 / scale), (float) (1.0 / scale));
        var inline = new Matrix3x2f(src);
        if (offsetX != 0f || offsetY != 0f) inline.translate(offsetX, offsetY);
        float s = (float) (zoom / scale);
        if (s != 1f) inline.scale(s, s);

        var expected = GuiVertexRecorder.record(pushed, out -> batch.emit(out, pushed, 0xFFCCDDEE, false));
        var actual = GuiVertexRecorder.record(inline, out -> batch.emit(out, inline, 0xFFCCDDEE, false));
        assertEquals(expected, actual);
    }
}
