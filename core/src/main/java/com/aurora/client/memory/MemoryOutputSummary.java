package com.aurora.client.memory;

import java.util.ArrayList;

/** Labels for the final review and for queued snapshots, using resolved output settings. */
final class MemoryOutputSummary {
    private MemoryOutputSummary() {}

    static String video(MemoryExportSettings settings, MemoryExportPlan.Dimensions size) {
        int width = size.width(), height = size.height(), fps = settings.fps();
        if (settings.format() == MemoryExportPlan.Format.GIF) {
            int scaled = Math.min(width, MemoryExportPlan.GIF_MAX_WIDTH);
            height = Math.max(2, 2 * (int) Math.round((double) height * scaled / width / 2));
            width = scaled;
            fps = Math.min(fps, MemoryExportPlan.GIF_MAX_FPS);
        }
        return settings.format().label + " · " + width + "×" + height + " · " + fps + " fps";
    }

    static String visuals(MemoryExportSettings settings, MemoryEdits edits) {
        String players = edits.hides(MemoryLayer.PLAYERS) ? "Players hidden"
                : edits.hideOtherPlayers ? "Others hidden" : "Players shown";
        if (!edits.hiddenEntities.isEmpty()) players += " (" + edits.hiddenEntities.size() + " hidden)";
        return players + " · Nametags " + (edits.hideNametags ? "off" : "on")
                + " · Interface " + (settings.hud() ? "on" : "off")
                + " · Chat " + (settings.hud() && !edits.hides(MemoryLayer.CHAT) ? "on" : "off");
    }

    static String sound(MemoryExportSettings settings, MemoryEdits edits, boolean mic, boolean chat) {
        if (!settings.format().carriesAudio()) return "GIF is silent · Use a video format for sound";
        var tracks = new ArrayList<String>();
        if (settings.microphone() && mic) tracks.add("Mic " + edits.microphoneVolume + "%");
        if (settings.voiceChat() && chat) tracks.add("Voice chat " + edits.voiceVolume + "%");
        if (settings.gameAudio()) tracks.add("Game " + settings.gameVolume() + "%");
        if (tracks.isEmpty()) return "No audio tracks";
        if (settings.separateTracks()) tracks.add(settings.format() == MemoryExportPlan.Format.PNG ? "Separate WAVs" : "Separate tracks");
        return String.join(" · ", tracks);
    }
}
