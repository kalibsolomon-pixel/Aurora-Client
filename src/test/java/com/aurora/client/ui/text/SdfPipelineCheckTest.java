package com.aurora.client.ui.text;

import com.aurora.client.compat.EphemeraBridge;
import com.aurora.client.health.HealthTestAccess;
import com.aurora.client.ui.util.ShaderLoad;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * RRLS lets screens draw during the first reload, so the first SDF text lookup can come before the Shader Loader
 * has applied, when only the vanilla startup shaders exist. That is not a shader failure (ADR 0010).
 */
class SdfPipelineCheckTest {
    private final AtomicInteger compiles = new AtomicInteger();

    @BeforeEach @AfterEach void reset() {
        ShaderLoad.resetForTests();
        SdfTextSupport.resetForTests();
        HealthTestAccess.reset(null);
        compiles.set(0);
    }

    @Test void onlyTemporaryFallbacksDeferPreparedTextOncePerFrame() throws Exception {
        // Stand in for the Runnable published by Ephemera without loading a mod in JUnit.
        var hook = EphemeraBridge.class.getDeclaredField("deferTextCache");
        hook.setAccessible(true);
        var previous = hook.get(null);
        var calls = new AtomicInteger();
        try {
            hook.set(null, (Runnable) calls::incrementAndGet);
            SdfTextSupport.beginFrame();
            assertFalse(SdfTextSupport.checkPipeline(() -> true));
            assertFalse(SdfTextSupport.checkPipeline(() -> true));
            assertEquals(1, calls.get(), "do not retain raster text while waiting for shaders");

            ShaderLoad.markApplied();
            SdfTextSupport.beginFrame();
            assertTrue(SdfTextSupport.checkPipeline(() -> true));
            assertTrue(SdfTextSupport.canWarmGlyph());
            SdfTextSupport.recordWarmup(System.nanoTime() - 3_000_000);
            assertEquals(1, calls.get(), "using the budget alone did not emit a bitmap");
            assertFalse(SdfTextSupport.canWarmGlyph());
            assertFalse(SdfTextSupport.canWarmGlyph());
            assertEquals(2, calls.get(), "retry the cold glyph next frame");

            SdfTextSupport.beginFrame();
            assertTrue(SdfTextSupport.canWarmGlyph());
            assertFalse(SdfTextSupport.checkPipeline(() -> false));
            assertEquals(2, calls.get(), "permanent bitmap fallback remains cacheable");
        } finally {
            hook.set(null, previous);
            SdfTextSupport.beginFrame();
        }
    }

    @Test void waitsWithoutCompilingOrFailingBeforeTheShaderLoaderApplied() {
        for (int look = 0; look < 5; look++) {
            assertFalse(SdfTextSupport.checkPipeline(() -> { compiles.incrementAndGet(); return false; }));
        }
        assertEquals(0, compiles.get(), "a compile before the first apply would run against the startup shaders");
        assertTrue(SdfTextSupport.available(), "waiting must not turn SDF text off for the session");
    }

    @Test void compilesOnceTheShaderLoaderHasApplied() {
        assertFalse(SdfTextSupport.checkPipeline(() -> { compiles.incrementAndGet(); return true; }));
        ShaderLoad.markApplied();
        assertTrue(SdfTextSupport.checkPipeline(() -> { compiles.incrementAndGet(); return true; }));
        assertEquals(1, compiles.get());
        assertTrue(SdfTextSupport.available());
    }

    @Test void aCompileThatFailsAfterTheApplyIsARealFailure() {
        ShaderLoad.markApplied();
        assertFalse(SdfTextSupport.checkPipeline(() -> false));
        assertFalse(SdfTextSupport.available(), "raster text is the fallback for the session");
    }

    @Test void aCompileThatThrowsAfterTheApplyIsARealFailure() {
        ShaderLoad.markApplied();
        assertFalse(SdfTextSupport.checkPipeline(() -> { throw new IllegalStateException("link failed"); }));
        assertFalse(SdfTextSupport.available());
    }

    @Test void aLaterReloadKeepsTheShaderLoaderSettled() {
        ShaderLoad.markApplied();
        assertTrue(SdfTextSupport.checkPipeline(() -> true));
        // A resource reload re-checks (the font reload invalidates the pipeline); it must not wait again.
        assertTrue(SdfTextSupport.checkPipeline(() -> true));
        assertTrue(ShaderLoad.settled());
    }

    @Test void aBrokenAppliedHookDecidesAsBeforeTheHookExisted() {
        HealthTestAccess.fail("ShaderManagerAppliedMixin");
        assertTrue(ShaderLoad.settled(), "without the hook there is nothing to wait for");
        assertTrue(SdfTextSupport.checkPipeline(() -> { compiles.incrementAndGet(); return true; }));
        assertEquals(1, compiles.get());
    }
}
