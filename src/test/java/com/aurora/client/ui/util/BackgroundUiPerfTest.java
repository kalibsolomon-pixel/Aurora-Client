package com.aurora.client.ui.util;

import com.aurora.client.config.AuroraConfig;
import com.aurora.client.config.ConfigDirectory;
import net.minecraft.client.gui.navigation.ScreenRectangle;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.FontDescription;
import net.minecraft.network.chat.Style;
import net.minecraft.resources.Identifier;
import net.minecraft.util.FormattedCharSequence;
import org.joml.Matrix3x2f;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Verifies parity, cache invalidation, and thread safety of background UI/text optimizations.
 */
class BackgroundUiPerfTest {

    @Test
    void nativeShapeTransformedBoundsMatchVanillaAcrossPosesAndScissors() {
        Matrix3x2f[] poses = {
                new Matrix3x2f(),
                new Matrix3x2f().translate(14.75f, -3.25f),
                new Matrix3x2f().translate(120.5f, 48.25f).scale(1.25f, 0.75f),
                new Matrix3x2f().translate(200f, 100f).scale(-1.5f, 1.5f),
                new Matrix3x2f().translate(100f, 80f).rotate(0.45f).scale(1.1f, 0.9f),
                new Matrix3x2f(1.2f, 0.35f, -0.4f, 0.85f, 33.1f, -12.4f)
        };
        ScreenRectangle[] scissors = {
                null,
                new ScreenRectangle(0, 0, 800, 600),
                new ScreenRectangle(110, 40, 90, 50),
                new ScreenRectangle(900, 900, 50, 50),
                new ScreenRectangle(-500, -500, 2000, 2000)
        };
        int[][] rects = {
                {0, 0, 100, 40},
                {-15, 25, 45, 95},
                {10, 20, 190, 46},
                {50, 50, 50, 50}
        };
        for (Matrix3x2f pose : poses) {
            for (int[] r : rects) {
                ScreenRectangle vanillaBase = new ScreenRectangle(r[0], r[1], r[2] - r[0], r[3] - r[1])
                        .transformMaxBounds(pose);
                for (ScreenRectangle scissor : scissors) {
                    ScreenRectangle expected = scissor == null ? vanillaBase : vanillaBase.intersection(scissor);
                    ScreenRectangle actual = NativeShapeRenderer.transformedBounds(
                            pose.m00(), pose.m01(), pose.m10(), pose.m11(), pose.m20(), pose.m21(),
                            r[0], r[1], r[2], r[3], scissor);
                    assertEquals(expected, actual,
                            "mismatch for pose=" + pose + " scissor=" + scissor + " rect=" + java.util.Arrays.toString(r));
                }
            }
        }
    }

    @Test
    void textFitMemoReusesProbePreservesLruAndInvalidatesOnKeyChange() {
        TextFit.Memo memo = new TextFit.Memo(2);
        AtomicInteger calls = new AtomicInteger();
        java.util.function.ToIntFunction<String> measure = s -> {
            calls.incrementAndGet();
            return s.length() * 6;
        };

        String a1 = memo.fit("AlphaLabelLong", 36, 1, 1, measure);
        String b1 = memo.fit("BetaLabelLong", 36, 1, 1, measure);
        int afterWarm = calls.get();

        // Hit on Alpha promotes it to MRU and must not re-measure.
        assertEquals(a1, memo.fit("AlphaLabelLong", 36, 1, 1, measure));
        assertEquals(afterWarm, calls.get());

        // Inserting Gamma evicts Beta (LRU), keeping Alpha resident.
        memo.fit("GammaLabelLong", 36, 1, 1, measure);
        int afterGamma = calls.get();
        assertEquals(a1, memo.fit("AlphaLabelLong", 36, 1, 1, measure));
        assertEquals(afterGamma, calls.get(), "MRU entry must survive eviction");

        // Beta was evicted, so querying it re-measures.
        assertEquals(b1, memo.fit("BetaLabelLong", 36, 1, 1, measure));
        assertTrue(calls.get() > afterGamma, "LRU entry must be evicted");

        // Changing styleKey / maxW / minLen misses cleanly.
        int beforeKey = calls.get();
        memo.fit("BetaLabelLong", 36, 1, 2, measure);
        assertTrue(calls.get() > beforeKey);
    }

    @Test
    void fontHookModifySequenceAppliesCaseAndPreservesCustomFontRuns(@TempDir Path dir) {
        ConfigDirectory.set(dir);
        AuroraConfig.load();
        AuroraConfig cfg = AuroraConfig.get();
        AuroraConfig.TextRendererMode prevMode = cfg.textRendererMode;
        AuroraConfig.FontType prevFont = cfg.activeFont;
        AuroraConfig.TextCase prevCase = cfg.textCase;
        try {
            cfg.textRendererMode = AuroraConfig.TextRendererMode.ALL_TEXT;
            cfg.activeFont = AuroraConfig.FontType.FIRA_SANS;
            cfg.textCase = AuroraConfig.TextCase.NORMAL;
            AuroraFontRenderer.setDrawingHud(true);
            AuroraFontRenderer.beginTextFrame();

            FormattedCharSequence plain = Component.literal("Hello World").getVisualOrderText();
            FormattedCharSequence wrapped = FontHook.modifySequence(plain);
            assertEquals("Hello World", flatten(wrapped));
            assertSame(wrapped, FontHook.modifySequence(wrapped), "already-wrapped sequence must not double-wrap");

            // Case change applies immediately without retaining caller sequences.
            cfg.textCase = AuroraConfig.TextCase.UPPER;
            assertEquals("HELLO WORLD", flatten(FontHook.modifySequence(plain)));

            // Explicit custom-font characters remain untouched when traversed.
            FontDescription iconFont = new FontDescription.Resource(Identifier.fromNamespaceAndPath("aurora", "icons"));
            FormattedCharSequence iconSeq = FormattedCharSequence.forward("A", Style.EMPTY.withFont(iconFont));
            FormattedCharSequence wrappedIcon = FontHook.modifySequence(iconSeq);
            AtomicReference<FontDescription> seenFont = new AtomicReference<>();
            wrappedIcon.accept((i, st, cp) -> { seenFont.set(st.getFont()); return true; });
            assertEquals(iconFont, seenFont.get());
        } finally {
            AuroraFontRenderer.setDrawingHud(false);
            cfg.textRendererMode = prevMode;
            cfg.activeFont = prevFont;
            cfg.textCase = prevCase;
            AuroraConfig.flushPending(5000);
        }
    }

    @Test
    void fontHookAndSwapPoolAreIsolatedAcrossConcurrentThreads(@TempDir Path dir) throws Exception {
        ConfigDirectory.set(dir);
        AuroraConfig.load();
        AuroraConfig cfg = AuroraConfig.get();
        AuroraConfig.TextRendererMode prevMode = cfg.textRendererMode;
        AuroraConfig.FontType prevFont = cfg.activeFont;
        AuroraConfig.TextCase prevCase = cfg.textCase;
        try {
            cfg.textRendererMode = AuroraConfig.TextRendererMode.ALL_TEXT;
            cfg.activeFont = AuroraConfig.FontType.FIRA_SANS;
            cfg.textCase = AuroraConfig.TextCase.UPPER;
            AuroraFontRenderer.setDrawingHud(true);

            CountDownLatch start = new CountDownLatch(1);
            AtomicReference<Throwable> failure = new AtomicReference<>();
            Runnable worker = () -> {
                try {
                    start.await();
                    FormattedCharSequence seq = Component.literal("thread-" + Thread.currentThread().getName()).getVisualOrderText();
                    String expected = ("thread-" + Thread.currentThread().getName()).toUpperCase(java.util.Locale.ROOT);
                    for (int i = 0; i < 500; i++) {
                        if ((i & 31) == 0) AuroraFontRenderer.beginTextFrame();
                        FormattedCharSequence wrapped = FontHook.modifySequence(seq);
                        String got = flatten(wrapped);
                        if (!expected.equals(got)) {
                            throw new AssertionError("expected " + expected + " got " + got);
                        }
                    }
                } catch (Throwable t) {
                    failure.compareAndSet(null, t);
                }
            };
            Thread t1 = new Thread(worker, "render");
            Thread t2 = new Thread(worker, "worker");
            t1.start();
            t2.start();
            start.countDown();
            t1.join(5000);
            t2.join(5000);
            assertNull(failure.get(), () -> "concurrent font traversal failed: " + failure.get());
        } finally {
            AuroraFontRenderer.setDrawingHud(false);
            cfg.textRendererMode = prevMode;
            cfg.activeFont = prevFont;
            cfg.textCase = prevCase;
            AuroraConfig.flushPending(5000);
        }
    }

    @Test
    void fontHookLayoutGenerationAdvancesOnInvalidate() {
        long before = FontHook.layoutGeneration();
        FontHook.invalidateLayouts();
        assertTrue(FontHook.layoutGeneration() > before, "layoutGeneration must advance on invalidation");
    }

    @Test
    void metricsKeyInvalidatesOnFontReloadEvenWhenStyleKeyIsUnchanged(@TempDir Path dir) {
        ConfigDirectory.set(dir);
        AuroraConfig.load();
        int styleBefore = AuroraFontRenderer.styleKey();
        long metricsBefore = AuroraFontRenderer.metricsKey();
        FontHook.invalidateLayouts();
        assertEquals(styleBefore, AuroraFontRenderer.styleKey(),
                "styleKey alone only reflects Aurora config/scope");
        assertNotEquals(metricsBefore, AuroraFontRenderer.metricsKey(),
                "metricsKey must change on font reload so cached HUD text widths re-measure");
    }

    @Test
    void hudWidthCachesUseMetricsKeyAndFlatKeyUsesTestedRectHelper() {
        for (String path : new String[]{
                "hud/module/ScoreboardModule.java",
                "hud/module/KeystrokesModule.java",
                "hud/module/ArmorModule.java",
                "hud/module/CpsModule.java",
                "hud/module/PingModule.java",
                "hud/module/TotemPopModule.java",
                "hud/module/InfoModule.java",
                "hud/WaypointRenderer.java"
        }) {
            String src = com.aurora.client.SourceTree.read(path);
            assertTrue(src.contains("AuroraFontRenderer.metricsKey()"),
                    path + " must key cached text widths with AuroraFontRenderer.metricsKey()");
            assertFalse(src.contains("AuroraFontRenderer.styleKey()"),
                    path + " must not use raw styleKey() without font layout generation");
        }
        String keystrokes = com.aurora.client.SourceTree.read("hud/module/KeystrokesModule.java");
        int append = keystrokes.indexOf("private void appendFlatKey(");
        assertTrue(append > 0);
        String body = keystrokes.substring(append, keystrokes.indexOf("private void pushFlatQuad(", append));
        assertTrue(body.contains("flatKeyDeviceRect("),
                "appendFlatKey must compute its quad via the unit-tested flatKeyDeviceRect helper");
    }

    private static String flatten(FormattedCharSequence seq) {
        StringBuilder sb = new StringBuilder();
        seq.accept((idx, st, cp) -> {
            sb.appendCodePoint(cp);
            return true;
        });
        return sb.toString();
    }
}
