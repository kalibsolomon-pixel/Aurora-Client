package com.aurora.client.screen;

import com.aurora.client.config.profile.ProfileManager;
import com.aurora.client.config.profile.PortableProfile;
import net.minecraft.client.Minecraft;

final class ProfileSharing {
    private ProfileSharing() {}
    private static final ProfileManager profiles = ProfileManager.getInstance();
    private static PortableProfile.Section scope = PortableProfile.Section.ALL;
    private static ProfileManager.Revision revision;
    private static ProfileManager.Preview selection;
    private static int historyRequest, previewRequest;
    static String history = "Browse saved versions";
    static String changes = "Choose a profile to compare";
    static String warnings = "No profile selected";

    static {
        profiles.onProfileApplied(name -> {
            historyRequest++;
            pending = null;
            previewRequest++;
            revision = null;
            history = "Browse saved versions";
            selection = null;
            warnings = "No profile selected";
            changes = "Switched to " + name;
        });
    }

    private static ProfileManager.ImportReview pending;
    private static int difference;

    static void scopeNext() {
        pending = null;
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
                if (entries.get(i).sameEntry(revision)) {
                    index = (i + 1) % entries.size();
                    break;
                }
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

    static boolean canSwitch() { return selection != null; }

    static void activate() {
        var reviewed = selection;
        if (reviewed == null) return;
        selection = null;
        int ticket = ++previewRequest;
        profiles.switchPreview(reviewed, Minecraft.getInstance()::execute).thenAccept(ok -> {
            if (ticket == previewRequest && !ok) {
                changes = "Profile unavailable or changed. Preview again.";
                warnings = "No profile selected";
            }
        });
    }

    private static int next;
    static void preview() {
        var names = profiles.listProfileNames();
        int ticket = ++previewRequest;
        selection = null;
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
            selection = preview;
            var fields = preview.changed().stream().limit(6)
                    .map(key -> key.replaceAll("([a-z])([A-Z])", "$1 $2").toLowerCase(java.util.Locale.ROOT)).toList();
            int count = preview.changed().size();
            changes = preview.name() + " / " + count + (count == 1 ? " change" : " changes")
                    + (fields.isEmpty() ? "" : "  " + String.join(", ", fields));
            warnings = (missing.isEmpty() ? "No missing packs" : "Missing " + missing.getFirst())
                    + " / " + (conflicts.isEmpty() ? "No duplicate keys"
                    : conflicts.size() == 1 ? "Shared binding " + conflicts.getFirst()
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

    static boolean canConfirm() { return pending != null; }
    static boolean canBrowseImport() { return pending != null && pending.changes().size() > 1; }

    static void paste() {
        pending = null;
        try {
            pending = profiles.reviewImport(Minecraft.getInstance().keyboardHandler.getClipboard(), scope);
            difference = 0;
            status = pending.changes().size() + " changes. Create a copy to keep them.";
        } catch (RuntimeException e) {
            String reason = e.getMessage();
            status = reason != null && reason.matches("[a-zA-Z0-9]{1,48}")
                    ? "Invalid value for " + reason : "Invalid profile or clipboard";
        }
    }

    static String difference() {
        if (pending == null) return "Preview the clipboard first";
        var changes = pending.changes();
        if (changes.isEmpty()) return "Same as current settings";
        return (difference + 1) + "/" + changes.size() + " " + changes.get(difference);
    }

    static void nextDifference() {
        if (pending != null && !pending.changes().isEmpty())
            difference = (difference + 1) % pending.changes().size();
    }

    static void confirm() {
        if (pending == null) return;
        try {
            status = "Created " + profiles.confirmImport(pending);
            pending = null;
        } catch (RuntimeException e) {
            status = "Could not save the profile";
        }
    }
}
