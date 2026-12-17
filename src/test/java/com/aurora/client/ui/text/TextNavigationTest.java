package com.aurora.client.ui.text;

import com.aurora.client.config.AuroraConfig;
import com.aurora.client.config.profile.ProfileFieldSet;
import com.aurora.client.feature.FeatureCatalog;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class TextNavigationTest {
    @Test void eachExtendedCharacterIsOneStepInBothDirections() {
        for (String cluster : new String[]{"e\u0301", "\u0628\u0650", "\ud83d\ude00", "\ud83c\uddef\ud83c\uddf5",
                "\ud83d\udc69\ud83c\udffd\u200d\ud83d\udcbb", "1\ufe0f\u20e3"}) {
            String text = "a" + cluster + "!";
            int end = text.length() - 1;
            assertEquals(end, TextNavigation.move(text, 1, 1), cluster);
            assertEquals(1, TextNavigation.move(text, end, -1), cluster);
            for (int i = 2; i < end; i++) assertEquals(end, TextNavigation.snap(text, i), cluster);
            assertEquals(end, TextNavigation.move(text, 0, 2));
            assertEquals(1, TextNavigation.move(text, text.length(), -2));
        }
    }

    @Test void boundedMovesAndEmptyFields() {
        assertEquals(0, TextNavigation.move("", 0, -1));
        assertEquals(0, TextNavigation.move("", 0, 1));
        assertEquals(3, TextNavigation.move("abc", 1, 5));
        assertEquals(0, TextNavigation.move("abc", 1, -5));
        assertEquals(1, TextNavigation.move("abc", 1, 0));
        assertEquals(0, TextNavigation.word("", 0, 1));
        assertEquals(0, TextNavigation.word("   ", 3, -1));
        assertEquals(new TextNavigation.Range(0, 0), TextNavigation.selection("", 0));
    }

    @Test void wordJumpsHandlePunctuationAndUnicodeSpaces() {
        String text = "one,\u00a0 two\u3000three";
        assertEquals(3, TextNavigation.word(text, 0, 1));
        assertEquals(6, TextNavigation.word(text, 3, 1));
        assertEquals(10, TextNavigation.word(text, 6, 1));
        assertEquals(3, TextNavigation.word(text, 10, -2));
        assertEquals(0, TextNavigation.word(text, 2, -1));
        assertEquals(new TextNavigation.Range(6, 9), TextNavigation.selection(text, 6));
        assertEquals(new TextNavigation.Range(10, 15), TextNavigation.selection(text, 15));
    }

    @Test void doubleClickAndWordDeletionKeepJoinedEmojiWhole() {
        String emoji = "\ud83d\udc69\ud83c\udffd\u200d\ud83d\udcbb";
        String text = "x " + emoji + " y";
        int end = 2 + emoji.length();
        for (int i = 2; i < end; i++) {
            assertEquals(new TextNavigation.Range(2, end), TextNavigation.selection(text, i));
        }
        assertEquals(2, TextNavigation.word(text, end + 1, -1));
        assertEquals(end + 1, TextNavigation.word(text, 2, 1));
    }

    @Test void newPreferencesAreOptInAndStayWithTheMachine() {
        for (var config : new AuroraConfig[]{new AuroraConfig(), AuroraConfig.defaults()}) {
            assertFalse(config.textEditingUndo);
            assertFalse(config.textEditingUnicode);
            assertFalse(config.startupChime);
            assertEquals(AuroraConfig.ArmorAlertSoundChoice.PLING, config.startupChimeSound);
        }
        for (var key : new String[]{"textEditingUndo", "textEditingUnicode", "startupChime", "startupChimeSound"}) {
            assertTrue(ProfileFieldSet.EXCLUDED.contains(key));
        }
        var binding = FeatureCatalog.mixin("TextEditingMixin");
        assertNotNull(binding.standDownReason("modernui"::equals));
        assertNull(binding.standDownReason("sodium"::equals));
    }
}
