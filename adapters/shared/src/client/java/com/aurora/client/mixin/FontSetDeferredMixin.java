package com.aurora.client.mixin;

import com.aurora.client.config.AuroraConfig;
import com.aurora.client.ui.util.DeferredFontSet;
import com.mojang.blaze3d.font.GlyphProvider;
import com.mojang.blaze3d.font.UnbakedGlyph;
import it.unimi.dsi.fastutil.ints.Int2ObjectMap;
import it.unimi.dsi.fastutil.ints.IntArrayList;
import it.unimi.dsi.fastutil.ints.IntList;
import it.unimi.dsi.fastutil.ints.IntOpenHashSet;
import it.unimi.dsi.fastutil.ints.IntSet;
import net.minecraft.client.gui.font.FontOption;
import net.minecraft.client.gui.font.FontSet;
import net.minecraft.client.gui.font.glyphs.SpecialGlyphs;
import net.minecraft.util.Mth;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/** Vanilla selection, glyph widths and obfuscation are prepared lazily on use. */
@Mixin(FontSet.class)
public abstract class FontSetDeferredMixin implements DeferredFontSet {
    @Shadow private List<GlyphProvider.Conditional> allProviders;
    @Shadow private List<GlyphProvider> activeProviders;
    @Shadow @Final private Int2ObjectMap<IntList> glyphsByWidth;
    @Shadow public abstract void reload(Set<FontOption> options);
    @Unique private Set<FontOption> aurora$pendingOptions;
    @Unique private boolean aurora$fastSelect;
    @Unique private boolean aurora$widthsPending;

    @Override public void aurora$defer(List<GlyphProvider.Conditional> providers, Set<FontOption> options) {
        allProviders = providers;
        aurora$pendingOptions = Set.copyOf(options);
        aurora$fastSelect = true;
    }

    @Override public boolean aurora$pending() { return aurora$pendingOptions != null; }

    @Override public void aurora$markFastSelect() { aurora$fastSelect = true; }

    @Inject(method = "reload(Ljava/util/Set;)V", at = @At("HEAD"), cancellable = true)
    private void aurora$rememberOptions(Set<FontOption> options, CallbackInfo ci) {
        if (aurora$pendingOptions == null) return;
        aurora$pendingOptions = Set.copyOf(options);
        ci.cancel();
    }

    @Inject(method = "reload(Ljava/util/List;Ljava/util/Set;)V", at = @At("HEAD"), cancellable = true)
    private void aurora$rememberProvidersAndOptions(List<GlyphProvider.Conditional> providers, Set<FontOption> options, CallbackInfo ci) {
        if (aurora$pendingOptions == null) return;
        allProviders = providers;
        aurora$pendingOptions = Set.copyOf(options);
        ci.cancel();
    }

    /**
     * Vanilla's {@code selectProviders} unions every provider's supported codepoints (~55k from Unifont)
     * and calls {@code getGlyph} on every single one solely to build {@code glyphsByWidth} for §k obfuscated
     * text — costing ~45-65 ms per font set on the render thread when a menu first opens. For Aurora font
     * sets we filter active providers immediately (~0.01 ms) and defer {@code glyphsByWidth} until
     * {@code getRandomGlyph} is actually called.
     */
    @Inject(method = "selectProviders", at = @At("HEAD"), cancellable = true)
    private void aurora$fastSelectProviders(List<GlyphProvider.Conditional> providers, Set<FontOption> options,
                                            CallbackInfoReturnable<List<GlyphProvider>> cir) {
        if (!aurora$fastSelect || !AuroraConfig.get().perfDeferAuroraFonts) {
            aurora$widthsPending = false;
            return;
        }
        List<GlyphProvider> active = new ArrayList<>(providers.size());
        for (GlyphProvider.Conditional entry : providers) {
            if (entry.filter().apply(options)) {
                active.add(entry.provider());
            }
        }
        aurora$widthsPending = true;
        cir.setReturnValue(active);
    }

    @Inject(method = {"source", "getRandomGlyph", "whiteGlyph"}, at = @At("HEAD"))
    private void aurora$initialize(CallbackInfoReturnable<?> cir) {
        Set<FontOption> options = aurora$pendingOptions;
        if (options == null) return;
        aurora$pendingOptions = null;
        if (!com.aurora.client.ui.util.AuroraFontQuality.ensureCurrent((FontSet) (Object) this, options)) {
            reload(options);
        }
    }

    @Inject(method = "getRandomGlyph", at = @At("HEAD"))
    private void aurora$populateGlyphsByWidth(CallbackInfoReturnable<?> cir) {
        // Ensure deferred initialization completed first (same HEAD injection point).
        Set<FontOption> options = aurora$pendingOptions;
        if (options != null) {
            aurora$pendingOptions = null;
            if (!com.aurora.client.ui.util.AuroraFontQuality.ensureCurrent((FontSet) (Object) this, options)) {
                reload(options);
            }
        }
        if (!aurora$widthsPending) return;
        aurora$widthsPending = false;
        List<GlyphProvider> active = activeProviders;
        if (active == null || active.isEmpty()) return;
        IntSet codepoints = new IntOpenHashSet();
        for (GlyphProvider provider : active) {
            codepoints.addAll(provider.getSupportedGlyphs());
        }
        codepoints.forEach(cp -> {
            for (GlyphProvider provider : active) {
                UnbakedGlyph glyph = provider.getGlyph(cp);
                if (glyph != null) {
                    if (glyph.info() != SpecialGlyphs.MISSING) {
                        int width = Mth.ceil(glyph.info().getAdvance(false));
                        glyphsByWidth.computeIfAbsent(width, k -> new IntArrayList()).add(cp);
                    }
                    break;
                }
            }
        });
    }

    @Inject(method = "close", at = @At("HEAD"))
    private void aurora$clearPending(CallbackInfo ci) {
        aurora$pendingOptions = null;
        aurora$widthsPending = false;
    }
}
