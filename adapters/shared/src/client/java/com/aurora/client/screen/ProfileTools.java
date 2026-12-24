package com.aurora.client.screen;

import com.aurora.client.config.profile.ProfileManager;
import com.aurora.client.config.profile.ServerPatternMatcher;
import com.aurora.client.config.profile.StarterProfile;
import com.aurora.client.health.FeatureHealth;
import com.aurora.client.util.KeybindConflictLookup;
import net.minecraft.client.Minecraft;
import java.util.ArrayList;

final class ProfileTools {
    private ProfileTools() {}
    private static final ProfileManager profiles = ProfileManager.getInstance();
    enum Goal {
        PVP("PvP", "Crosshair, hitboxes, saturation, armor and effects"),
        SMP("SMP", "Minimap, World Map, waypoints, saturation and armor alerts"),
        RECORDING("Recording", "Memory with manual recording. Auto-recording stays off."),
        PERFORMANCE("Performance", "Minimal HUD with FPS. Machine settings stay unchanged.");

        final String title, outcome;
        Goal(String title, String outcome) { this.title = title; this.outcome = outcome; }
    }

    static Goal goal = Goal.PVP;
    static String created;
    static String guidance = "Choose a goal or keep your current settings.";

    static void choose(Goal value) {
        goal = value;
        created = null;
        guidance = "Create a copy to try this setup.";
    }

    static void setup() {
        try {
            created = switch (goal) {
                case PVP -> profiles.createStarter(StarterProfile.PVP);
                case SMP -> profiles.createStarter(StarterProfile.SMP);
                default -> profiles.createGuided(goal == Goal.RECORDING);
            };
            guidance = "Created " + created + " · inactive";
        } catch (RuntimeException e) {
            created = null;
            guidance = "Could not create profile";
        }
    }

    static void switchNow() {
        String name = created;
        if (name == null) return;
        created = null;
        guidance = "Switching to " + name;
        profiles.switchAsync(name, Minecraft.getInstance()::execute).whenCompleteAsync((ok, failure) ->
                guidance = Boolean.TRUE.equals(ok) ? "Using " + name : "Could not switch to " + name,
                Minecraft.getInstance()::execute);
    }

    static String rule = "Join a server to assign a profile";
    static { profiles.onProfileApplied(name -> rule = "Assign the current server to " + name); }
    static void bindServer() {
        var server = Minecraft.getInstance().getCurrentServer();
        if (server == null) { rule = "Join a multiplayer server first"; return; }
        String normalized = ServerPatternMatcher.normalizeServerAddress(server.ip);
        if (normalized.isEmpty()) { rule = "Server address unavailable"; return; }
        String name = profiles.currentProfile();
        String existing = profiles.matchProfileForServer(server.ip);
        if (existing != null) { rule = "Already assigned to " + existing; return; }
        var rules = new ArrayList<>(profiles.servers(name));
        rules.add(normalized);
        rule = profiles.setServers(name, rules) ? "Assigned to " + name : "Could not save rule";
    }

    private static ProfileManager.Revision backup;
    private static int next, request;
    static String recovery = "Choose a local backup";
    static String issues = "Run a check";
    static String conflicts = "Run a check";

    static void inspect() {
        var affected = new java.util.LinkedHashSet<>(FeatureHealth.affectedFeatures());
        affected.addAll(com.aurora.client.health.CrashQuarantine.quarantinedFeatures());
        var labels = new ArrayList<String>();
        for (String id : affected) {
            var feature = com.aurora.client.feature.FeatureCatalog.feature(id);
            labels.add(feature == null ? id : feature.name());
        }
        int general = FeatureHealth.generalIssues().size();
        if (general > 0) labels.add(general + " general issues");
        issues = labels.isEmpty() ? "No affected features" : String.join(", ", labels);
        var keys = new ArrayList<String>();
        profiles.hotkeys().forEach((name, key) -> {
            if (!KeybindConflictLookup.conflictsForProfile(name, key).isEmpty()) keys.add(name);
        });
        conflicts = keys.isEmpty() ? "No profile hotkey conflicts" : String.join(", ", keys);
    }

    static void browse() {
        var names = profiles.listProfileNames();
        if (names.isEmpty()) return;
        int ticket = ++request;
        String name = names.get(Math.floorMod(next++, names.size()));
        backup = null;
        recovery = "Checking " + name;
        profiles.backup(name).whenCompleteAsync((entry, error) -> {
            if (ticket != request) return;
            backup = entry;
            recovery = entry == null ? name + " has no readable backup" : name + String.format(" / %1$tm/%1$td %1$tR", entry.time());
        }, Minecraft.getInstance()::execute);
    }

    static boolean hasBackup() { return backup != null; }

    static void restore() {
        if (backup == null) { recovery = "Select a backup first"; return; }
        try { recovery = "Created " + profiles.restoreCopy(backup); }
        catch (RuntimeException e) { recovery = "Could not restore backup"; }
        backup = null;
    }
}
