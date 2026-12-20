package com.aurora.client.config;

import com.aurora.client.config.profile.PortableProfile;
import com.aurora.client.config.profile.Profile;
import com.aurora.client.config.profile.ProfileFieldSet;
import com.aurora.client.config.profile.ProfileSettings;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.*;

class FeatureSettingsTest {
    @Test void sliderBindingsDefaultsAndSharedProfilesAgree() throws Exception {
        var defaults = AuroraConfig.defaults();
        var config = new AuroraConfig();
        for (var setting : Stream.concat(CrosshairSettings.SLIDERS.stream(), MemorySettings.SLIDERS.stream()).toList()) {
            var field = AuroraConfig.class.getField(setting.field());
            assertTrue(ProfileFieldSet.isProfileScoped(setting.field()));
            assertTrue(setting.accepts(setting.get(defaults)), setting.field());
            for (int limit : List.of(setting.min(), setting.max())) {
                setting.set(config, limit);
                assertEquals(limit, field.getInt(config));
                assertEquals(limit, setting.get(config));
                var profile = new Profile();
                PortableProfile.overlay(share(setting, limit), profile);
                assertEquals(limit, profile.fields.get(setting.field()).getAsInt());
            }
            for (Number invalid : List.of(setting.min() - 1, setting.max() + 1, setting.min() + .5, 4294967297L))
                assertThrows(IllegalArgumentException.class, () -> PortableProfile.overlay(share(setting, invalid), new Profile()));
            if (setting.step() > 1)
                assertThrows(IllegalArgumentException.class, () -> PortableProfile.overlay(share(setting, setting.min() + 1), new Profile()));
        }
    }

    private static String share(IntSetting setting, Number value) {
        return "Aurora-1:{\"" + setting.field() + "\":" + value + "}";
    }

    @Test void ownershipSwitchesCannotBeOverwrittenByAProfile() throws Exception {
        var config = new AuroraConfig();
        for (var setting : List.of(ProfileSettings.CONTROLS, ProfileSettings.PACKS)) {
            assertFalse(ProfileFieldSet.isProfileScoped(setting.field()));
            boolean original = setting.enabled(config);
            setting.toggle(config);
            assertEquals(!original, AuroraConfig.class.getField(setting.field()).getBoolean(config));
        }
    }
}
