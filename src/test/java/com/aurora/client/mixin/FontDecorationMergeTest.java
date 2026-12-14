package com.aurora.client.mixin;

import com.aurora.client.config.AuroraConfig;
import com.aurora.client.util.DecorationRun;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import net.minecraft.client.gui.font.TextRenderable;
import net.minecraft.client.gui.font.glyphs.EffectGlyph;
import org.junit.jupiter.api.Test;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.lang.reflect.Method;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

class FontDecorationMergeTest {
    private static final EffectGlyph GLYPH = (x0, y0, x1, y1, depth, color, shadow, offset) -> null;

    @Test void plainTextAndDisabledMergingNeverAllocateRuns() throws Exception {
        var builder = new FontDecorationMergeMixin() {};
        method("aurora$flush").invoke(builder);
        discard(builder);
        assertNull(run(builder, "strike"));
        assertNull(run(builder, "underline"));

        boolean previous = AuroraConfig.get().perfMergeTextDecorations;
        try {
            AuroraConfig.get().perfMergeTextDecorations = false;
            var calls = new AtomicInteger();
            extend(builder, true, 1, args -> { calls.incrementAndGet(); return null; });
            assertEquals(1, calls.get());
            assertNull(run(builder, "strike"));
            assertNull(run(builder, "underline"));
        } finally {
            AuroraConfig.get().perfMergeTextDecorations = previous;
        }
    }

    @Test void runsAreIndependentAndDiscardedSlotsCanBeReused() throws Exception {
        var builder = new FontDecorationMergeMixin() {};
        boolean previous = AuroraConfig.get().perfMergeTextDecorations;
        try {
            AuroraConfig.get().perfMergeTextDecorations = true;
            Operation<TextRenderable> unexpected = args -> fail("expected merged effect");
            extend(builder, true, 1, unexpected);
            var underline = run(builder, "underline");
            assertTrue(underline.active);
            assertNull(run(builder, "strike"));
            extend(builder, false, 1, unexpected);
            var strike = run(builder, "strike");
            extend(builder, true, 2, unexpected);
            assertEquals(3, underline.x1);
            assertEquals(2, strike.x1);
            discard(builder);
            assertFalse(underline.active);
            assertFalse(strike.active);
            extend(builder, false, 7, unexpected);
            assertSame(strike, run(builder, "strike"));
            assertEquals(8, strike.x1);
            assertFalse(underline.active);
        } finally {
            AuroraConfig.get().perfMergeTextDecorations = previous;
        }
    }

    private static void extend(FontDecorationMergeMixin builder, boolean underline, float x,
                               Operation<TextRenderable> original) throws Exception {
        method(underline ? "aurora$underline" : "aurora$strikethrough", EffectGlyph.class,
                float.class, float.class, float.class,
                float.class, float.class, int.class, int.class, float.class, Operation.class)
                .invoke(builder, GLYPH, x, 0f, x + 1, 1f, 0f, -1, 0, 0f, original);
    }

    private static DecorationRun run(FontDecorationMergeMixin builder, String kind) throws Exception {
        var field = FontDecorationMergeMixin.class.getDeclaredField("aurora$" + kind + "Run");
        field.setAccessible(true);
        return (DecorationRun) field.get(builder);
    }

    private static void discard(FontDecorationMergeMixin builder) throws Exception {
        method("aurora$discardRuns", CallbackInfo.class).invoke(builder, new CallbackInfo("discardEffects", false));
    }

    private static Method method(String name, Class<?>... args) throws Exception {
        var method = FontDecorationMergeMixin.class.getDeclaredMethod(name, args);
        method.setAccessible(true);
        return method;
    }
}
