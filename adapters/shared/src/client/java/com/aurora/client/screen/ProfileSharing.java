package com.aurora.client.screen;

import com.aurora.client.config.profile.ProfileManager;
import net.minecraft.client.Minecraft;

final class ProfileSharing {
    private ProfileSharing() {}
    static String status = "Imports create a new profile";

    static void copy() {
        try {
            String text = ProfileManager.getInstance().exportActive();
            if (text.length() > 131072) {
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
            status = "Created " + ProfileManager.getInstance().importCopy(Minecraft.getInstance().keyboardHandler.getClipboard());
        } catch (RuntimeException e) {
            status = "Invalid profile or clipboard";
        }
    }
}
