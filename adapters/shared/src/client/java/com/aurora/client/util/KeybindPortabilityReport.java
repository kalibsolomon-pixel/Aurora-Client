package com.aurora.client.util;

import com.aurora.client.adapter.NativeUi;
import com.aurora.client.config.AuroraConfig;
import com.aurora.client.config.KeybindPortability;
import com.aurora.client.config.profile.ProfileManager;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;

import java.util.ArrayList;
import java.util.List;

/** Collects warnings only when requested by Settings or a diagnostics report. */
public final class KeybindPortabilityReport {
    private KeybindPortabilityReport() {}

    public static List<String> warnings(boolean includeProfileNames) {
        List<String> warnings = new ArrayList<>();
        AuroraKeybinds.forEach((mapping, binding) ->
                add(warnings, Component.translatable(mapping.getName()).getString(), binding));
        for (Integer key : AuroraConfig.get().keystrokesExtraKeys) {
            if (key != null) add(warnings, "Keystrokes extra key", key);
        }
        ProfileManager.getInstance().hotkeys().forEach((name, binding) ->
                add(warnings, includeProfileNames ? "Profile " + name : "Profile hotkey", binding));
        return warnings;
    }

    private static void add(List<String> warnings, String label, int binding) {
        String warning = KeybindPortability.check(binding).warning();
        if (warning == null) return;
        warnings.add(label + " (" + KeyCombo.prefix(KeyCombo.modifiers(binding))
                + "scancode " + KeyCombo.key(binding) + "): " + warning);
    }

    public static void checkAndCopy() {
        Minecraft mc = Minecraft.getInstance();
        List<String> warnings = warnings(true);
        if (warnings.isEmpty()) {
            NativeUi.addSystemToast(mc, Component.literal("Key portability"),
                    Component.literal("All saved keys are supported on the three Minecraft versions."));
            return;
        }
        mc.keyboardHandler.setClipboard("Keybind portability\n- " + String.join("\n- ", warnings));
        NativeUi.addSystemToast(mc, Component.literal("Key portability warnings copied"),
                Component.literal(warnings.size() + " saved bindings are unavailable on one or more versions."));
    }
}
