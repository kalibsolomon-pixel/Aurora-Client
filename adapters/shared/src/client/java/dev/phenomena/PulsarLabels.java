package dev.phenomena;

import com.aurora.client.util.StreamerMode;
import dev.phenomena.analytics.Format;
import dev.phenomena.combat.fights.FightRecord;
import java.util.UUID;

/** Display only. A historical opponent may no longer be in the current world's player list. */
public final class PulsarLabels {
  private PulsarLabels() {}

  public static String opponent(FightRecord fight) {
    if (!StreamerMode.hideOtherNames()) return Format.opponent(fight.opponentLabel(), fight.opponent());
    String id = fight.opponent();
    UUID uuid = null;
    if (id != null && id.length() == 36) {
      try {
        uuid = UUID.fromString(id);
      } catch (IllegalArgumentException ignored) {
        // Older recordings and announcement-only results may use a text identifier.
      }
    }
    return StreamerMode.opponentDisplayName(uuid);
  }
}
