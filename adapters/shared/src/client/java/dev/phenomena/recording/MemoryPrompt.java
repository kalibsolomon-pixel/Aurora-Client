package dev.phenomena.recording;

import com.aurora.client.adapter.NativeUi;
import com.aurora.client.config.AuroraConfig;
import com.aurora.client.memory.MemoryClips;
import com.aurora.client.memory.MemoryNotices;
import com.aurora.client.pulsar.PulsarMemory;
import dev.phenomena.PhenomenaClient;
import dev.phenomena.analytics.Format;
import dev.phenomena.combat.fights.FightRecord;
import dev.phenomena.combat.tracking.ClientCapture;
import java.util.LinkedHashMap;
import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.HoverEvent;

/**
 * Offers in chat to save a finished fight as a Memory clip. The clip is cut as the fight ends, from
 * just before it began, and held until its Save link is clicked, a newer fight pushes it out or the
 * offer expires; saving later therefore still keeps the whole fight and its real time. The link runs
 * a local client command, so clicking it sends nothing to the server.
 */
public final class MemoryPrompt {
  static final long OFFER_MILLIS = 5 * 60_000L;
  static final int OFFERS = 2;

  private record Offer(MemoryClips.Held clip, String name, long at) {}

  /** Client-thread confined, oldest first. */
  private static final LinkedHashMap<String, Offer> OFFERED = new LinkedHashMap<>();

  /** Recently saved offers, so a second click says so; client-thread confined. */
  private static final java.util.Set<String> SAVED =
      java.util.Collections.newSetFromMap(
          new LinkedHashMap<>() {
            @Override
            protected boolean removeEldestEntry(java.util.Map.Entry<String, Boolean> eldest) {
              return size() > 16;
            }
          });

  private MemoryPrompt() {}

  /**
   * Offers to save {@code f} when the setting and Memory are on, it was a fight against a player or
   * a manual session, and someone was hit.
   */
  public static void fightEnded(FightRecord f) {
    var mc = Minecraft.getInstance();
    if (!PhenomenaClient.config.memoryPrompt
        || !AuroraConfig.get().memoryEnabled
        || mc.player == null
        || mc.level == null) return;
    var s = f.statistics();
    if (s.hits == 0 && s.incoming == 0) return;
    if (!f.manual() && !ClientCapture.isPlayer(f.opponent())) return;
    var held =
        MemoryClips.hold(mc, PulsarMemory.fightClipMs(f.startEpochMillis(), System.currentTimeMillis()));
    if (held == null) return;
    String name = f.manual() ? "manual session" : "vs " + Format.opponent(f.opponentLabel(), f.opponent());
    OFFERED.put(f.id(), new Offer(held, name, System.currentTimeMillis()));
    while (OFFERED.size() > OFFERS) release(OFFERED.keySet().iterator().next());
    NativeUi.chat(mc).addClientSystemMessage(message(f, held.durationMs()));
  }

  private static Component message(FightRecord f, long durationMs) {
    String what =
        f.manual()
            ? "Manual session ended."
            : "Fight vs " + Format.opponent(f.opponentLabel(), f.opponent()) + " ended: "
                + Format.result(f) + ".";
    var save =
        Component.literal("[Save]")
            .withStyle(
                style ->
                    style
                        .withColor(ChatFormatting.GREEN)
                        .withUnderlined(true)
                        .withClickEvent(new ClickEvent.RunCommand("/pulsar save-memory " + f.id()))
                        .withHoverEvent(
                            new HoverEvent.ShowText(
                                Component.literal(
                                    "Saves "
                                        + MemoryNotices.duration(durationMs)
                                        + " to Memory's library, from just before the fight to its"
                                        + " end. Offered for 5 minutes."))));
    return Component.literal("[Pulsar] " + what + " Save it as a Memory clip? ").append(save);
  }

  /** The Save link: writes the held clip, named after the fight. */
  public static int save(String id) {
    expire();
    var offer = OFFERED.remove(id);
    if (offer == null) {
      PhenomenaClient.notice(
          SAVED.contains(id)
              ? "That fight is already saved in Memory's library."
              : "That fight can no longer be saved. Offers last 5 minutes and only the two newest"
                  + " are kept.");
      return 0;
    }
    SAVED.add(id);
    MemoryClips.save(offer.clip(), offer.name());
    return 1;
  }

  /** Lets go of offers that expired, or all of them when the setting, Pulsar or Memory is off. */
  public static void expire() {
    if (OFFERED.isEmpty()) return;
    boolean off =
        !PhenomenaClient.config.memoryPrompt
            || !AuroraConfig.get().pulsarEnabled
            || !AuroraConfig.get().memoryEnabled;
    long now = System.currentTimeMillis();
    for (var it = OFFERED.entrySet().iterator(); it.hasNext(); ) {
      var offer = it.next().getValue();
      if (off || now - offer.at() > OFFER_MILLIS) {
        it.remove();
        MemoryClips.release(offer.clip());
      }
    }
  }

  private static void release(String id) {
    var offer = OFFERED.remove(id);
    if (offer != null) MemoryClips.release(offer.clip());
  }
}
