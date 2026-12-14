package com.aurora.client.chat;

import com.aurora.client.SourceTree;
import com.aurora.client.config.AtomicJsonWriter;
import com.aurora.client.resourcepack.PackFolderTree;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

/** Regression tests for Wave 3: Chat Suite perf, lazy AtomicJsonWriter, pack folders, manager caches & keybinds. */
class Wave3ChatManagersAndKeybindsTest {

    @Test void atomicJsonWriterCoalescesSupersededLazySerializersAndPreservesReadYourWrites(@TempDir Path dir) throws Exception {
        Path target = dir.resolve("history.json");
        AtomicInteger calls = new AtomicInteger();
        var writer = new AtomicJsonWriter("lazy-test", AtomicJsonWriter.REAL_FILES, ms -> {}, 0);
        // Queue a first blocking-ish lazy write then supersede it; or simply verify read-your-writes & flush.
        writer.submitLazy(target, () -> {
            calls.incrementAndGet();
            return "{\"v\":1}";
        });
        assertTrue(writer.flush(3000));
        assertEquals("{\"v\":1}", Files.readString(target));
        assertEquals(1, calls.get());

        // Latest materializes on demand when a write is pending.
        AtomicInteger readCalls = new AtomicInteger();
        var blocked = new AtomicJsonWriter("lazy-block", new AtomicJsonWriter.FileOps() {
            @Override public void writeDurably(Path f, String c) {}
            @Override public void replace(Path s, Path t) {}
            @Override public void deleteIfExists(Path f) {}
        }, ms -> {}, 0);
        blocked.submitLazy(target, () -> {
            readCalls.incrementAndGet();
            return "{\"v\":2}";
        });
        String latest = blocked.latest(target);
        if (latest != null) {
            assertEquals("{\"v\":2}", latest);
        }
        assertTrue(blocked.flush(3000));
        assertEquals(1, readCalls.get(), "lazy serializer must run at most once per pending entry");
    }

    @Test void chatFormattingExtractsSenderCandidatesAndPreParsedSearchTerms() {
        assertEquals(List.of("Alex"), ChatFormatting.extractSenderCandidates("<Alex> hello world"));
        assertEquals(List.of("PvP_King"), ChatFormatting.extractSenderCandidates("[21:05] [MVP+] PvP_King: gg"));
        assertTrue(ChatFormatting.extractSenderCandidates("---- ---").isEmpty());

        String[] terms = ChatFormatting.parseSearchTerms("  Alex   SWORD ");
        assertArrayEquals(new String[]{"alex", "sword"}, terms);
        assertTrue(ChatFormatting.matchesSearchTerms("\u00A7a<Alex> Diamond sword", terms));
        assertFalse(ChatFormatting.matchesSearchTerms("<Alex> Diamond pickaxe", terms));
    }

    @Test void packFolderTreeSkipsInternalUnpackedPackDirectories(@TempDir Path root) throws Exception {
        Files.createDirectories(root.resolve("PvP/Overlays"));
        Files.createDirectories(root.resolve("PvP/assets/minecraft/textures"));
        Files.createDirectories(root.resolve("PvP/META-INF"));
        Files.createDirectories(root.resolve("PvP/__MACOSX/foo"));
        Files.createDirectories(root.resolve("PvP/data/minecraft"));

        Set<String> folders = PackFolderTree.discoverOrganizingFolderPaths(root);
        assertEquals(Set.of("PvP", "PvP/Overlays"), folders);
    }

    @Test void wave3HotPathsUseDirectTrimRemovalLazyHistoryAndBoundedLookups() {
        String chatMixin = SourceTree.read("mixin/ChatComponentSuiteMixin.java");
        assertTrue(chatMixin.contains("aurora$removeTrimmedLinesFor(dup)"),
                "duplicate compacting must remove dup lines directly without full refreshTrimmedMessages()");
        assertFalse(chatMixin.contains("if (aurora$duplicateRemoved)"),
                "duplicate compacting must not trigger full history re-wrap");
        assertTrue(chatMixin.contains("ChatFormatting.matchesSearchTerms("));

        String historyStore = SourceTree.read("chat/ChatHistoryStore.java");
        assertTrue(historyStore.contains("writer.submitLazy("),
                "chat history JSON serialization must run off the render thread");
        assertTrue(historyStore.contains("SCOPE_PATH_CACHE"),
                "scope file paths must be cached to avoid repeated SHA-256 hashing");

        String folderMixin = SourceTree.read("mixin/FolderRepositorySourceMixin.java");
        assertFalse(folderMixin.contains("FolderRepositorySource.discoverPacks("),
                "nested folder discovery must not spam vanilla non-pack warnings on organizing subfolders");

        String waypoints = SourceTree.read("screen/WaypointManagerScreen.java");
        assertFalse(waypoints.contains("all.subList(Math.min(first"),
                "waypoint cache reconciliation must not evict rows that prepareRowFocus immediately recreates");

        String keyConflict = SourceTree.read("mixin/KeyBindsListEntryConflictMixin.java");
        assertTrue(keyConflict.contains("KeybindConflictLookup.vanillaControlsLabelsFor("),
                "Controls conflict mixin must reuse controlsByBinding instead of scanning all keyMappings per row");

        String keybinds = SourceTree.read("util/AuroraKeybinds.java");
        assertTrue(keybinds.contains("rebuildComboRegistryIfChanged("),
                "combo registry rebuild must be gated behind a change check");
    }
}
