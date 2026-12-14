package com.aurora.client.hud;

import net.minecraft.world.phys.shapes.Shapes;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class BlockOverlayGeometryTest {
    private final BlockOverlayRenderer renderer = new BlockOverlayRenderer();

    private double[] cached(String name) throws ReflectiveOperationException {
        var field = BlockOverlayRenderer.class.getDeclaredField(name);
        field.setAccessible(true);
        return (double[]) field.get(renderer);
    }

    @Test
    void buildsOnlyVisiblePartsAndReusesThemUntilTheShapeChanges() throws ReflectiveOperationException {
        var cube = Shapes.block();
        renderer.cacheGeometry(cube, true, false);
        double[] edges = cached("cachedEdges");
        assertEquals(12 * 6, edges.length);
        assertNull(cached("cachedFaces"));

        renderer.cacheGeometry(cube, false, true);
        double[] faces = cached("cachedFaces");
        assertEquals(6 * 12, faces.length);
        renderer.cacheGeometry(cube, true, true);
        assertSame(edges, cached("cachedEdges"));
        assertSame(faces, cached("cachedFaces"));

        var slab = Shapes.box(0, 0, 0, 1, 0.5, 1);
        var stair = Shapes.or(slab, Shapes.box(0, 0.5, 0.5, 1, 1, 1));
        renderer.cacheGeometry(stair, false, true);
        assertNull(cached("cachedEdges"));
        double[] stairFaces = cached("cachedFaces");
        assertEquals(14 * 12, stairFaces.length);
        renderer.cacheGeometry(stair, true, true);
        assertEquals(18 * 6, cached("cachedEdges").length);
        assertSame(stairFaces, cached("cachedFaces"));

        renderer.cacheGeometry(slab, true, false);
        assertNull(cached("cachedFaces"));
        assertEquals(12 * 6, cached("cachedEdges").length);
    }
}
