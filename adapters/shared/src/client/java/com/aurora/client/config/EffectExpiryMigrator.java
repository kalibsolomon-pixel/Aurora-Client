package com.aurora.client.config;

import com.aurora.client.AuroraClient;
import com.aurora.client.config.profile.ProfileManager;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.world.effect.MobEffect;
import org.slf4j.Logger;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/**
 * One-way, one-shot migration flipping the per-effect Effect-Expiry alert
 * from the exclusion-set model the feature first shipped with
 * ({@link AuroraConfig#effectExpiryExcludedEffects} — absent = alert) to
 * the inclusion-list model ({@link AuroraConfig#effectExpiryIncludedEffects}
 * — present = alert, the {@code ItemScaleSetting} search-then-add list).
 *
 * <p>Semantics, so nobody's actual alert behavior changes on upgrade:
 * <ul>
 *   <li><b>Config with prior data</b> (an aurora.json existed at load):
 *       inclusion := every registered effect NOT in the legacy exclusion
 *       set. An empty legacy set (the overwhelming case — the exclusion
 *       feature's own default) yields every effect, exactly what alerted
 *       before; a curated exclusion set yields precisely the complement,
 *       what was still alerting.</li>
 *   <li><b>Genuinely fresh config</b> (no file at load): the inclusion
 *       list stays empty — the new paradigm's actual default, fine for new
 *       installs because there is no prior behavior to preserve.</li>
 * </ul>
 *
 * <p>Run before loading profiles, so a default profile created from an
 * existing config captures the migrated list. Profiles with legacy data are
 * migrated independently when applied, using the effect IDs supplied here.
 */
public final class EffectExpiryMigrator {
    private EffectExpiryMigrator() {}

    public static void runOnce() {
        ProfileManager.getInstance().setRegisteredEffectIds(EffectExpiryMigrator::registeredEffectIds);
        AuroraConfig cfg = AuroraConfig.get();
        if (cfg.migratedEffectExpiryExclusions) return;
        Logger log = AuroraClient.LOGGER;
        try {
            if (AuroraConfig.loadedFromDisk()) {
                Set<String> legacy = cfg.effectExpiryExcludedEffects;
                List<String> inclusion = registeredEffectIds().stream().filter(id -> !legacy.contains(id)).toList();
                int before = cfg.effectExpiryIncludedEffects.size();
                for (String id : inclusion) {
                    if (!cfg.effectExpiryIncludedEffects.contains(id)) {
                        cfg.effectExpiryIncludedEffects.add(id);
                    }
                }
                log.info("[Aurora] migrated effect-expiry alerts to the inclusion list: {} effects alert "
                                + "(legacy exclusion set had {}), {} pre-existing entries kept",
                        inclusion.size(), legacy.size(), before);
            } else {
                log.info("[Aurora] fresh config: effect-expiry inclusion list starts empty (no prior behavior to preserve)");
            }
        } catch (Throwable t) {
            log.warn("[Aurora] effect-expiry migration failed; keeping the inclusion list as loaded", t);
        }
        cfg.migratedEffectExpiryExclusions = true;
        try {
            AuroraConfig.save();
        } catch (Throwable t) {
            log.warn("[Aurora] failed to save config after effect-expiry migration", t);
        }
    }

    private static List<String> registeredEffectIds() {
        List<String> ids = new ArrayList<>();
        for (MobEffect effect : BuiltInRegistries.MOB_EFFECT) {
            Identifier key = BuiltInRegistries.MOB_EFFECT.getKey(effect);
            if (key != null) ids.add(key.toString());
        }
        return ids;
    }
}
