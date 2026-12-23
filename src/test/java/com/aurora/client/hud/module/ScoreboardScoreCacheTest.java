package com.aurora.client.hud.module;

import net.minecraft.SharedConstants;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.numbers.FixedFormat;
import net.minecraft.network.chat.numbers.NumberFormat;
import net.minecraft.network.chat.numbers.StyledFormat;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.scores.PlayerScoreEntry;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** Servers often leave the score value alone and send new text through the row's own number format. */
class ScoreboardScoreCacheTest {
    private static NumberFormat objective;

    @BeforeAll static void bootstrap() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
        objective = StyledFormat.SIDEBAR_DEFAULT;
    }

    @Test void newRowTextWithTheSameValueIsNotServedFromTheCache() {
        assertFalse(unchanged(row(1, text("Kills: 4")), row(1, text("Kills: 5"))));
        assertFalse(unchanged(row(1, null), row(1, text("Kills: 5"))));
        assertFalse(unchanged(row(1, text("Kills: 5")), row(1, null)));
        assertFalse(unchanged(row(1, null), row(2, null)));
    }

    @Test void unchangedRowsStayCached() {
        assertTrue(unchanged(row(1, null), row(1, null)));
        assertTrue(unchanged(row(1, text("Kills: 5")), row(1, text("Kills: 5"))));
    }

    @Test void cachedFormatIsTheOneMinecraftDraws() {
        for (var entry : new PlayerScoreEntry[]{row(7, null), row(7, text("Kills: 5"))})
            assertEquals(entry.formatValue(objective), ScoreboardModule.aurora$rowFormat(entry, objective).format(7));
    }

    private static boolean unchanged(PlayerScoreEntry before, PlayerScoreEntry now) {
        return ScoreboardModule.aurora$scoreUnchanged(
                now.value(), ScoreboardModule.aurora$rowFormat(now, objective),
                before.value(), ScoreboardModule.aurora$rowFormat(before, objective));
    }

    private static PlayerScoreEntry row(int value, NumberFormat override) {
        return new PlayerScoreEntry("player", value, null, override);
    }

    private static NumberFormat text(String text) { return new FixedFormat(Component.literal(text)); }
}
