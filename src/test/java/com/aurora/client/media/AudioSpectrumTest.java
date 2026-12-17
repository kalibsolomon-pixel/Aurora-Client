package com.aurora.client.media;

import com.aurora.client.config.AuroraConfig;
import com.aurora.client.config.profile.ProfileFieldSet;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class AudioSpectrumTest {
    private static int dominant(double hz) {
        AudioSpectrum spectrum = new AudioSpectrum(48000);
        for (int i = 0; i < 1024; i++) spectrum.sample(.5 * Math.sin(i * 2 * Math.PI * hz / 48000));
        long levels = spectrum.levels(System.nanoTime());
        int max = 0, index = -1;
        for (int i = 0; i < 16; i++) {
            int value = (int) (levels >>> (4 * i)) & 15;
            if (value > max) { index = i; max = value; }
        }
        assertEquals(0, spectrum.levels(System.nanoTime() + 200_000_000L));
        return index;
    }

    @Test void separatesBassMidAndTrebleAndDropsStaleSamples() {
        assertEquals(-1, dominant(0));
        assertEquals(2, dominant(141));
        assertEquals(8, dominant(1031.25));
        assertTrue(dominant(9000) >= 13);
    }

    @Test void desktopPermissionCannotComeFromAnImportedProfile() {
        var cfg = AuroraConfig.defaults();
        assertFalse(ProfileFieldSet.isProfileScoped("mediaDesktopSpectrum"));
        assertFalse(cfg.mediaDesktopSpectrum);
        cfg.mediaControlsEnabled = cfg.mediaNowPlayingHudEnabled = cfg.mediaHudSpectrum = true;
        assertFalse(MediaPlayback.wantsDesktop(cfg));
        cfg.mediaDesktopSpectrum = true;
        assertEquals(SystemMediaBridge.isWindows(), MediaPlayback.wantsDesktop(cfg));
        cfg.mediaLocalMusic = true;
        assertFalse(MediaPlayback.wantsDesktop(cfg));
        cfg.mediaLocalMusic = false;
        cfg.mediaNowPlayingHudEnabled = false;
        assertFalse(MediaPlayback.wantsDesktop(cfg));
        cfg.mediaNowPlayingHudEnabled = true;
        cfg.mediaHudSpectrum = false;
        assertFalse(MediaPlayback.wantsDesktop(cfg));
        cfg.mediaHudSpectrum = true;
        cfg.mediaControlsEnabled = false;
        assertFalse(MediaPlayback.wantsDesktop(cfg));
    }
}
