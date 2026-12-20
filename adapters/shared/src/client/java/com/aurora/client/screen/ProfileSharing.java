package com.aurora.client.screen;

import com.aurora.client.config.profile.ProfileManager;
import com.aurora.client.config.profile.PortableProfile;
import net.minecraft.client.Minecraft;

final class ProfileSharing {
    private ProfileSharing() {}
    private static final ProfileManager profiles = ProfileManager.getInstance();
    private static PortableProfile.Section scope = PortableProfile.Section.ALL;
    private static ProfileManager.Revision revision;
    private static String previewName;
    private static int historyRequest, previewRequest;
    static String history = "Browse saved versions";
    static String changes = "Choose a profile to compare";
    static String warnings = "No profile selected";

    static {
        profiles.onProfileApplied(name -> {
            historyRequest++;
            previewRequest++;
            revision = null;
            history = "Browse saved versions";
            previewName = null;
            warnings = "No profile selected";
            changes = "Active profile changed";
        });
    }

    static void scopeNext() {
        var values = PortableProfile.Section.values();
        scope = values[(scope.ordinal() + 1) % values.length];
        status = "Ready to copy or import";
    }

    static String scope() { return scope.label(); }

    static void browse() {
        int ticket = ++historyRequest;
        history = "Reading local history";
        profiles.revisions().whenCompleteAsync((entries, error) -> {
            if (ticket != historyRequest) return;
            if (error != null || entries.isEmpty()) {
                history = error == null ? "No saved versions" : "History unavailable";
                revision = null;
                return;
            }
            int index = 0;
            for (int i = 0; i < entries.size(); i++)
                if (revision != null && revision.time() == entries.get(i).time()) index = (i + 1) % entries.size();
            revision = entries.get(index);
            history = (index + 1) + " of " + entries.size() + "   " + revision.name()
                    + String.format("   %1$tm/%1$td %1$tR", revision.time());
        }, Minecraft.getInstance()::execute);
    }

    static boolean canRestore() { return revision != null; }

    static void restore() {
        if (revision == null) return;
        try { history = "Created " + profiles.restoreCopy(revision); }
        catch (RuntimeException e) { history = "Could not restore version"; }
        revision = null;
    }

    static boolean canSwitch() { return previewName != null; }

    static void activate() {
        String name = previewName;
        if (name == null) return;
        previewName = null;
        profiles.switchAsync(name, Minecraft.getInstance()::execute).thenAccept(ok ->
                changes = ok ? "Switched to " + name : "Profile unavailable");
    }

    private static int next;
    static void preview() {
        var names = profiles.listProfileNames();
        int ticket = ++previewRequest;
        previewName = null;
        if (names.size() < 2) {
            changes = "Create a second profile first";
            warnings = "No profile selected";
            return;
        }
        String name = names.get(Math.floorMod(next++, names.size()));
        if (name.equals(profiles.currentProfile())) name = names.get(Math.floorMod(next++, names.size()));
        var mc = Minecraft.getInstance();
        changes = "Comparing " + name;
        warnings = "Checking packs and controls";
        profiles.preview(name).whenCompleteAsync((preview, error) -> {
            if (ticket != previewRequest) return;
            if (error != null) {
                changes = "Could not read profile";
                warnings = "Check the profile file";
                return;
            }
            var available = new java.util.HashSet<>(mc.getResourcePackRepository().getAvailableIds());
            var missing = com.aurora.client.modrinth.PackUpdater.replacements().resolve(preview.packs(), available)
                    .stream().filter(id -> !available.contains(id)).toList();
            var conflicts = com.aurora.client.util.KeybindConflictLookup.preview(preview);
            previewName = preview.name();
            var fields = preview.changed().stream().limit(6)
                    .map(key -> key.replaceAll("([a-z])([A-Z])", "$1 $2").toLowerCase(java.util.Locale.ROOT)).toList();
            changes = preview.name() + " / " + preview.changed().size() + " changes  " + String.join(", ", fields);
            warnings = (missing.isEmpty() ? "No missing packs" : "Missing " + missing.getFirst())
                    + " / " + (conflicts.isEmpty() ? "No duplicate keys"
                    : conflicts.size() + " shared bindings including " + conflicts.getFirst());
        }, mc::execute);
    }

    static String status = "Imports create a new profile";

    static void copy() {
        try {
            String text = profiles.exportActive(scope);
            if (text.length() > PortableProfile.MAX_LENGTH) {
                status = "Profile exceeds the sharing limit";
                return;
            }
            Minecraft.getInstance().keyboardHandler.setClipboard(text);
            status = "Profile copied";
        } catch (RuntimeException e) {
            status = "Could not copy profile";
        }
    }

    static void paste() {
        try {
            status = "Created " + profiles.importCopy(Minecraft.getInstance().keyboardHandler.getClipboard(), scope);
        } catch (RuntimeException e) {
            status = "Invalid profile or clipboard";
        }
    }
}
