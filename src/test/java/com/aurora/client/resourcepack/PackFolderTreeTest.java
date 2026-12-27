package com.aurora.client.resourcepack;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

class PackFolderTreeTest {

    @Test
    void searchesReuseOneSnapshotAndKeepModelIndicesAcrossFolders() {
        var sky = new PackFolderTree.PackItem("file/Clouds/Sky.zip", "Sky", "Warm", "Clouds", 8);
        var night = new PackFolderTree.PackItem("file/Clouds/Night/Sky.zip", "Sky", "Cold", "Clouds/Night", 4);
        var first = new PackFolderTree.PackItem("file/Clouds/A.zip", "Aurora", "Sky", "Clouds", 6);
        var items = new java.util.ArrayList<>(List.of(night, sky, first));
        var index = new PackFolderTree.Index(items);
        items.clear();

        var matches = index.view(Set.of(), "Clouds", " sky ");
        assertEquals(List.of(first, sky, night), matches.packs());
        assertEquals(matches, index.view(Set.of(), "Clouds", "SKY"));
        var nested = index.view(Set.of(), "Clouds", "NiGhT  cold");
        assertEquals(List.of(night), nested.packs());
        assertEquals(4, nested.packs().getFirst().originalIndex());
        assertTrue(index.view(Set.of(), "Clouds", "cold warm").packs().isEmpty());
        var folder = index.view(Set.of(), "Clouds", " ");
        assertFalse(folder.searching());
        assertEquals(List.of(first, sky), folder.packs());
        assertEquals("Clouds/Night", folder.folders().getFirst().path());
    }

    @Test
    void folderAndLeafExtractionFromPackIds() {
        assertEquals("", PackFolderTree.folderOfPackId("vanilla"));
        assertEquals("", PackFolderTree.folderOfPackId("file/simple.zip"));
        assertEquals("PvP", PackFolderTree.folderOfPackId("file/PvP/sword16x.zip"));
        assertEquals("PvP/16x", PackFolderTree.folderOfPackId("file/PvP/16x/overlay.zip"));
        assertEquals("PvP/16x", PackFolderTree.folderOfPackId("file/PvP\\16x\\overlay.zip"));

        assertEquals("overlay.zip", PackFolderTree.leafNameOfPackId("file/PvP/16x/overlay.zip"));
        assertEquals("simple.zip", PackFolderTree.leafNameOfPackId("file/simple.zip"));
        assertEquals("vanilla", PackFolderTree.leafNameOfPackId("vanilla"));
    }

    @Test
    void breadcrumbsAndParentNavigation() {
        var crumbs = PackFolderTree.breadcrumbs("PvP/16x/Skies");
        assertEquals(4, crumbs.size());
        assertEquals(new PackFolderTree.Breadcrumb("Root", ""), crumbs.get(0));
        assertEquals(new PackFolderTree.Breadcrumb("PvP", "PvP"), crumbs.get(1));
        assertEquals(new PackFolderTree.Breadcrumb("16x", "PvP/16x"), crumbs.get(2));
        assertEquals(new PackFolderTree.Breadcrumb("Skies", "PvP/16x/Skies"), crumbs.get(3));

        assertEquals("PvP/16x", PackFolderTree.parentFolder("PvP/16x/Skies"));
        assertEquals("PvP", PackFolderTree.parentFolder("PvP/16x"));
        assertEquals("", PackFolderTree.parentFolder("PvP"));
        assertEquals("", PackFolderTree.parentFolder(""));
    }

    @Test
    void discoverOrganizingFoldersSkipsUnpackedPacksAndHiddenDirs(@TempDir Path root) throws Exception {
        // Real unpacked pack at root — must NOT be treated as an organizing folder.
        Path unpackedRoot = root.resolve("MyUnpackedPack");
        Files.createDirectories(unpackedRoot.resolve("assets/minecraft/textures"));
        Files.writeString(unpackedRoot.resolve("pack.mcmeta"), "{\"pack\":{\"description\":\"test\"}}");

        // Organizing folder with nested folder and an unpacked pack inside.
        Path pvp = root.resolve("PvP");
        Path pvp16 = pvp.resolve("16x");
        Path nestedPack = pvp16.resolve("CleanSword");
        Files.createDirectories(nestedPack.resolve("assets"));
        Files.writeString(nestedPack.resolve("pack.mcmeta"), "{\"pack\":{\"description\":\"nested\"}}");

        // Empty organizing folder + hidden folder.
        Files.createDirectories(root.resolve("EmptyFolder"));
        Files.createDirectories(root.resolve(".hidden"));

        Set<String> discovered = PackFolderTree.discoverOrganizingFolderPaths(root);
        assertEquals(Set.of("EmptyFolder", "PvP", "PvP/16x"), discovered);
    }

    @Test
    void buildViewPartitionsFoldersPacksAndRecursiveSearch() {
        List<PackFolderTree.PackItem> packs = List.of(
                new PackFolderTree.PackItem("file/RootPack.zip", "Root Pack", "Default tweaks", "", 0),
                new PackFolderTree.PackItem("file/PvP/16x/Sword.zip", "Sword 16x", "Short swords", "PvP/16x", 1),
                new PackFolderTree.PackItem("file/PvP/Sky.zip", "Night Sky", "Custom sky", "PvP", 2),
                new PackFolderTree.PackItem("file/SMP/Cozy.zip", "Cozy Vanilla", "Warm tones", "SMP", 3));

        // Root view shows PvP (2 packs), SMP (1 pack), Empty (0 packs), and RootPack directly.
        var rootView = PackFolderTree.buildView(packs, Set.of("PvP", "PvP/16x", "SMP", "Empty"), "", "");
        assertFalse(rootView.searching());
        assertEquals(3, rootView.folders().size());
        assertEquals(new PackFolderTree.FolderEntry("Empty", "Empty", 0), rootView.folders().get(0));
        assertEquals(new PackFolderTree.FolderEntry("PvP", "PvP", 2), rootView.folders().get(1));
        assertEquals(new PackFolderTree.FolderEntry("SMP", "SMP", 1), rootView.folders().get(2));
        assertEquals(1, rootView.packs().size());
        assertEquals("Root Pack", rootView.packs().get(0).title());

        // Inside PvP: shows 16x subfolder (1 pack) and Night Sky directly.
        var pvpView = PackFolderTree.buildView(packs, Set.of("PvP", "PvP/16x", "SMP"), "PvP", "");
        assertEquals(1, pvpView.folders().size());
        assertEquals(new PackFolderTree.FolderEntry("16x", "PvP/16x", 1), pvpView.folders().get(0));
        assertEquals(1, pvpView.packs().size());
        assertEquals("Night Sky", pvpView.packs().get(0).title());

        // Global search finds nested packs across all folders by title or folder name.
        var searchView = PackFolderTree.buildView(packs, Set.of("PvP", "PvP/16x", "SMP"), "", "pvp sword");
        assertTrue(searchView.searching());
        assertTrue(searchView.folders().isEmpty());
        assertEquals(1, searchView.packs().size());
        assertEquals("Sword 16x", searchView.packs().get(0).title());
        assertEquals("PvP/16x", searchView.packs().get(0).folderPath());
    }

    @Test
    void resolveSubfolderBlocksTraversal(@TempDir Path root) {
        Path safe = PackFolderTree.resolveSubfolder(root, "PvP/16x");
        assertEquals(root.toAbsolutePath().normalize().resolve("PvP").resolve("16x"), safe);
        // Dot-dot segments are stripped cleanly during normalization.
        Path cleaned = PackFolderTree.resolveSubfolder(root, "../outside");
        assertTrue(cleaned.startsWith(root.toAbsolutePath().normalize()));
    }

    @Test
    void visibleRangeComputesExactViewportSliceInConstantTime() {
        // 10,000 rows, height 40, gap 4 (step 44), viewport height 200
        var top = PackFolderTree.visibleRange(10_000, 0, 40, 4, 0, 200);
        assertEquals(new PackFolderTree.VisibleRange(0, 5), top);

        // Scrolled down to pixel 4400 (exact start of row 100)
        var mid = PackFolderTree.visibleRange(10_000, 0, 40, 4, 4400, 200);
        assertEquals(new PackFolderTree.VisibleRange(100, 105), mid);

        // Section starting at offset 200, viewport [0, 150] -> empty (below viewport)
        var below = PackFolderTree.visibleRange(50, 200, 40, 4, 0, 150);
        assertTrue(below.isEmpty());

        // Scrolled past all rows -> empty
        var past = PackFolderTree.visibleRange(5, 0, 40, 4, 500, 200);
        assertTrue(past.isEmpty());
    }

    @Test
    void scanDiskHandlesNestingCaseSensitivityFingerprintChangesAndMissingRoot(@TempDir Path root) throws Exception {
        // Missing / null roots return empty scans without throwing.
        var emptyMissing = PackFolderTree.scanDisk(root.resolve("does-not-exist"), true);
        assertTrue(emptyMissing.organizingFolders().isEmpty());
        assertTrue(emptyMissing.packFingerprints().isEmpty());
        var emptyNull = PackFolderTree.scanDisk(null, false);
        assertTrue(emptyNull.organizingFolders().isEmpty());
        assertTrue(emptyNull.packFingerprints().isEmpty());

        // Root packs: .zip, uppercase .ZIP, and unpacked pack with pack.mcmeta + pack.png.
        Path rootZip = root.resolve("Root.zip");
        Files.writeString(rootZip, "zip-v1");
        Path upperZip = root.resolve("CAPS.ZIP");
        Files.writeString(upperZip, "caps-v1");
        Path unpacked = root.resolve("Unpacked");
        Files.createDirectories(unpacked);
        Path mcmeta = unpacked.resolve("pack.mcmeta");
        Path icon = unpacked.resolve("pack.png");
        Files.writeString(mcmeta, "{\"pack\":{\"description\":\"v1\"}}");
        Files.write(icon, new byte[]{1, 2, 3, 4});

        // Nested organizing folders and packs (.Zip mixed case + nested unpacked).
        Path pvp16 = root.resolve("PvP/16x");
        Files.createDirectories(pvp16);
        Files.writeString(pvp16.resolve("Sword.Zip"), "nested-zip");
        Path nestedUnpacked = pvp16.resolve("NestedPack");
        Files.createDirectories(nestedUnpacked);
        Files.writeString(nestedUnpacked.resolve("pack.mcmeta"), "{\"pack\":{\"description\":\"nested\"}}");

        // Empty folder + ignored dirs (.hidden, assets, META-INF).
        Files.createDirectories(root.resolve("Empty"));
        Files.createDirectories(root.resolve(".hidden/InsideHidden"));
        Files.createDirectories(root.resolve("assets/minecraft"));
        Files.createDirectories(root.resolve("META-INF/sub"));

        // Optional symlink cycle guard (skipped gracefully where OS denies symlink privilege).
        try {
            Files.createSymbolicLink(pvp16.resolve("loop"), root);
        } catch (UnsupportedOperationException | java.io.IOException | SecurityException ignored) {
        }

        // includeNestedPacks = false: discovers organizing folders, excludes nested packs from fingerprints.
        var rootOnly = PackFolderTree.scanDisk(root, false);
        assertEquals(Set.of("Empty", "PvP", "PvP/16x"), rootOnly.organizingFolders());
        assertEquals(Set.of("file/Root.zip", "file/CAPS.ZIP", "file/Unpacked"), rootOnly.packFingerprints().keySet());

        // includeNestedPacks = true: includes nested .Zip and unpacked pack as well.
        var withNested = PackFolderTree.scanDisk(root, true);
        assertEquals(Set.of("Empty", "PvP", "PvP/16x"), withNested.organizingFolders());
        assertEquals(Set.of(
                "file/Root.zip", "file/CAPS.ZIP", "file/Unpacked",
                "file/PvP/16x/Sword.Zip", "file/PvP/16x/NestedPack"),
                withNested.packFingerprints().keySet());

        // Editing a ZIP under the same name changes its fingerprint.
        String oldZipFp = withNested.packFingerprints().get("file/Root.zip");
        Files.writeString(rootZip, "zip-v2-longer-payload");
        var afterZipEdit = PackFolderTree.scanDisk(root, true);
        assertNotEquals(oldZipFp, afterZipEdit.packFingerprints().get("file/Root.zip"));

        // Editing pack.mcmeta changes the unpacked pack fingerprint.
        String oldUnpackedFp = afterZipEdit.packFingerprints().get("file/Unpacked");
        Files.writeString(mcmeta, "{\"pack\":{\"description\":\"v2-updated\"}}");
        var afterMetaEdit = PackFolderTree.scanDisk(root, true);
        assertNotEquals(oldUnpackedFp, afterMetaEdit.packFingerprints().get("file/Unpacked"));

        // Editing pack.png in place changes the unpacked pack fingerprint even when pack.mcmeta is untouched.
        String beforeIconFp = afterMetaEdit.packFingerprints().get("file/Unpacked");
        Files.write(icon, new byte[]{1, 2, 3, 4, 5, 6, 7, 8});
        var afterIconEdit = PackFolderTree.scanDisk(root, true);
        assertNotEquals(beforeIconFp, afterIconEdit.packFingerprints().get("file/Unpacked"));
    }
}
