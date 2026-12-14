package dev.phenomena.gui;

import com.aurora.client.memory.MemoryClipFile;
import com.aurora.client.memory.MemoryClips;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class ReplayCatalogTest {
  private static MemoryClips.Entry fight(int i, int protocol) {
    String name = "2026-12-12_03.59.23 vs Player" + i;
    var meta = new MemoryClipFile.Meta("26.2", protocol, Instant.EPOCH, 5000, true, null);
    return new MemoryClips.Entry(Path.of(name), name, meta.forFight("id" + i, 0), 100, 1);
  }

  @Test void clientCanPublishPreparedReplayLabelsWithoutRebuildingTheMaps() {
    var clips = new ArrayList<MemoryClips.Entry>();
    for (int i = 0; i < 188; i++) clips.add(fight(i, 776));
    var scan = new MemoryClips.Scan(clips, 0, false);
    var prepared = MemoryLink.Library.prepare(scan, null, 776, 1, List.of(), false);
    var published = prepared.forPrivacy(false);
    assertSame(prepared, published);
    assertSame(prepared, MemoryLink.Library.prepare(scan, prepared, 776, 1, List.of(), false));
    assertEquals(188, published.catalog().labels().size());
  }

  @Test void privacyChangesDuringScanReplaceBothTitlesAndSearchTermsBeforePublication() {
    var scan = new MemoryClips.Scan(List.of(fight(1, 776), fight(2, 777)), 0, false);
    var visible = MemoryLink.Library.prepare(scan, null, 776, 1, List.of(), false);
    var hidden = visible.forPrivacy(true);
    assertSame(visible.index(), hidden.index());
    assertSame(visible.catalog().replays(), hidden.catalog().replays());
    for (String id : List.of("id1", "id2")) {
      assertTrue(visible.catalog().labels().get(id).contains("Player"));
      assertFalse(hidden.catalog().labels().get(id).contains("Player"));
      assertFalse(hidden.catalog().searchNames().get(id).contains("Player"));
      assertTrue(hidden.catalog().searchNames().get(id).contains("03.59.23"));
      assertTrue(hidden.catalog().searchNames().get(id).contains("03:59:23"));
    }
    assertTrue(hidden.catalog().labels().get("id2").startsWith("MC 26.2"));
    assertEquals(visible.catalog(), hidden.forPrivacy(false).catalog());
    assertEquals(hidden.catalog(), MemoryLink.Library.prepare(scan, visible, 776, 1, List.of(), true).catalog());
  }
}
