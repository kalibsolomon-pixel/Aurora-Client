package com.aurora.client.feature.impl;

import com.aurora.client.alerts.EffectExpiry;
import com.aurora.client.config.AuroraConfig;
import com.aurora.client.feature.Feature;
import com.aurora.client.hud.AlertHudState;
import com.aurora.client.hud.AlertManager;
import net.minecraft.client.Minecraft;
import net.minecraft.locale.Language;
import net.minecraft.resources.Identifier;
import net.minecraft.network.chat.Component;
import net.minecraft.world.effect.MobEffect;
import net.minecraft.world.effect.MobEffectInstance;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Watches the player's active potion effects for expiry, feeding the
 * {@code potion_alert} HUD module
 * ({@link com.aurora.client.hud.module.EffectExpiryHudModule}) through
 * {@link AlertHudState}. The shared popup card no longer shows this
 * source; the alert sound still plays when an effect first crosses the
 * threshold.
 *
 * <p><b>Effect expiry</b> — when an active potion effect's remaining
 * duration reaches the configured threshold (seconds). Uses
 * per-effect tracking so each effect alerts once per application. While
 * the effect stays at or below the threshold its row stays up with a live
 * seconds readout; re-applying it (or milk, or natural expiry) clears the
 * row. Only effects on the curated inclusion list
 * ({@code effectExpiryIncludedEffects}, the Per-Effect Alerts
 * search-then-add list) alert; an empty list means nothing does. Configs
 * from the one-version exclusion-set model are migrated once by
 * {@code EffectExpiryMigrator} so alert behavior carries over.
 */
public class StatusAlertFeature implements Feature {
    public static final String ID = "status_alerts";

    private static final String MISSING_ID = "";
    private static final Map<MobEffect, String> EFFECT_IDS = new IdentityHashMap<>();
    private static final Map<String, Identifier> EFFECT_SPRITES = new HashMap<>();

    private final EffectExpiry expiry = new EffectExpiry();
    private List<EffectExpiry.Row> displayed = List.of();
    private Language language;
    private List<String> configured = List.of();
    private final Set<String> included = new HashSet<>();

    private static StatusAlertFeature instance;
    /** The registered singleton, for the world-join reset mixin. */
    public static StatusAlertFeature get() { return instance; }

    @Override public String id() { return ID; }

    @Override
    public void onRegister() {
        instance = this;
    }

    @Override
    public void onTick(Minecraft client) {
        AuroraConfig cfg = AuroraConfig.get();
        if (client == null || client.player == null || !cfg.effectExpiryAlertEnabled
                || cfg.effectExpiryIncludedEffects.isEmpty()) {
            resetSession();
            return;
        }
        var activeEffects = client.player.getActiveEffects();
        if (activeEffects.isEmpty() && displayed.isEmpty()) {
            expiry.clear();
            return;
        }
        // Settings edit the same list in place. Compare its contents before reusing the lookup set.
        if (!configured.equals(cfg.effectExpiryIncludedEffects)) {
            configured = new ArrayList<>(cfg.effectExpiryIncludedEffects);
            included.clear();
            included.addAll(configured);
        }

        for (MobEffectInstance effect : activeEffects) {
            if (effect.isInfiniteDuration()) continue;
            String id = effectId(effect);
            if (id == null) continue;
            if (included.contains(id) && expiry.observe(id, effect.getEffect().value().getDescriptionId(),
                    effect.getDuration(), cfg.effectExpiryThresholdSeconds)) {
                AlertManager.playAlertSound();
            }
        }
        var rows = expiry.finishTick();
        var currentLanguage = Language.getInstance();
        if (rows == displayed && language == currentLanguage) return;
        language = currentLanguage;
        displayed = rows;
        List<AlertHudState.EffectRow> hud = new ArrayList<>(rows.size());
        for (var row : rows) {
            String name = Component.translatable(row.translationKey()).getString();
            hud.add(new AlertHudState.EffectRow(row.id(), effectSprite(row.id()),
                    name.isEmpty() ? "Effect" : name, row.secondsLeft()));
        }
        AlertHudState.setEffectRows(hud);
    }

    private static String effectId(MobEffectInstance instance) {
        MobEffect effect = instance.getEffect().value();
        String cached = EFFECT_IDS.get(effect);
        if (cached != null) return cached.isEmpty() ? null : cached;
        var key = instance.getEffect().unwrapKey();
        String id = key.isPresent() ? key.get().identifier().toString() : MISSING_ID;
        EFFECT_IDS.put(effect, id);
        return id.isEmpty() ? null : id;
    }

    /** The vanilla 18×18 status-effect sprite in the GUI atlas: {@code <ns>:mob_effect/<path>}. */
    private static Identifier effectSprite(String effectId) {
        Identifier cached = EFFECT_SPRITES.get(effectId);
        if (cached != null) return cached;
        Identifier loc = Identifier.parse(effectId);
        Identifier sprite = Identifier.fromNamespaceAndPath(loc.getNamespace(), "mob_effect/" + loc.getPath());
        EFFECT_SPRITES.put(effectId, sprite);
        return sprite;
    }

    /** Forgets every latched effect and clears the rows (world join / respawn). */
    public void resetSession() {
        if (displayed.isEmpty()) return;
        expiry.clear();
        displayed = List.of();
        AlertHudState.setEffectRows(List.of());
    }
}
