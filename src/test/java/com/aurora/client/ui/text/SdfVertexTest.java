package com.aurora.client.ui.text;

import com.mojang.blaze3d.vertex.VertexConsumer;
import net.minecraft.network.chat.Style;
import org.joml.Matrix4f;
import org.joml.Vector3f;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

class SdfVertexTest {
    @Test void reuseRequiresTheSameBakedPairAndAllDrawParameters() {
        var cell = new SdfAtlas.Cell(null, 2, 3, 42, 48, 1024, 1024);
        var bounds = new SdfGlyphProvider.Bounds(0, 0, 6, 8);
        var glyph = (SdfInstance) NativeSdfText.glyph(cell, 1, 2, 3, 4, Style.EMPTY, 5, 6, 7, bounds, bounds);
        org.junit.jupiter.api.Assertions.assertTrue(glyph.matches(bounds, 1, 2, 3, 4, Style.EMPTY, 6, 7));
        org.junit.jupiter.api.Assertions.assertFalse(glyph.matches(new SdfGlyphProvider.Bounds(0, 0, 6, 8),
                1, 2, 3, 4, Style.EMPTY, 6, 7));
        org.junit.jupiter.api.Assertions.assertFalse(glyph.matches(bounds, 1, 2, 3, 4, Style.EMPTY.withBold(true), 6, 7));
        org.junit.jupiter.api.Assertions.assertFalse(glyph.matches(bounds, 1, 2, 3, 0, Style.EMPTY, 6, 7));
        org.junit.jupiter.api.Assertions.assertFalse(glyph.matches(bounds, 1, 2, 3, 4, Style.EMPTY, 6, 8));
    }

    @Test void glyphCornersMatchTheNativeTransformIncludingDepth() {
        var cell = new SdfAtlas.Cell(null, 2, 3, 42, 48, 1024, 1024);
        var bounds = new SdfGlyphProvider.Bounds(0, 0, 6, 8);
        var quad = new SdfGlyphProvider.Bounds(-1, -1, 7, 9);
        for (boolean styled : new boolean[]{false, true}) {
            var glyph = NativeSdfText.glyph(cell, 5.25f, -2.75f, 0xffabcdef, styled ? 0xdd445566 : 0,
                    Style.EMPTY.withBold(styled).withItalic(styled), 5, .5f, 1, bounds, quad);
            assertEquals(10.25f, glyph.activeRight());
            assertEquals(styled ? 4.15f : 5.25f, glyph.left(), .00001f);
            assertEquals(styled ? -2.85f : -2.75f, glyph.top(), .00001f);
            assertEquals(styled ? 13.35f : 11.25f, glyph.right(), .00001f);
            assertEquals(styled ? 6.35f : 5.25f, glyph.bottom(), .00001f);
            var positions = new ArrayList<Vector3f>();
            var vertices = positionsOnly(positions);
            glyph.render(new Matrix4f(), vertices, 1234, false);
            var local = List.copyOf(positions);
            assertEquals(styled ? 16 : 4, local.size());
            for (var pose : List.of(
                    new Matrix4f().translation(12.5f, -40, 3),
                    new Matrix4f().translate(-21, 15, 100).scale(.75f, 1.25f, 1),
                    new Matrix4f().rotateXYZ(.1f, .3f, .75f).translate(1, 2, -3).scale(-1.2f, .9f, 1))) {
                positions.clear();
                glyph.render(pose, vertices, 1234, false);
                assertEquals(local.size(), positions.size());
                for (int i = 0; i < local.size(); i++) {
                    assertEquals(pose.transformPosition(local.get(i), new Vector3f()), positions.get(i));
                }
            }
        }
    }

    // The three adapters have different optional vertex attributes.
    private static VertexConsumer positionsOnly(List<Vector3f> output) {
        return (VertexConsumer) Proxy.newProxyInstance(VertexConsumer.class.getClassLoader(),
                new Class<?>[]{VertexConsumer.class}, (proxy, method, args) -> {
                    if (method.getName().equals("addVertex")) {
                        if (args.length != 3) return java.lang.reflect.InvocationHandler.invokeDefault(proxy, method, args);
                        output.add(new Vector3f((float) args[0], (float) args[1], (float) args[2]));
                    }
                    return proxy;
                });
    }
}
