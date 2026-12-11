package dev.phenomena.gui;

import com.aurora.client.memory.MemoryClips;
import com.aurora.client.memory.MemoryViewer;
import com.aurora.client.pulsar.PulsarMemory;
import dev.phenomena.combat.fights.FightRecord;
import java.util.*;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;

/**
 * Finds the saved Memory clip that shows a recording and opens it at the fight. Lookups read the
 * clip library on Memory's worker; results are kept briefly on the client thread, so a clip saved
 * while the dashboard is open is found on the next look.
 */
public final class MemoryLink {
  private static final long FRESH_NANOS = 5_000_000_000L;

  private record Found(PulsarMemory.Match<MemoryClips.Entry> match, long at) {}

  private static final Map<String, Found> FOUND = new HashMap<>();
  private static final Set<String> LOOKING = new HashSet<>();

  private MemoryLink() {}

  public enum State {
    LOOKING,
    NONE,
    FOUND
  }

  /** Whether a clip shows {@code f}; starts a lookup when unknown or stale, then runs {@code ready}. */
  public static State state(FightRecord f, Runnable ready) {
    var found = FOUND.get(f.id());
    if (found == null || System.nanoTime() - found.at() > FRESH_NANOS) lookup(f, ready);
    if (found == null) return State.LOOKING;
    return found.match() == null ? State.NONE : State.FOUND;
  }

  private static void lookup(FightRecord f, Runnable ready) {
    if (!LOOKING.add(f.id())) return;
    long from = f.startEpochMillis(), to = from + f.durationNanos() / 1_000_000;
    MemoryClips.listLater(
        Minecraft.getInstance(),
        clips -> {
          LOOKING.remove(f.id());
          if (FOUND.size() > 64) FOUND.clear();
          var before = FOUND.get(f.id());
          var match = PulsarMemory.find(clips, from, to);
          FOUND.put(f.id(), new Found(match, System.nanoTime()));
          if (before == null || !Objects.equals(before.match(), match)) ready.run();
        });
  }

  /** Opens the clip at the fight, following your player, asking first when a world is open. */
  public static void watch(FightRecord f, Screen parent) {
    var found = FOUND.get(f.id());
    if (found == null || found.match() == null) return;
    var m = found.match();
    // Follow, so the fight is on screen at once; the viewer's C key switches camera as usual.
    MemoryViewer.watch(
        Minecraft.getInstance(),
        parent,
        m.item().file(),
        m.offsetMs(),
        com.aurora.client.memory.MemoryCamera.Mode.FOLLOW);
  }
}
