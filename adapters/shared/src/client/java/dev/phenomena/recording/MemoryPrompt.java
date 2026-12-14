package dev.phenomena.recording;

import com.aurora.client.adapter.NativeUi;
import com.aurora.client.config.AuroraConfig;
import com.aurora.client.memory.MemoryClips;
import com.aurora.client.memory.MemoryNotices;
import com.aurora.client.pulsar.PulsarMemory;
import dev.phenomena.PhenomenaClient;
import dev.phenomena.PulsarLabels;
import dev.phenomena.analytics.Format;
import dev.phenomena.combat.fights.FightRecord;
import dev.phenomena.combat.tracking.ClientCapture;
import com.aurora.client.pulsar.ClipOffers;
import dev.phenomena.gui.Notices;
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
  private static final ClipOffers<MemoryClips.Held> OFFERS = new ClipOffers<>(MemoryClips::release);

  /** A fight whose clip ends in the future (a manual session just ended), cut at {@code endMillis}. */
  private record Due(FightRecord fight, long endMillis, long sessionGen) {}

  /** Client-thread confined. */
  private static final java.util.ArrayDeque<Due> DUE = new java.util.ArrayDeque<>();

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
    if (end > now) DUE.add(new Due(f, end, com.aurora.client.memory.MemoryRecorder.sessionGeneration()));
    else offer(f, end, now);
  }

  /** Cuts the clip of {@code f} ending at {@code endMillis} and posts its offer. */
  private static void offer(FightRecord f, long endMillis, long now) {
    var mc = Minecraft.getInstance();
    if (mc.player == null || mc.level == null) return;
    var held =
        MemoryClips.holdFight(mc, f.id(), PulsarMemory.fightClipMs(f.startEpochMillis(), now), now - endMillis);
    if (held == null) return;
    String name = f.manual() ? "manual session" : "vs " + Format.opponent(f.opponentLabel(), f.opponent());
    OFFERS.add(f.id(), held, name, now);
    NativeUi.chat(mc).addClientSystemMessage(message(f, held.durationMs()));
  }

  private static Component message(FightRecord f, long durationMs) {
    String what =
        f.manual()
            ? "Manual session ended."
            : "Fight vs "
                + PulsarLabels.opponent(f)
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
  public static ClipOffers.State state(String id) {
    if (!OFFERS.isEmpty()) OFFERS.expire(System.currentTimeMillis(), off());
    return OFFERS.state(id);
  }

  public static ClipOffers.Offer<MemoryClips.Held> available(String id) {
    return OFFERS.available(id);
  }

  public static int save(String id) {
    var state = state(id);
    var offer = OFFERS.begin(id);
    if (offer == null) {
      PhenomenaClient.notice(switch (state) {
        case SAVING -> "That clip is already being saved.";
        case SAVED -> "That fight is already saved in Memory's library.";
        default -> "That fight can no longer be saved. Offers last 5 minutes and only the two newest are kept.";
      });
      return 0;
    }
    Notices.post("Saving clip to Memory…", Notices.Level.INFO);
    MemoryClips.save(offer.clip(), offer.name(), success -> {
      OFFERS.expire(System.currentTimeMillis(), off());
      OFFERS.finish(id, success);
      if (success) Notices.post("Clip saved to Memory", Notices.Level.OK);
      else Notices.post(OFFERS.available(id) != null ? "Couldn't save. You can try Save clip again."
          : "Couldn't save the clip. The offer has expired.", Notices.Level.ERROR);
    });
    return 1;
  }

  /** Each client tick: cuts clips whose end has passed, then lets go of expired offers. */
  public static void tick() {
    if (DUE.isEmpty() && OFFERS.isEmpty()) return;
    boolean off = off();
    long now = System.currentTimeMillis();
    long currentSession = com.aurora.client.memory.MemoryRecorder.sessionGeneration();
    while (!DUE.isEmpty() && (off || DUE.peekFirst().sessionGen() != currentSession || now >= DUE.peekFirst().endMillis())) {
      var due = DUE.removeFirst();
      if (!off && due.sessionGen() == currentSession) offer(due.fight(), due.endMillis(), now);
    }
    OFFERS.expire(now, off);
  }

  private static boolean off() {
    return !PhenomenaClient.config.memoryPrompt
        || !AuroraConfig.get().pulsarEnabled
        || !AuroraConfig.get().memoryEnabled;
  }
}
