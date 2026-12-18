package com.aurora.client.mixin;

import com.aurora.client.config.AuroraConfig;
import com.aurora.client.performance.ReloadCache;
import com.mojang.blaze3d.font.GlyphProvider;
import net.minecraft.client.gui.font.providers.UnihexProvider;
import net.minecraft.resources.Identifier;
import net.minecraft.server.packs.resources.Resource;
import net.minecraft.server.packs.resources.ResourceManager;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.io.IOException;
import java.io.InputStream;
import java.util.List;
import java.util.Optional;

/**
 * Caches immutable built-in {@link UnihexProvider} glyph tables across resource pack reloads
 * (ADR 0009).
 *
 * <p>{@link UnihexProvider} holds only an immutable {@code CodepointMap} and performs no native
 * or GPU cleanup in {@code close()}. When the resolved {@code hex_file} comes from an immutable
 * Minecraft built-in pack, reusing the parsed table avoids decompressing and parsing ~65,000
 * Unifont hex glyphs on every reload. Any resource pack overriding the hex file bypasses the
 * cache and reloads fresh.
 */
@Mixin(UnihexProvider.Definition.class)
public abstract class UnihexProviderCacheMixin {
    @Shadow @Final private Identifier hexFile;
    @Shadow @Final private List<?> sizeOverrides;
    @Shadow private UnihexProvider loadData(InputStream input) throws IOException {
        throw new AssertionError();
    }

    @Inject(method = "load(Lnet/minecraft/server/packs/resources/ResourceManager;)Lcom/mojang/blaze3d/font/GlyphProvider;",
            at = @At("HEAD"), cancellable = true)
    private void aurora$reuseVanillaUnihex(
            ResourceManager resourceManager, CallbackInfoReturnable<GlyphProvider> cir) throws IOException {
        if (!AuroraConfig.get().perfUnihexCache) return;
        Optional<Resource> found = resourceManager.getResource(hexFile);
        if (found.isEmpty()) return;
        Resource resource = found.get();
        if (!ReloadCache.isImmutableBuiltIn(resource)) return;

        ReloadCache.UnihexKey key = new ReloadCache.UnihexKey(
                resource.sourcePackId(), hexFile, List.copyOf(sizeOverrides));
        UnihexProvider cached = ReloadCache.UNIHEX.getIfPresent(key);
        if (cached != null) {
            cir.setReturnValue(cached);
            return;
        }
        try (InputStream input = resource.open()) {
            UnihexProvider loaded = loadData(input);
            UnihexProvider existing = ReloadCache.UNIHEX.asMap().putIfAbsent(key, loaded);
            cir.setReturnValue(existing != null ? existing : loaded);
        }
    }
}
