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
 * Offers in chat to save a finished fight as a Memory clip. The clip runs from just before the
 * fight began to 1 s after its last action (a manual session's end is when it was ended). It is cut
 * as soon as that moment has passed, ending early when the fight was filed later, and held until its
 * Save link is clicked, a newer fight pushes it out or the offer expires; saving later therefore
 * still keeps the whole fight and its real time. The link runs a local client command, so clicking it
 * sends nothing to the server.
 */
public final class MemoryPrompt {
  static final long OFFER_MILLIS = 5 * 60_000L;
  static final int OFFERS = 2;

  private record Offer(MemoryClips.Held clip, String name, long at) {}

  /** A fight whose clip ends in the future (a manual session just ended), cut at {@code endMillis}. */
  private record Due(FightRecord fight, long endMillis) {}

  /** Client-thread confined. */
  private static final java.util.ArrayDeque<Due> DUE = new java.util.ArrayDeque<>();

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
    long now = System.currentTimeMillis();
    long last = f.manual() ? -1 : PulsarMemory.lastActionNanos(f.events());
    // Events are on capture's clock; the gap since the last action places it on the wall clock.
    long ended = last < 0 ? now : now - Math.max(0, ClientCapture.now() - last) / 1_000_000;
    long end = ended + PulsarMemory.TAIL_MS;
    if (end > now) DUE.add(new Due(f, end));
    else offer(f, end, now);
  }

  /** Cuts the clip of {@code f} ending at {@code endMillis} and posts its offer. */
  private static void offer(FightRecord f, long endMillis, long now) {
    var mc = Minecraft.getInstance();
    if (mc.player == null || mc.level == null) return;
    var held =
        MemoryClips.hold(mc, PulsarMemory.fightClipMs(f.startEpochMillis(), now), now - endMillis);
    if (held == null) return;
    String name = f.manual() ? "manual session" : "vs " + Format.opponent(f.opponentLabel(), f.opponent());
    release(f.id());
    OFFERED.put(f.id(), new Offer(held, name, now));
    while (OFFERED.size() > OFFERS) release(OFFERED.keySet().iterator().next());
    NativeUi.chat(mc).addClientSystemMessage(message(f, held.durationMs()));
  }

  private static Component message(FightRecord f, long durationMs) {
    String what =
        f.manual()
            ? "Manual session ended."
            : "Fight vs "
                + Format.opponent(f.opponentLabel(), f.opponent())
                + switch (f.outcome()) {
                  case WIN -> " ended: Win.";
                  case LOSS -> " ended: Loss.";
                  case DRAW -> " ended: Draw.";
                  default -> " ended.";
                };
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
                                        + " to Memory's library, from just before the fight to 1 s"
                                        + " after it ended. Offered for 5 minutes."))));
    return Component.literal("[Pulsar] " + what + " Save it as a Memory clip? ").append(save);
  }

  /** Dashboard and chat share the same expiring offer, without pinning another copy. */
  public static boolean available(String id) {
    var offer = OFFERED.get(id);
    return offer != null && !off() && System.currentTimeMillis() - offer.at() <= OFFER_MILLIS;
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

  /** Each client tick: cuts clips whose end has passed, then lets go of expired offers. */
  public static void tick() {
    if (DUE.isEmpty() && OFFERED.isEmpty()) return;
    boolean off = off();
    long now = System.currentTimeMillis();
    while (!DUE.isEmpty() && (off || now >= DUE.peekFirst().endMillis())) {
      var due = DUE.removeFirst();
      if (!off) offer(due.fight(), due.endMillis(), now);
    }
    expire();
  }

  private static boolean off() {
    return !PhenomenaClient.config.memoryPrompt
        || !AuroraConfig.get().pulsarEnabled
        || !AuroraConfig.get().memoryEnabled;
  }

  /** Lets go of offers that expired, or all of them when the setting, Pulsar or Memory is off. */
  private static void expire() {
    if (OFFERED.isEmpty()) return;
    boolean off = off();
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
