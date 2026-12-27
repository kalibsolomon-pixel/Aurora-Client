package com.aurora.client.screen;

import com.aurora.client.adapter.NativeGui;

import com.aurora.client.adapter.NativeUi;
import com.aurora.client.config.AuroraConfig;
import com.aurora.client.resourcepack.PackFolderTree;
import com.aurora.client.resourcepack.PackIconLoader;
import com.aurora.client.theme.ThemeManager;
import com.aurora.client.theme.ThemeToken;
import com.aurora.client.ui.component.ButtonWidget;
import com.aurora.client.ui.component.MaterialSurface;
import com.aurora.client.ui.component.ScrollbarChrome;
import com.aurora.client.ui.component.ThemedScreen;
import com.aurora.client.ui.component.Toast;
import com.aurora.client.ui.interaction.FocusReveal;
import com.aurora.client.ui.interaction.MinecraftSemanticFeedback;
import com.aurora.client.ui.interaction.SemanticAction;
import com.aurora.client.ui.interaction.SemanticActionControl;
import com.aurora.client.ui.interaction.SemanticControlGroup;
import com.aurora.client.ui.interaction.SemanticControlHost;
import com.aurora.client.ui.util.AuroraFontRenderer;
import com.aurora.client.ui.util.MaterialIconRenderer;
import com.aurora.client.ui.util.OverlayLayout;
import com.aurora.client.ui.util.RenderUtil;
import com.aurora.client.ui.util.UiDensity;
import com.aurora.client.util.SmoothScroll;
import com.mojang.blaze3d.platform.InputConstants;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.components.events.GuiEventListener;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.packs.PackSelectionModel;
import net.minecraft.client.gui.screens.packs.PackSelectionScreen;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import com.aurora.client.adapter.NativePipelines;
import net.minecraft.network.chat.Component;
import net.minecraft.server.packs.repository.Pack;
import net.minecraft.server.packs.repository.PackCompatibility;
import net.minecraft.server.packs.repository.PackRepository;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Aurora's folder-aware Resource Pack Manager.
 *
 * <p>Supports nested organizing subfolders inside {@code resourcepacks/},
 * clickable folder breadcrumbs, global recursive search across all subfolders,
 * pack icons loaded asynchronously, and full selection + load-order management
 * backed by Minecraft's {@link PackSelectionModel}.
 *
 * <p>Not a window (owner, 2026-11-23): it keeps vanilla's pack screen layout (header, two
 * 200 px lists 30 px apart, 33 px footer, vanilla background, separators and list texture) and
 * replaces the elements inside it with Aurora's: search, breadcrumbs, pack rows and buttons.
 */
public class ResourcePackManagerScreen extends NativeGui.ScreenBase implements ThemedScreen {

    private static final AtomicBoolean VANILLA_BYPASS = new AtomicBoolean(false);

    public static void allowVanillaNext() { VANILLA_BYPASS.set(true); }
    public static boolean consumeVanillaBypass() { return VANILLA_BYPASS.getAndSet(false); }

    /** Vanilla's pack row height; folders are a step shorter. */
    private static final int ROW_H = 40;
    private static final int FOLDER_ROW_H = 30;
    private static final int ROW_GAP = 4;
    private static final int ICON_SIZE = 32;
    /** Vanilla's pack screen geometry: list width, the gap between the lists, the footer band. */
    private static final int LIST_W = 200;
    /** Columns grow with the screen up to this width, spanning about {@link #LIST_SPAN} of it
     * (owner, 2026-12-07: vanilla's fixed 200 px left most of a wide screen empty). */
    private static final int LIST_MAX_W = 320;
    private static final float LIST_SPAN = .62f;
    private static final int LIST_GAP = 30;
    private static final int FOOTER_H = 33;
    private static final int SEARCH_W = 200;
    private static final int SEARCH_H = UiDensity.TOOL;
    private static final int BUTTON_GAP = 8;
    private static final int ACTION_BTN = 20;
    private static final int SCROLLBAR_W = UiDensity.SCROLLBAR_W;
    private static final int SCROLLBAR_GAP = UiDensity.SCROLLBAR_GAP;

    private static final String ICON_FOLDER = "\uE2C7";
    private static final String ICON_UP = "\uE5D8";
    private static final String ICON_DOWN = "\uE5DB";
    private static final String ICON_BACK = "\uE5C4";
    private static final String ICON_ADD = "\uE145";
    private static final String ICON_CLOSE = "\uE5CD";
    private static final String ICON_CHEVRON = "\uE5CC";
    private static final String ICON_PACK = "\uE1A1";

    private static final String[] SEARCH_HINTS = {
            "Search resource packs across all folders", "Search all folders", "Search"};

    private static final Component COMP_SELECT_PACK = Component.literal("Select resource pack");
    private static final Component COMP_MOVE_UP_DESC = Component.literal("Moves this selected resource pack higher in load priority.");
    private static final Component COMP_MOVE_DOWN_DESC = Component.literal("Moves this selected resource pack lower in load priority.");
    private static final Component COMP_REMOVE_DESC = Component.literal("Removes this resource pack from the selected list.");
    private static final Component COMP_OPEN_FOLDER_DESC = Component.literal("Opens this resource pack folder.");
    private static final Component COMP_NAV_FOLDER_DESC = Component.literal("Navigates to this resource pack folder.");
    private static final Component COMP_CURRENT_FOLDER = Component.literal("Current folder");
    private static final Component COMP_UP_FOLDER_TITLE = Component.literal("Parent folder");
    private static final Component COMP_UP_FOLDER_DESC = Component.literal("Moves up one resource pack folder.");
    private static final Component COMP_UP_FOLDER_STATE = Component.literal("Up a folder");
    private static final Component COMP_EMPTY = Component.empty();
    private static final java.util.function.BooleanSupplier ALWAYS_TRUE = () -> true;
    private static final java.util.function.Supplier<Component> SUP_SELECT_PACK = () -> COMP_SELECT_PACK;
    private static final java.util.function.Supplier<Component> SUP_MOVE_UP = () -> COMP_MOVE_UP_DESC;
    private static final java.util.function.Supplier<Component> SUP_MOVE_DOWN = () -> COMP_MOVE_DOWN_DESC;
    private static final java.util.function.Supplier<Component> SUP_REMOVE = () -> COMP_REMOVE_DESC;
    private static final java.util.function.Supplier<Component> SUP_OPEN_FOLDER = () -> COMP_OPEN_FOLDER_DESC;
    private static final java.util.function.Supplier<Component> SUP_NAV_FOLDER = () -> COMP_NAV_FOLDER_DESC;

    private record PackMeta(String id, String title, String description, String folderPath) {}
    private static final java.util.Map<Pack, PackMeta> PACK_META_CACHE = new java.util.IdentityHashMap<>();

    private record DiskSnapshot(Path dir, boolean nestedEnabled, PackFolderTree.DiskScan scan, boolean authoritative) {}
    private static volatile DiskSnapshot lastKnownDiskSnapshot;

    private record PendingDiskScan(long generation, Path dir, boolean nestedEnabled, PackFolderTree.DiskScan scan) {}
    private long scanGeneration;
    private volatile PendingDiskScan pendingDiskScan;

    /**
     * Seeds provisional organizing-folder data off the render thread right after startup.
     * Marked non-authoritative until the first async refresh reconciles against the live repository,
     * so packs dropped between startup discovery and this scan can never be missed.
     */
    public static void seedDiskSnapshotAsync(Path packDir) {
        if (packDir == null || lastKnownDiskSnapshot != null) return;
        boolean nested = AuroraConfig.get().resourcepackFoldersEnabled;
        Thread.ofVirtual().name("Aurora-PackSnapshot").start(() -> {
            PackFolderTree.DiskScan scan = PackFolderTree.scanDisk(packDir, nested);
            if (lastKnownDiskSnapshot == null) {
                lastKnownDiskSnapshot = new DiskSnapshot(packDir, nested, scan, false);
            }
        });
    }

    /** Clears translated pack metadata on resource or language reload. */
    public static void invalidateCaches() {
        PACK_META_CACHE.clear();
    }

    /** Pre-populates pack metadata strings during idle warmup so opening the manager skips Component flattening. */
    public static void warmPackMetaCache(Minecraft mc) {
        if (mc == null || mc.getResourcePackRepository() == null) return;
        for (Pack pack : mc.getResourcePackRepository().getAvailablePacks()) {
            if (pack == null || PACK_META_CACHE.containsKey(pack)) continue;
            if (PACK_META_CACHE.size() > 512) break;
            String id = pack.getId();
            PACK_META_CACHE.put(pack, new PackMeta(id, pack.getTitle().getString(), pack.getDescription().getString(),
                    PackFolderTree.folderOfPackId(id)));
        }
    }

    private final PackSelectionModel model;
    private final Path packDir;
    private final Screen returnParent;
    private final Toast toast = new Toast();

    private final SmoothScroll leftScroll = new SmoothScroll(18.0).boundedMotion();
    private final SmoothScroll rightScroll = new SmoothScroll(18.0).boundedMotion();

    // ---- Drag to reorder the Selected column (owner, 2026-12-07; motion in DragReorder) ----
    private final com.aurora.client.ui.util.DragReorder packDrag = new com.aurora.client.ui.util.DragReorder();
    /** The selected row a left press landed on; it becomes a drag past DRAG_THRESHOLD_PX. */
    private int packDragArmed = -1;
    private double packDragPressY;
    private long packDragLastNs;
    /** Auto-scroll band at the column's edges (GUI px) and its top speed (GUI px/s). */
    private static final double DRAG_EDGE_BAND = 20.0, DRAG_EDGE_SPEED = 360.0;

    private EditBox searchField;
    private String searchQuery = "";
    private double folderScroll;
    private PackFolderTree.Index packIndex;
    private String currentFolder = "";
    private Set<String> diskFolders = Set.of();

    private List<PackSelectionModel.Entry> unselectedEntries = List.of();
    private List<PackSelectionModel.Entry> selectedEntries = List.of();
    private Map<String, Pack> packById = Map.of();
    private PackFolderTree.FolderView currentView;

    // Layout geometry
    private int titleY, headerH, footerTop;
    private int searchX, searchY, searchW, searchH;
    private int crumbY, crumbH;
    private int leftX, leftW, rightX, rightW;
    private int listTop, listH;

    // Clickable breadcrumb hitboxes computed on render
    private final List<CrumbHit> crumbHits = new ArrayList<>();
    private record CrumbHit(int x, int y, int w, int h, String folderPath) {}

    // Semantic controls for keyboard navigation, focus reveal, and narration
    private final SemanticControlHost semanticHost = new SemanticControlHost(
            this::addWidget,
            this::removeWidget,
            this::getFocused,
            this::setFocused);
    private final List<SemanticActionControl> crumbControls = new ArrayList<>();
    private SemanticActionControl upFolderControl;
    private final List<SemanticActionControl> folderControls = new ArrayList<>();
    private final List<SemanticActionControl> availablePackControls = new ArrayList<>();
    private final List<SelectedRowControls> selectedRowControls = new ArrayList<>();
    private final Map<SemanticActionControl, Integer> leftControlTop = new HashMap<>();
    private final Map<SemanticActionControl, Integer> leftControlHeight = new HashMap<>();
    private final Map<SemanticActionControl, Integer> rightControlTop = new HashMap<>();
    private final Map<SemanticActionControl, Integer> rightControlHeight = new HashMap<>();
    private final Map<String, SemanticActionControl> focusKeys = new HashMap<>();
    private String pendingFocusKey;

    private record SelectedRowControls(String packId, String title, String subtitle,
                                       boolean canUp, boolean canDown, boolean canRemove,
                                       SemanticActionControl up, SemanticActionControl down,
                                       SemanticActionControl remove) {
        SemanticActionControl firstFocusable() {
            if (up != null && up.action().enabled()) return up;
            if (down != null && down.action().enabled()) return down;
            if (remove != null && remove.action().enabled()) return remove;
            return null;
        }
    }

    /** Opens the manager directly from an Aurora screen without blocking on synchronous disk reload. */
    public static ResourcePackManagerScreen open(Screen parent) {
        Minecraft mc = Minecraft.getInstance();
        PackRepository repo = mc.getResourcePackRepository();
        PackSelectionModel model = new PackSelectionModel(
                entry -> {},
                pack -> null,
                repo,
                r -> {
                    mc.options.updateResourcePacks(r);
                    NativeUi.setScreen(mc, parent);
                });
        return new ResourcePackManagerScreen(model, mc.getResourcePackDirectory(), parent);
    }

    public ResourcePackManagerScreen(PackSelectionModel model, Path packDir, Screen returnParent) {
        super(Component.literal("Resource Packs"));
        this.model = model;
        this.packDir = packDir;
        this.returnParent = returnParent;
        boolean nested = AuroraConfig.get().resourcepackFoldersEnabled;
        DiskSnapshot snap = lastKnownDiskSnapshot;
        diskFolders = (snap != null && snap.nestedEnabled() == nested && PackFolderTree.samePath(snap.dir(), packDir))
                ? snap.scan().organizingFolders()
                : Set.of();
        rebuildLists();
        startAsyncDiskScan();
    }

    private void startAsyncDiskScan() {
        Path dir = this.packDir;
        boolean nested = AuroraConfig.get().resourcepackFoldersEnabled;
        long gen = ++scanGeneration;
        pendingDiskScan = null;
        Thread.ofVirtual().name("Aurora-PackScan").start(() -> {
            PackFolderTree.DiskScan scan = PackFolderTree.scanDisk(dir, nested);
            pendingDiskScan = new PendingDiskScan(gen, dir, nested, scan);
        });
    }

    private boolean refreshAfterInstall;
    private String revealFile;

    /** Find the new ZIP without touching the pending enabled list or applying any packs. */
    void showInstalled(String file) {
        revealFile = file;
        packsChanged();
    }

    /** An install may finish while the browser is open or after returning to this manager. */
    void packsChanged() {
        refreshAfterInstall = true;
    }

    @Override
    public void tick() {
        super.tick();
        boolean dragging = packDrag.active() || packDragArmed >= 0;
        if (refreshAfterInstall && !dragging) {
            refreshAfterInstall = false;
            rescanDiskAndModel(true);
            if (revealFile != null) {
                searchField.setValue(revealFile);
                leftScroll.set(0);
                for (int i = 0; i < selectedEntries.size(); i++) {
                    if (selectedEntries.get(i).getId().equals("file/" + revealFile)) {
                        rightScroll.set(Math.min(i * (ROW_H + ROW_GAP), Math.max(0, rightContentHeight() - listH)));
                        break;
                    }
                }
                revealFile = null;
            }
        } else if (pendingDiskScan != null && !dragging) {
            PendingDiskScan completed = pendingDiskScan;
            pendingDiskScan = null;
            if (completed.generation() == scanGeneration) {
                applyCompletedDiskScan(completed);
            }
        }
    }

    private void applyCompletedDiskScan(PendingDiskScan completed) {
        DiskSnapshot prev = lastKnownDiskSnapshot;
        boolean hasAuthoritativePrev = prev != null && prev.authoritative()
                && prev.nestedEnabled() == completed.nestedEnabled()
                && PackFolderTree.samePath(prev.dir(), completed.dir());
        boolean packsChanged = !hasAuthoritativePrev
                || !completed.scan().packFingerprints().equals(prev.scan().packFingerprints());
        if (packsChanged) {
            model.findNewPacks();
            PackIconLoader.invalidateAll();
            PACK_META_CACHE.clear();
        }
        // Snapshot was taken before findNewPacks(); safe as an authoritative baseline after reconciliation.
        lastKnownDiskSnapshot = new DiskSnapshot(completed.dir(), completed.nestedEnabled(), completed.scan(), true);
        Set<String> nextFolders = completed.scan().organizingFolders();
        if (packsChanged || !nextFolders.equals(diskFolders)) {
            diskFolders = nextFolders;
            rebuildLists();
        }
    }

    private void rescanDiskAndModel(boolean reloadRepo) {
        scanGeneration++;
        pendingDiskScan = null;
        boolean nested = AuroraConfig.get().resourcepackFoldersEnabled;
        // Scan before reloading the repository so a pack arriving mid-reload cannot enter the snapshot unseen.
        PackFolderTree.DiskScan scan = PackFolderTree.scanDisk(packDir, nested);
        if (reloadRepo) {
            model.findNewPacks();
            PackIconLoader.invalidateAll();
            PACK_META_CACHE.clear();
            lastKnownDiskSnapshot = new DiskSnapshot(packDir, nested, scan, true);
        }
        diskFolders = scan.organizingFolders();
        rebuildLists();
    }

    /** Resolves compatibility from the refreshed repository Pack when available (selected entries may retain stale objects). */
    private PackCompatibility compatibilityOf(PackSelectionModel.Entry entry) {
        if (entry == null) return PackCompatibility.COMPATIBLE;
        Pack refreshed = packById.get(entry.getId());
        return refreshed != null ? refreshed.getCompatibility() : entry.getCompatibility();
    }

    private PackMeta metaOf(PackSelectionModel.Entry entry) {
        Pack pack = packById.get(entry.getId());
        if (pack != null) {
            PackMeta cached = PACK_META_CACHE.get(pack);
            if (cached != null) return cached;
            if (PACK_META_CACHE.size() > 512) PACK_META_CACHE.clear();
            String id = pack.getId();
            PackMeta created = new PackMeta(id, pack.getTitle().getString(), pack.getDescription().getString(),
                    PackFolderTree.folderOfPackId(id));
            PACK_META_CACHE.put(pack, created);
            return created;
        }
        String id = entry.getId();
        return new PackMeta(id, entry.getTitle().getString(), entry.getDescription().getString(),
                PackFolderTree.folderOfPackId(id));
    }

    private void rebuildLists() {
        Minecraft mc = Minecraft.getInstance();
        Map<String, Pack> byId = new HashMap<>();
        if (mc != null && mc.getResourcePackRepository() != null) {
            for (Pack p : mc.getResourcePackRepository().getAvailablePacks()) {
                byId.put(p.getId(), p);
            }
        }
        packById = byId;

        unselectedEntries = model.getUnselected().toList();
        selectedEntries = model.getSelected().toList();

        List<PackFolderTree.PackItem> items = new ArrayList<>(unselectedEntries.size());
        for (int i = 0; i < unselectedEntries.size(); i++) {
            PackMeta m = metaOf(unselectedEntries.get(i));
            items.add(new PackFolderTree.PackItem(m.id(), m.title(), m.description(), m.folderPath(), i));
        }

        // If currentFolder vanished on disk and has no packs, step back to root cleanly.
        if (!currentFolder.isEmpty() && !diskFolders.contains(currentFolder)) {
            boolean hasAny = false;
            String prefix = currentFolder + "/";
            for (PackFolderTree.PackItem p : items) {
                if (p.folderPath().equals(currentFolder) || p.folderPath().startsWith(prefix)) {
                    hasAny = true;
                    break;
                }
            }
            if (!hasAny) currentFolder = "";
        }
        packIndex = new PackFolderTree.Index(items);
        currentView = packIndex.view(diskFolders, currentFolder, searchQuery);
        rebuildSemanticControls();
    }

    private void updateSearch(String query) {
        if (query.equals(searchQuery)) return;
        searchQuery = query;
        var next = packIndex.view(diskFolders, currentFolder, query);
        if (next.equals(currentView)) return;
        if (!currentView.searching() && next.searching()) folderScroll = leftScroll.current();
        currentView = next;
        leftScroll.set(next.searching() ? 0 : Math.min(folderScroll, Math.max(0, leftContentHeight() - listH)));
        rebuildSemanticControls();
    }

    private void rebuildSemanticControls() {
        GuiEventListener prevFocused = this.getFocused();
        boolean preserveSearchFocus = (searchField != null && prevFocused == searchField);
        String restoreKey = pendingFocusKey;
        pendingFocusKey = null;
        if (restoreKey == null && prevFocused instanceof SemanticActionControl prevCtrl) {
            restoreKey = keyOfControl(prevCtrl);
        }

        // Bulk-clear vanilla's widget lists only for large removals; small updates remove directly
        // without tearing down and recreating the search box and footer buttons.
        boolean mounted = searchField != null;
        boolean bulkRebuild = mounted && semanticHost.size() > 40;
        if (bulkRebuild) semanticHost.beginRebuild();
        semanticHost.clear();
        crumbControls.clear();
        upFolderControl = null;
        folderControls.clear();
        availablePackControls.clear();
        selectedRowControls.clear();
        leftControlTop.clear();
        leftControlHeight.clear();
        rightControlTop.clear();
        rightControlHeight.clear();
        focusKeys.clear();

        if (currentView == null) return;

        // 1. Breadcrumbs (horizontal roving group)
        SemanticControlGroup crumbGroup = SemanticControlGroup.horizontal();
        List<PackFolderTree.Breadcrumb> crumbs = currentView.breadcrumbs();
        for (int i = 0; i < crumbs.size(); i++) {
            PackFolderTree.Breadcrumb crumb = crumbs.get(i);
            boolean isCurrent = (i == crumbs.size() - 1) && !currentView.searching();
            String path = crumb.path();
            SemanticActionControl ctrl = new SemanticActionControl(SemanticAction.button(
                    Component.literal("Folder: " + crumb.label()),
                    SUP_NAV_FOLDER,
                    isCurrent ? () -> COMP_CURRENT_FOLDER : () -> COMP_EMPTY,
                    () -> !isCurrent,
                    () -> {
                        pendingFocusKey = "left:first";
                        enterFolder(path);
                    }),
                    MinecraftSemanticFeedback.INSTANCE,
                    null,
                    SemanticActionControl.PointerRouting.MANUAL);
            ctrl.setTabOrderGroup(200 + i);
            crumbGroup.attach(ctrl);
            semanticHost.register(ctrl);
            crumbControls.add(ctrl);
            focusKeys.put("crumb:" + path, ctrl);
        }

        // 2. Left pane (vertical roving group: ".." + folders + available packs)
        SemanticControlGroup leftGroup = SemanticControlGroup.vertical();
        int leftOffset = 0;
        if (!currentView.searching() && !currentFolder.isEmpty()) {
            String parentPath = PackFolderTree.parentFolder(currentFolder);
            SemanticActionControl upCtrl = new SemanticActionControl(SemanticAction.button(
                    COMP_UP_FOLDER_TITLE,
                    () -> COMP_UP_FOLDER_DESC,
                    () -> COMP_UP_FOLDER_STATE,
                    ALWAYS_TRUE,
                    () -> {
                        pendingFocusKey = "left:first";
                        enterFolder(parentPath);
                    }),
                    MinecraftSemanticFeedback.INSTANCE,
                    null,
                    SemanticActionControl.PointerRouting.MANUAL);
            upCtrl.setTabOrderGroup(999);
            leftGroup.attach(upCtrl);
            semanticHost.register(upCtrl);
            upFolderControl = upCtrl;
            leftControlTop.put(upCtrl, leftOffset);
            leftControlHeight.put(upCtrl, FOLDER_ROW_H);
            focusKeys.put("left:up", upCtrl);
            focusKeys.putIfAbsent("left:first", upCtrl);
            leftOffset += FOLDER_ROW_H + ROW_GAP;
        }

        for (int i = 0; i < currentView.folders().size(); i++) {
            PackFolderTree.FolderEntry folder = currentView.folders().get(i);
            Component countComp = Component.literal(folder.packCount() == 0
                    ? "Empty"
                    : folder.packCount() + (folder.packCount() == 1 ? " pack" : " packs"));
            SemanticActionControl ctrl = new SemanticActionControl(SemanticAction.button(
                    Component.literal("Folder: " + folder.name()),
                    SUP_OPEN_FOLDER,
                    () -> countComp,
                    ALWAYS_TRUE,
                    () -> {
                        pendingFocusKey = "left:first";
                        enterFolder(folder.path());
                    }),
                    MinecraftSemanticFeedback.INSTANCE,
                    null,
                    SemanticActionControl.PointerRouting.MANUAL);
            ctrl.setTabOrderGroup(1000 + i);
            leftGroup.attach(ctrl);
            semanticHost.register(ctrl);
            folderControls.add(ctrl);
            leftControlTop.put(ctrl, leftOffset);
            leftControlHeight.put(ctrl, FOLDER_ROW_H);
            focusKeys.put("left:folder:" + folder.path(), ctrl);
            focusKeys.putIfAbsent("left:first", ctrl);
            leftOffset += FOLDER_ROW_H + ROW_GAP;
        }

        for (int i = 0; i < currentView.packs().size(); i++) {
            final int packIdx = i;
            PackFolderTree.PackItem item = currentView.packs().get(i);
            PackSelectionModel.Entry entry = item.originalIndex() >= 0 && item.originalIndex() < unselectedEntries.size()
                    ? unselectedEntries.get(item.originalIndex()) : null;
            boolean selectable = entry != null && entry.canSelect();
            String sub = buildSubtitle(item.folderPath(), item.description(),
                    compatibilityOf(entry),
                    currentView.searching());
            Component subComp = Component.literal(sub);
            SemanticActionControl ctrl = new SemanticActionControl(SemanticAction.button(
                    Component.literal(item.title()),
                    SUP_SELECT_PACK,
                    () -> subComp,
                    () -> selectable,
                    () -> selectAvailablePack(packIdx, true)),
                    MinecraftSemanticFeedback.INSTANCE,
                    null,
                    SemanticActionControl.PointerRouting.MANUAL);
            ctrl.setTabOrderGroup(2000 + i);
            leftGroup.attach(ctrl);
            semanticHost.register(ctrl);
            availablePackControls.add(ctrl);
            leftControlTop.put(ctrl, leftOffset);
            leftControlHeight.put(ctrl, ROW_H);
            focusKeys.put("left:pack:" + item.id(), ctrl);
            focusKeys.put("left:pack-idx:" + packIdx, ctrl);
            focusKeys.putIfAbsent("left:first", ctrl);
            leftOffset += ROW_H + ROW_GAP;
        }

        // 3. Right pane (selected packs: Move Up, Move Down, Remove — O(1) neighbor check matches vanilla PackSelectionModel$EntryBase)
        SemanticControlGroup rightGroup = SemanticControlGroup.vertical();
        int rightOffset = 0;
        int selCount = selectedEntries.size();
        boolean[] fixedFlags = new boolean[selCount];
        for (int i = 0; i < selCount; i++) {
            fixedFlags[i] = selectedEntries.get(i).isFixedPosition();
        }
        for (int i = 0; i < selCount; i++) {
            final int rowIdx = i;
            PackSelectionModel.Entry entry = selectedEntries.get(i);
            PackMeta m = metaOf(entry);
            String packId = m.id();
            String title = m.title();
            String folder = m.folderPath();
            String sub = buildSubtitle(folder, m.description(), compatibilityOf(entry), !folder.isEmpty());
            // Matches vanilla EntryBase.canMoveUp/canMoveDown (checks neighboring entry's fixedPosition only).
            boolean canUp = i > 0 && !fixedFlags[i - 1];
            boolean canDown = i + 1 < selCount && !fixedFlags[i + 1];
            boolean canRemove = !entry.isRequired();
            if (!canUp && !canDown && !canRemove) {
                selectedRowControls.add(new SelectedRowControls(packId, title, sub, false, false, false, null, null, null));
                rightOffset += ROW_H + ROW_GAP;
                continue;
            }
            Component subComp = Component.literal(sub);

            SemanticActionControl upBtn = canUp ? new SemanticActionControl(SemanticAction.button(
                    Component.literal("Move " + title + " up"),
                    SUP_MOVE_UP,
                    () -> subComp,
                    entry::canMoveUp,
                    () -> reorderSelectedPack(rowIdx, true)),
                    MinecraftSemanticFeedback.INSTANCE,
                    null,
                    SemanticActionControl.PointerRouting.MANUAL) : null;
            SemanticActionControl downBtn = canDown ? new SemanticActionControl(SemanticAction.button(
                    Component.literal("Move " + title + " down"),
                    SUP_MOVE_DOWN,
                    () -> subComp,
                    entry::canMoveDown,
                    () -> reorderSelectedPack(rowIdx, false)),
                    MinecraftSemanticFeedback.INSTANCE,
                    null,
                    SemanticActionControl.PointerRouting.MANUAL) : null;
            SemanticActionControl removeBtn = canRemove ? new SemanticActionControl(SemanticAction.button(
                    Component.literal("Remove " + title),
                    SUP_REMOVE,
                    () -> subComp,
                    entry::canUnselect,
                    () -> unselectSelectedPack(rowIdx)),
                    MinecraftSemanticFeedback.INSTANCE,
                    null,
                    SemanticActionControl.PointerRouting.MANUAL) : null;

            int rowTabBase = 4000 + rowIdx * 4;
            if (upBtn != null) {
                upBtn.setTabOrderGroup(rowTabBase);
                rightGroup.attach(upBtn);
                semanticHost.register(upBtn);
                rightControlTop.put(upBtn, rightOffset);
                rightControlHeight.put(upBtn, ROW_H);
                focusKeys.put("right:" + packId + ":up", upBtn);
            }
            if (downBtn != null) {
                downBtn.setTabOrderGroup(rowTabBase + 1);
                rightGroup.attach(downBtn);
                semanticHost.register(downBtn);
                rightControlTop.put(downBtn, rightOffset);
                rightControlHeight.put(downBtn, ROW_H);
                focusKeys.put("right:" + packId + ":down", downBtn);
            }
            if (removeBtn != null) {
                removeBtn.setTabOrderGroup(rowTabBase + 2);
                rightGroup.attach(removeBtn);
                semanticHost.register(removeBtn);
                rightControlTop.put(removeBtn, rightOffset);
                rightControlHeight.put(removeBtn, ROW_H);
                focusKeys.put("right:" + packId + ":remove", removeBtn);
            }

            SelectedRowControls rowCtrls = new SelectedRowControls(
                    packId, title, sub, canUp, canDown, canRemove, upBtn, downBtn, removeBtn);
            selectedRowControls.add(rowCtrls);

            // Use precomputed neighbor eligibility instead of re-invoking vanilla's O(n) indexOf per row.
            SemanticActionControl rowDefault = upBtn != null ? upBtn : downBtn != null ? downBtn : removeBtn;
            if (rowDefault != null) {
                focusKeys.put("right:idx:" + rowIdx, rowDefault);
                focusKeys.putIfAbsent("right:first", rowDefault);
            }
            rightOffset += ROW_H + ROW_GAP;
        }

        if (bulkRebuild) super.rebuildWidgets();
        else syncScrollFocusTargets();

        if (preserveSearchFocus) {
            this.setFocused(searchField);
        } else if (restoreKey != null) {
            SemanticActionControl restored = resolveRestoreTarget(restoreKey);
            if (restored != null) {
                this.setFocused(restored);
                revealFocusedControl(restored);
            } else if (currentView.searching() && restoreKey.startsWith("left:pack-idx:")) {
                focusSearch();
            }
        }
    }

    private String keyOfControl(SemanticActionControl control) {
        for (Map.Entry<String, SemanticActionControl> e : focusKeys.entrySet()) {
            if (e.getValue() == control && !e.getKey().endsWith(":first")) {
                return e.getKey();
            }
        }
        return null;
    }

    private SemanticActionControl resolveRestoreTarget(String key) {
        SemanticActionControl direct = focusKeys.get(key);
        if (direct != null && direct.canReceiveFocus()) return direct;
        if (key.startsWith("right:")) {
            int lastColon = key.lastIndexOf(':');
            if (lastColon > 6) {
                String packId = key.substring(6, lastColon);
                for (SelectedRowControls row : selectedRowControls) {
                    if (row.packId().equals(packId)) {
                        SemanticActionControl fallback = row.firstFocusable();
                        if (fallback != null && fallback.canReceiveFocus()) return fallback;
                    }
                }
            }
            if (key.startsWith("right:idx:")) {
                try {
                    int idx = Integer.parseInt(key.substring("right:idx:".length()));
                    for (int i = Math.min(idx, selectedRowControls.size() - 1); i >= 0; i--) {
                        SemanticActionControl fallback = selectedRowControls.get(i).firstFocusable();
                        if (fallback != null && fallback.canReceiveFocus()) return fallback;
                    }
                } catch (NumberFormatException ignored) {}
            }
            SemanticActionControl firstRight = focusKeys.get("right:first");
            if (firstRight != null && firstRight.canReceiveFocus()) return firstRight;
        }
        if (key.startsWith("left:pack-idx:")) {
            try {
                int idx = Integer.parseInt(key.substring("left:pack-idx:".length()));
                for (int i = Math.min(idx, availablePackControls.size() - 1); i >= 0; i--) {
                    SemanticActionControl c = availablePackControls.get(i);
                    if (c.canReceiveFocus()) return c;
                }
            } catch (NumberFormatException ignored) {}
        }
        SemanticActionControl firstLeft = focusKeys.get("left:first");
        return firstLeft != null && firstLeft.canReceiveFocus() ? firstLeft : null;
    }

    private void syncScrollFocusTargets() {
        for (SemanticActionControl ctrl : leftControlTop.keySet()) {
            ctrl.setScrollFocusTarget(true);
        }
        for (SemanticActionControl ctrl : rightControlTop.keySet()) {
            ctrl.setScrollFocusTarget(true);
        }
    }

    private void selectAvailablePack(int packIdx, boolean keepFocusInLeft) {
        if (currentView == null || packIdx < 0 || packIdx >= currentView.packs().size()) return;
        PackFolderTree.PackItem item = currentView.packs().get(packIdx);
        if (item.originalIndex() < 0 || item.originalIndex() >= unselectedEntries.size()) return;
        PackSelectionModel.Entry entry = unselectedEntries.get(item.originalIndex());
        if (!entry.canSelect()) return;
        if (keepFocusInLeft) {
            pendingFocusKey = "left:pack-idx:" + packIdx;
        }
        entry.select();
        rebuildLists();
    }

    private void reorderSelectedPack(int rowIdx, boolean moveUp) {
        if (rowIdx < 0 || rowIdx >= selectedEntries.size()) return;
        PackSelectionModel.Entry entry = selectedEntries.get(rowIdx);
        if (moveUp) {
            if (!entry.canMoveUp()) return;
            pendingFocusKey = "right:" + entry.getId() + ":up";
            entry.moveUp();
        } else {
            if (!entry.canMoveDown()) return;
            pendingFocusKey = "right:" + entry.getId() + ":down";
            entry.moveDown();
        }
        rebuildLists();
    }

    private void unselectSelectedPack(int rowIdx) {
        if (rowIdx < 0 || rowIdx >= selectedEntries.size()) return;
        PackSelectionModel.Entry entry = selectedEntries.get(rowIdx);
        if (!entry.canUnselect()) return;
        pendingFocusKey = "right:idx:" + rowIdx;
        entry.unselect();
        rebuildLists();
    }

    private void revealFocusedControl(GuiEventListener focused) {
        if (!(focused instanceof SemanticActionControl control) || listH <= 0) return;
        Integer lTop = leftControlTop.get(control);
        if (lTop != null) {
            int h = leftControlHeight.getOrDefault(control, ROW_H);
            int maxScroll = Math.max(0, leftContentHeight() - listH);
            double top = listTop + lTop;
            double target = OverlayLayout.scrollToReveal(leftScroll.target(), maxScroll,
                    top, top + h, listTop, listTop + listH, FocusReveal.MARGIN);
            if (AuroraConfig.get().reducedMotion) leftScroll.set(target);
            else if (target != leftScroll.target()) leftScroll.retarget(target, maxScroll);
            return;
        }
        Integer rTop = rightControlTop.get(control);
        if (rTop != null) {
            int h = rightControlHeight.getOrDefault(control, ROW_H);
            int maxScroll = Math.max(0, rightContentHeight() - listH);
            double top = listTop + rTop;
            double target = OverlayLayout.scrollToReveal(rightScroll.target(), maxScroll,
                    top, top + h, listTop, listTop + listH, FocusReveal.MARGIN);
            if (AuroraConfig.get().reducedMotion) rightScroll.set(target);
            else if (target != rightScroll.target()) rightScroll.retarget(target, maxScroll);
        }
    }

    @Override
    protected void rebuildWidgets() {
        var focused = getFocused();
        super.rebuildWidgets();
        if (focused != null && children().contains(focused)) {
            setFocused(focused);
            revealFocusedControl(focused);
        }
    }

    @Override
    protected void init() {
        semanticHost.beginRebuild();
        int centerX = this.width / 2;
        int room = Math.max(1, (this.width - LIST_GAP - 2 * 8) / 2);
        int preferred = Math.round((this.width * LIST_SPAN - LIST_GAP) / 2);
        int listW = Math.max(Math.min(LIST_W, room), Math.min(Math.min(LIST_MAX_W, room), preferred));
        leftW = listW;
        rightW = listW;
        leftX = centerX - LIST_GAP / 2 - listW;
        rightX = centerX + LIST_GAP / 2;

        // Header: the title, then the search field under it, both centred.
        titleY = 6;
        // The search spans both columns, so header, lists and footer share one width.
        searchW = Math.min(Math.max(SEARCH_W, 2 * listW + LIST_GAP), this.width - 16);
        searchH = SEARCH_H;
        searchX = centerX - searchW / 2;
        searchY = titleY + this.font.lineHeight + 5;
        headerH = searchY + searchH + 5;

        if (searchField == null) {
            searchField = new EditBox(this.font, searchX, searchY, searchW, searchH, Component.literal("Search"));
            searchField.setMaxLength(120);
            searchField.setResponder(this::updateSearch);
        }
        searchField.setX(searchX);
        searchField.setY(searchY);
        searchField.setWidth(searchW);
        searchField.setHint(Component.literal(searchHint(searchW - 20)));
        searchField.setTabOrderGroup(100);
        this.addRenderableWidget(searchField);

        // Footer: one centred row of buttons. Labels shorten, then the extras drop out
        // (Modrinth, Refresh, Vanilla) before anything can run off the screen.
        footerTop = this.height - FOOTER_H;
        layoutFooter(this.height - FOOTER_H + (FOOTER_H - UiDensity.HEADER_BUTTON_H) / 2 + 1);

        // Each list: its heading (breadcrumbs on the left, "Selected" on the right), then its rows.
        crumbY = headerH + 4;
        crumbH = 18;
        listTop = crumbY + crumbH + 2;
        listH = Math.max(0, footerTop - 4 - listTop);
        semanticHost.finishRebuild();
        syncScrollFocusTargets();
    }

    private record FooterButton(String label, String shortLabel, String tooltip, Runnable action, boolean optional) {}

    private void layoutFooter(int y) {
        List<FooterButton> buttons = new ArrayList<>(5);
        {
            buttons.add(new FooterButton("Modrinth", "Modrinth", "Browse and install resource packs from Modrinth.",
                    () -> NativeUi.setScreen(this.minecraft, new ResourcePackBrowserScreen(this)), true));
        }
        buttons.add(new FooterButton("Open folder", "Folder", "Opens the current resource packs folder in your file manager.",
                this::openCurrentFolder, false));
        buttons.add(new FooterButton("Refresh", "Sync", "Re-scans resourcepacks and all subfolders.", () -> {
            rescanDiskAndModel(true);
            toast.flash("Rescanned resource packs", 1800L);
        }, true));
        buttons.add(new FooterButton("Vanilla", "Vanilla", "Switches to Minecraft's default resource pack screen.",
                this::openVanillaScreen, true));
        buttons.add(new FooterButton("Done", "Done", "Applies selected resource packs and closes.", this::commitAndClose, false));

        int room = this.width - 16;
        boolean compact = footerWidth(buttons, false) > room;
        while (footerWidth(buttons, compact) > room && buttons.stream().anyMatch(FooterButton::optional)) {
            for (int i = 0; i < buttons.size(); i++) {
                if (buttons.get(i).optional()) {
                    buttons.remove(i);
                    break;
                }
            }
        }
        // One width for every button, stretched to span the two columns when there is room
        // (owner, 2026-12-07): equal buttons under equal columns read as one block.
        int count = Math.max(1, buttons.size());
        int gaps = BUTTON_GAP * (count - 1);
        int each = Math.max(footerButtonWidth(buttons, compact),
                (Math.min(room, leftW + LIST_GAP + rightW) - gaps) / count);
        int x = (this.width - (each * count + gaps)) / 2;
        int footerIdx = 0;
        for (FooterButton b : buttons) {
            String label = compact ? b.shortLabel() : b.label();
            int w = each;
            ButtonWidget widget = ButtonWidget.semantic(x, y, w, UiDensity.HEADER_BUTTON_H,
                    Component.literal(label), b.tooltip(), b.action());
            widget.setTabOrderGroup(8000 + footerIdx++);
            if (b.label().equals("Done")) widget.primary(true);
            this.addRenderableWidget(widget);
            x += w + BUTTON_GAP;
        }
    }

    /** Label plus the button's inner pad and border inset: the label never ellipsizes. */
    private int buttonWidth(String label) {
        return Math.max(46, this.font.width(label) + 22);
    }

    /** Every footer button takes the widest label's width. */
    private int footerButtonWidth(List<FooterButton> buttons, boolean compact) {
        int widest = 0;
        for (FooterButton b : buttons) widest = Math.max(widest, buttonWidth(compact ? b.shortLabel() : b.label()));
        return widest;
    }

    private int footerWidth(List<FooterButton> buttons, boolean compact) {
        return footerButtonWidth(buttons, compact) * buttons.size()
                + BUTTON_GAP * Math.max(0, buttons.size() - 1);
    }

    /** The longest search hint that fits {@code maxW}; the field's text inset and icon take the rest. */
    private String searchHint(int maxW) {
        for (String hint : SEARCH_HINTS) {
            if (this.font.width(hint) <= maxW) return hint;
        }
        return SEARCH_HINTS[SEARCH_HINTS.length - 1];
    }

    private void openCurrentFolder() {
        Path target = PackFolderTree.resolveSubfolder(packDir, currentFolder);
        if (target != null) {
            NativeUi.openPath(target);
            toast.flash("Opened " + (currentFolder.isEmpty() ? "resourcepacks" : currentFolder), 1800L);
        }
    }

    private void openVanillaScreen() {
        Minecraft mc = this.minecraft;
        if (mc == null) return;
        allowVanillaNext();
        Screen back = returnParent != null ? returnParent : NativeUi.optionsScreen(mc, null);
        NativeUi.setScreen(mc, new PackSelectionScreen(
                mc.getResourcePackRepository(),
                repo -> {
                    mc.options.updateResourcePacks(repo);
                    NativeUi.setScreen(mc, back);
                },
                packDir,
                Component.translatable("resourcePack.title")));
    }

    private void commitAndClose() {
        model.commit();
        // If model.commit() didn't change the screen (defensive guard), return explicitly.
        if (this.minecraft != null && NativeUi.screen(this.minecraft) == this) {
            NativeUi.setScreen(this.minecraft, returnParent);
        }
    }

    @Override
    public void onClose() {
        commitAndClose();
    }

    private void enterFolder(String path) {
        currentFolder = PackFolderTree.normalizeFolder(path);
        if (!searchQuery.isEmpty()) {
            searchQuery = "";
            searchField.setValue("");
        }
        leftScroll.set(0);
        currentView = packIndex.view(diskFolders, currentFolder, "");
        rebuildSemanticControls();
    }

    private int leftContentHeight() {
        if (currentView == null) return 0;
        int h = 0;
        if (!currentView.searching() && !currentFolder.isEmpty()) {
            h += FOLDER_ROW_H + ROW_GAP;
        }
        h += currentView.folders().size() * (FOLDER_ROW_H + ROW_GAP);
        h += currentView.packs().size() * (ROW_H + ROW_GAP);
        return Math.max(0, h - ROW_GAP);
    }

    private int rightContentHeight() {
        if (selectedEntries.isEmpty()) return 0;
        return selectedEntries.size() * (ROW_H + ROW_GAP) - ROW_GAP;
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double horizontal, double vertical) {
        if (mouseY >= listTop && mouseY <= listTop + listH) {
            if (mouseX >= leftX && mouseX <= leftX + leftW) {
                leftScroll.wheel(vertical, 28.0, Math.max(0, leftContentHeight() - listH));
                return true;
            }
            if (mouseX >= rightX && mouseX <= rightX + rightW) {
                rightScroll.wheel(vertical, 28.0, Math.max(0, rightContentHeight() - listH));
                return true;
            }
        }
        return super.mouseScrolled(mouseX, mouseY, horizontal, vertical);
    }

    @Override
    public boolean mouseClicked(MouseButtonEvent event, boolean doubleClick) {
        double mx = event.x();
        double my = event.y();

        if (event.button() == InputConstants.MOUSE_BUTTON_LEFT) {
            // 1. Breadcrumb clicks
            for (CrumbHit hit : crumbHits) {
                if (mx >= hit.x && mx <= hit.x + hit.w && my >= hit.y && my <= hit.y + hit.h) {
                    enterFolder(hit.folderPath);
                    return true;
                }
            }

            // 2. Left pane (Available folders & packs)
            if (mx >= leftX && mx <= leftX + leftW - SCROLLBAR_W - SCROLLBAR_GAP && my >= listTop && my <= listTop + listH) {
                if (handleLeftClick(mx, my)) return true;
            }

            // 3. Right pane (Selected packs: up / down / remove)
            if (mx >= rightX && mx <= rightX + rightW - SCROLLBAR_W - SCROLLBAR_GAP && my >= listTop && my <= listTop + listH) {
                if (handleRightClick(mx, my)) return true;
            }
        }
        boolean handled = super.mouseClicked(event, doubleClick);
        // Refresh replaces the footer during its click. Do not keep focus on the retired button.
        if (handled && getFocused() != null && !children().contains(getFocused())) setFocused(null);
        return handled;
    }

    @Override
    public boolean mouseDragged(MouseButtonEvent event, double dx, double dy) {
        if (packDragArmed >= 0 && event.button() == InputConstants.MOUSE_BUTTON_LEFT) {
            if (!packDrag.dragging() && Math.abs(event.y() - packDragPressY) > com.aurora.client.ui.util.Motion.DRAG_THRESHOLD_PX)
                beginPackDrag();
            if (packDrag.dragging()) return true;
        }
        return super.mouseDragged(event, dx, dy);
    }

    @Override
    public boolean mouseReleased(MouseButtonEvent event) {
        packDragArmed = -1;
        if (packDrag.dragging()) {
            int from = packDrag.from();
            movePack(from, packDrag.release(System.nanoTime()));
            return true;
        }
        return super.mouseReleased(event);
    }

    private void beginPackDrag() {
        int from = packDragArmed, count = selectedEntries.size();
        if (from < 0 || from >= count) { packDragArmed = -1; return; }
        int[] range = com.aurora.client.ui.util.DragReorder.range(count, from,
                i -> selectedEntries.get(i).isFixedPosition());
        float pointer = (float) (packDragPressY - listTop + rightScroll.current());
        packDrag.begin(count, from, range[0], range[1], ROW_H + ROW_GAP, pointer, System.nanoTime());
        packDragLastNs = System.nanoTime();
    }

    /** Commits a drag: the entry steps through the model, which keeps fixed packs in place. */
    private void movePack(int from, int to) {
        if (from == to || from < 0 || from >= selectedEntries.size()) return;
        PackSelectionModel.Entry entry = selectedEntries.get(from);
        for (int step = 0; step < Math.abs(to - from); step++) {
            if (to < from ? !entry.canMoveUp() : !entry.canMoveDown()) break;
            if (to < from) entry.moveUp(); else entry.moveDown();
        }
        rebuildLists();
        if (selectedEntries.size() <= Math.max(from, to)) packDrag.reset();
    }

    /** Advances the drag each frame: pointer follow, edge auto-scroll, settling. */
    private void stepPackDrag(int mouseY, int maxScroll) {
        if (!packDrag.active()) return;
        if (packDrag.cardIndex() >= selectedEntries.size()) { packDrag.reset(); return; }
        long now = System.nanoTime();
        boolean reduced = AuroraConfig.get().reducedMotion;
        double dt = Math.min(0.1, (now - packDragLastNs) / 1e9);
        packDragLastNs = now;
        if (packDrag.dragging()) {
            double depth = mouseY < listTop + DRAG_EDGE_BAND ? mouseY - (listTop + DRAG_EDGE_BAND)
                    : mouseY > listTop + listH - DRAG_EDGE_BAND ? mouseY - (listTop + listH - DRAG_EDGE_BAND) : 0;
            if (depth != 0 && maxScroll > 0)
                rightScroll.set(Math.clamp(rightScroll.current()
                        + DRAG_EDGE_SPEED * Math.clamp(depth / DRAG_EDGE_BAND, -1, 1) * dt, 0, maxScroll));
            packDrag.drag((float) (mouseY - listTop + rightScroll.current()), now, reduced);
        } else {
            packDrag.settle(now, reduced);
        }
    }

    private boolean handleLeftClick(double mx, double my) {
        if (currentView == null) return false;
        int scrollOff = (int) Math.round(leftScroll.current());
        int sectionOffset = 0;

        // ".." Up row
        if (!currentView.searching() && !currentFolder.isEmpty()) {
            int y = listTop + sectionOffset - scrollOff;
            if (my >= y && my <= y + FOLDER_ROW_H) {
                enterFolder(PackFolderTree.parentFolder(currentFolder));
                return true;
            }
            sectionOffset += FOLDER_ROW_H + ROW_GAP;
        }

        // Subfolder rows (O(visible))
        int folderCount = currentView.folders().size();
        PackFolderTree.VisibleRange folderRange = PackFolderTree.visibleRange(
                folderCount, sectionOffset, FOLDER_ROW_H, ROW_GAP, scrollOff, listH);
        for (int i = folderRange.first(); i < folderRange.lastExclusive(); i++) {
            int y = listTop + sectionOffset + i * (FOLDER_ROW_H + ROW_GAP) - scrollOff;
            if (my >= y && my <= y + FOLDER_ROW_H) {
                enterFolder(currentView.folders().get(i).path());
                return true;
            }
        }
        sectionOffset += folderCount * (FOLDER_ROW_H + ROW_GAP);

        // Pack rows (O(visible))
        int packCount = currentView.packs().size();
        PackFolderTree.VisibleRange packRange = PackFolderTree.visibleRange(
                packCount, sectionOffset, ROW_H, ROW_GAP, scrollOff, listH);
        for (int i = packRange.first(); i < packRange.lastExclusive(); i++) {
            int y = listTop + sectionOffset + i * (ROW_H + ROW_GAP) - scrollOff;
            if (my >= y && my <= y + ROW_H) {
                selectAvailablePack(i, false);
                return true;
            }
        }
        return false;
    }

    private boolean handleRightClick(double mx, double my) {
        int scrollOff = (int) Math.round(rightScroll.current());
        int cardW = rightW - SCROLLBAR_W - SCROLLBAR_GAP;
        PackFolderTree.VisibleRange visible = PackFolderTree.visibleRange(
                selectedEntries.size(), 0, ROW_H, ROW_GAP, scrollOff, listH);
        for (int i = visible.first(); i < visible.lastExclusive(); i++) {
            int y = listTop + i * (ROW_H + ROW_GAP) - scrollOff;
            if (my >= y && my <= y + ROW_H) {
                PackSelectionModel.Entry entry = selectedEntries.get(i);
                int btnY = y + (ROW_H - ACTION_BTN) / 2;
                int removeX = rightX + cardW - 6 - ACTION_BTN;
                int downX = removeX - 3 - ACTION_BTN;
                int upX = downX - 3 - ACTION_BTN;

                if (entry.canUnselect() && inBox(mx, my, removeX, btnY, ACTION_BTN, ACTION_BTN)) {
                    unselectSelectedPack(i);
                    return true;
                }
                if (entry.canMoveDown() && inBox(mx, my, downX, btnY, ACTION_BTN, ACTION_BTN)) {
                    reorderSelectedPack(i, false);
                    return true;
                }
                if (entry.canMoveUp() && inBox(mx, my, upX, btnY, ACTION_BTN, ACTION_BTN)) {
                    reorderSelectedPack(i, true);
                    return true;
                }
                // The row's body arms a drag; it starts once the pointer travels.
                if (entry.canMoveUp() || entry.canMoveDown()) {
                    packDragArmed = i;
                    packDragPressY = my;
                }
                return true;
            }
        }
        return false;
    }

    private static boolean inBox(double mx, double my, int x, int y, int w, int h) {
        return mx >= x && mx <= x + w && my >= y && my <= y + h;
    }

    private void focusSearch() {
        setFocused(searchField);
        searchField.moveCursorToEnd(false);
        searchField.setHighlightPos(0);
    }

    @Override
    public boolean keyPressed(KeyEvent event) {
        int key = event.key();
        if (key == InputConstants.KEY_ESCAPE && packDrag.dragging()) {
            packDragArmed = -1;
            packDrag.cancel(System.nanoTime());
            return true;
        }
        if (key == InputConstants.KEY_ESCAPE) {
            if (searchField != null && !searchQuery.isEmpty()) {
                searchField.setValue("");
                this.setFocused(null);
                return true;
            }
            if (!currentFolder.isEmpty()) {
                enterFolder(PackFolderTree.parentFolder(currentFolder));
                return true;
            }
            commitAndClose();
            return true;
        }
        if (key == InputConstants.KEY_F && event.hasControlDown() && searchField != null) {
            focusSearch();
            return true;
        }
        if (key == InputConstants.KEY_BACKSPACE && (searchField == null || !searchField.isFocused())
                && !currentFolder.isEmpty()) {
            pendingFocusKey = "left:first";
            enterFolder(PackFolderTree.parentFolder(currentFolder));
            return true;
        }
        // Pressing Down from the search box jumps straight into the first matching pack/folder row.
        if (key == InputConstants.KEY_DOWN && searchField != null && searchField.isFocused()) {
            SemanticActionControl firstLeft = focusKeys.get("left:first");
            if (firstLeft != null && firstLeft.canReceiveFocus()) {
                this.setFocused(firstLeft);
                revealFocusedControl(firstLeft);
                return true;
            }
        }

        GuiEventListener before = this.getFocused();
        // Horizontal navigation:
        // - In the left pane, Right jumps to the first selected pack in the right pane.
        // - In the right pane, Left/Right rove Move Up / Move Down / Remove, and Left from
        //   the leftmost enabled action jumps back to the left pane.
        if (key == InputConstants.KEY_RIGHT && before instanceof SemanticActionControl currentCtrl
                && leftControlTop.containsKey(currentCtrl)) {
            SemanticActionControl firstRight = focusKeys.get("right:first");
            if (firstRight != null && firstRight.canReceiveFocus()) {
                this.setFocused(firstRight);
                revealFocusedControl(firstRight);
                return true;
            }
        }
        if ((key == InputConstants.KEY_LEFT || key == InputConstants.KEY_RIGHT)
                && before instanceof SemanticActionControl currentCtrl) {
            int dir = key == InputConstants.KEY_RIGHT ? 1 : -1;
            if (roveSelectedRowHorizontal(currentCtrl, dir)) {
                revealFocusedControl(this.getFocused());
                return true;
            }
            if (dir < 0 && rightControlTop.containsKey(currentCtrl)) {
                SemanticActionControl firstLeft = focusKeys.get("left:first");
                if (firstLeft != null && firstLeft.canReceiveFocus()) {
                    this.setFocused(firstLeft);
                    revealFocusedControl(firstLeft);
                    return true;
                }
            }
        }

        boolean handled = SemanticControlGroup.rove(before, event, this::setFocused)
                || super.keyPressed(event);
        if (FocusReveal.navigation(event) && before != this.getFocused()) {
            revealFocusedControl(this.getFocused());
        }
        return handled;
    }

    private boolean roveSelectedRowHorizontal(SemanticActionControl current, int delta) {
        for (SelectedRowControls row : selectedRowControls) {
            SemanticActionControl[] actions = {row.up(), row.down(), row.remove()};
            int idx = -1;
            for (int i = 0; i < actions.length; i++) {
                if (actions[i] == current) { idx = i; break; }
            }
            if (idx < 0) continue;
            for (int step = 1; step < actions.length; step++) {
                int nextIdx = idx + step * delta;
                if (nextIdx < 0 || nextIdx >= actions.length) return false;
                SemanticActionControl candidate = actions[nextIdx];
                if (candidate != null && candidate.canReceiveFocus()) {
                    this.setFocused(candidate);
                    return true;
                }
            }
            return false;
        }
        return false;
    }

    @Override
    public void extractBackground(GuiGraphicsExtractor g, int mouseX, int mouseY, float delta) {
        int canvas = MaterialSurface.color(ThemeToken.MATERIAL_CANVAS);
        if (Minecraft.getInstance().level == null) {
            g.fill(0, 0, width, height, canvas);
        } else {
            g.blurBeforeThisStratum();
            g.fill(0, 0, width, height, ThemeManager.withAlpha(canvas, 104));
            int rail = ThemeManager.withAlpha(canvas, 126);
            g.fill(0, 0, width, headerH, rail);
            g.fill(0, footerTop, width, height, rail);
        }
        int border = MaterialSurface.color(ThemeToken.MATERIAL_BORDER);
        g.fill(0, headerH - 1, width, headerH, border);
        g.fill(0, footerTop, width, footerTop + 1, border);
    }

    @Override
    public void extractRenderState(GuiGraphicsExtractor ctx, int mouseX, int mouseY, float delta) {
        PackIconLoader.drainReady();
        boolean reduced = AuroraConfig.get().reducedMotion;
        leftScroll.reducedMotion(reduced).advance(Math.max(0, leftContentHeight() - listH));
        rightScroll.reducedMotion(reduced).advance(Math.max(0, rightContentHeight() - listH));
        semanticHost.beginAvailabilitySweep();
        syncScrollFocusTargets();

        int onBg = MaterialSurface.color(ThemeToken.ON_BACKGROUND);
        int secondary = ThemeManager.color(ThemeToken.ON_BACKGROUND_SECONDARY);
        int accent = MaterialSurface.color(ThemeToken.ACCENT);

        // Title in Aurora's TITLE role, centred in vanilla's header band (non-shadowed).
        String headerTitle = AuroraFontRenderer.ellipsizeRole(this.font, "Resource Packs",
                this.width - 16, AuroraFontRenderer.Role.TITLE);
        Component titleRole = AuroraFontRenderer.role(headerTitle, AuroraFontRenderer.Role.TITLE);
        ctx.text(this.font, titleRole, (this.width - this.font.width(titleRole)) / 2, titleY, onBg, false);

        // Left heading: clickable breadcrumbs with the folder's counts; right heading: the selection.
        renderLeftHeading(ctx, mouseX, mouseY, onBg, secondary, accent);
        int headingY = AuroraFontRenderer.roleTextY(this.font, crumbY, crumbH, AuroraFontRenderer.Role.HEADING);
        String rightHeading = AuroraFontRenderer.ellipsizeRole(this.font,
                "Selected (" + selectedEntries.size() + ")", rightW, AuroraFontRenderer.Role.HEADING);
        ctx.text(this.font, AuroraFontRenderer.role(rightHeading, AuroraFontRenderer.Role.HEADING),
                rightX, headingY, onBg, false);

        // Left & Right lists
        renderLeftPane(ctx, mouseX, mouseY, onBg, secondary, accent);
        renderRightPane(ctx, mouseX, mouseY, onBg, secondary, accent);

        // Widgets (buttons & search EditBox)
        // The shared search field draws its own trailing magnifier.
        super.extractRenderState(ctx, mouseX, mouseY, delta);

        // Toast notifications & icon-action tooltips
        toast.render(ctx, this.font, this.width, this.height, Math.round(MaterialSurface.FIELD_RADIUS));
        com.aurora.client.ui.component.TooltipPresenter.draw(ctx, 0, 0, this.width, this.height);
        semanticHost.finishAvailabilitySweep();
    }

    private void renderLeftHeading(GuiGraphicsExtractor ctx, int mouseX, int mouseY,
                                   int onBg, int secondary, int accent) {
        crumbHits.clear();
        if (currentView == null) return;
        int textY = AuroraFontRenderer.textY(this.font, crumbY, crumbH);
        int headingY = AuroraFontRenderer.roleTextY(this.font, crumbY, crumbH, AuroraFontRenderer.Role.HEADING);
        int headingRight = leftX + leftW - SCROLLBAR_W - SCROLLBAR_GAP;
        int packs = currentView.packs().size();
        if (currentView.searching()) {
            // Search spans every folder; Escape clears it. The crumb controls sit out this frame.
            String heading = AuroraFontRenderer.ellipsizeRole(this.font,
                    "Matches in all folders (" + packs + ")", headingRight - leftX, AuroraFontRenderer.Role.HEADING);
            ctx.text(this.font, AuroraFontRenderer.role(heading, AuroraFontRenderer.Role.HEADING),
                    leftX, headingY, onBg, false);
            return;
        }

        // The counts sit right-aligned and give way to the breadcrumbs when the column is narrow.
        int folders = currentView.folders().size();
        String counts = (folders > 0 ? folders + (folders == 1 ? " folder \u00b7 " : " folders \u00b7 ") : "")
                + packs + (packs == 1 ? " pack" : " packs");
        int countsW = this.font.width(counts);
        int maxRight = headingRight;
        if (headingRight - countsW - 8 - leftX >= 90) {
            ctx.text(this.font, counts, headingRight - countsW, textY, secondary, false);
            maxRight = headingRight - countsW - 8;
        }

        int x = leftX;
        List<PackFolderTree.Breadcrumb> crumbs = currentView.breadcrumbs();
        for (int i = 0; i < crumbs.size(); i++) {
            PackFolderTree.Breadcrumb crumb = crumbs.get(i);
            boolean isLast = i == crumbs.size() - 1;
            int remaining = maxRight - x - 10;
            if (remaining <= 20) break;
            String label = isLast
                    ? AuroraFontRenderer.ellipsizeRole(this.font, crumb.label(), Math.min(remaining, 140), AuroraFontRenderer.Role.HEADING)
                    : AuroraFontRenderer.ellipsize(this.font, crumb.label(), Math.min(remaining, 140), 0);
            Component rendered = isLast ? AuroraFontRenderer.role(label, AuroraFontRenderer.Role.HEADING) : Component.literal(label);
            int w = this.font.width(rendered) + 10;
            SemanticActionControl ctrl = i < crumbControls.size() ? crumbControls.get(i) : null;
            if (ctrl != null) {
                ctrl.setBounds(x, crumbY, w, crumbH);
                ctrl.setAvailable(true);
                ctrl.updatePointer(mouseX, mouseY);
            }
            boolean focused = ctrl != null && ctrl.isFocused();
            boolean hovered = inBox(mouseX, mouseY, x, crumbY, w, crumbH);
            // Focus is carried by the canonical hairline, never by a tint fill (design language §8 / glass rule 9).
            if (hovered && !isLast) {
                MaterialSurface.peerHover(ctx, x, crumbY, w, crumbH, MaterialSurface.FIELD_RADIUS, 1f);
            }
            if (focused) {
                RenderUtil.drawRoundedOutlineAA(ctx, x, crumbY, w, crumbH, MaterialSurface.FIELD_RADIUS, 1f,
                        ThemeManager.withAlpha(accent, 0x99));
            }
            ctx.text(this.font, rendered, x + 5, isLast ? headingY : textY,
                    isLast ? onBg : (hovered ? onBg : secondary), false);
            crumbHits.add(new CrumbHit(x, crumbY, w, crumbH, crumb.path()));
            x += w;
            if (!isLast) {
                MaterialIconRenderer.drawIcon(ctx, this.font, ICON_CHEVRON,
                        x + 5f, crumbY + crumbH / 2f, 10f, secondary);
                x += 10;
            }
        }
    }

    private void renderLeftPane(GuiGraphicsExtractor ctx, int mouseX, int mouseY,
                                int onBg, int secondary, int accent) {
        int cardW = leftW - SCROLLBAR_W - SCROLLBAR_GAP;
        if (cardW <= 0 || listH <= 0) return; // no room: an empty scissor would crash the frame
        int maxScroll = Math.max(0, leftContentHeight() - listH);
        int scrollOff = (int) Math.round(leftScroll.current());

        ctx.enableScissor(leftX, listTop, leftX + leftW, listTop + listH);

        if (currentView != null) {
            int sectionOffset = 0;

            // ".." Up row
            if (!currentView.searching() && !currentFolder.isEmpty()) {
                int y = listTop + sectionOffset - scrollOff;
                boolean visible = y + FOLDER_ROW_H >= listTop && y <= listTop + listH;
                if (upFolderControl != null) {
                    upFolderControl.setBounds(leftX, y, cardW, FOLDER_ROW_H);
                    upFolderControl.setAvailable(visible);
                    upFolderControl.updatePointer(mouseX, mouseY);
                }
                if (visible) {
                    boolean hover = inBox(mouseX, mouseY, leftX, y, cardW, FOLDER_ROW_H)
                            && mouseY >= listTop && mouseY <= listTop + listH;
                    boolean focused = upFolderControl != null && upFolderControl.isFocused();
                    drawFolderRow(ctx, leftX, y, cardW, ICON_BACK, "..", "Up a folder", hover, focused, onBg, secondary, accent, false);
                }
                sectionOffset += FOLDER_ROW_H + ROW_GAP;
            }

            // Child folder rows (viewport-culled to visible indices only)
            int folderCount = currentView.folders().size();
            PackFolderTree.VisibleRange folderRange = PackFolderTree.visibleRange(
                    folderCount, sectionOffset, FOLDER_ROW_H, ROW_GAP, scrollOff, listH);
            for (int i = folderRange.first(); i < folderRange.lastExclusive(); i++) {
                int y = listTop + sectionOffset + i * (FOLDER_ROW_H + ROW_GAP) - scrollOff;
                PackFolderTree.FolderEntry folder = currentView.folders().get(i);
                SemanticActionControl ctrl = i < folderControls.size() ? folderControls.get(i) : null;
                if (ctrl != null) {
                    ctrl.setBounds(leftX, y, cardW, FOLDER_ROW_H);
                    ctrl.setAvailable(true);
                    ctrl.updatePointer(mouseX, mouseY);
                }
                boolean hover = inBox(mouseX, mouseY, leftX, y, cardW, FOLDER_ROW_H)
                        && mouseY >= listTop && mouseY <= listTop + listH;
                boolean focused = ctrl != null && ctrl.isFocused();
                String countLabel = folder.packCount() == 0
                        ? "Empty"
                        : folder.packCount() + (folder.packCount() == 1 ? " pack" : " packs");
                drawFolderRow(ctx, leftX, y, cardW, ICON_FOLDER, folder.name(), countLabel, hover, focused, onBg, secondary, accent, true);
            }
            sectionOffset += folderCount * (FOLDER_ROW_H + ROW_GAP);

            // Pack rows (viewport-culled to visible indices only)
            int packCount = currentView.packs().size();
            PackFolderTree.VisibleRange packRange = PackFolderTree.visibleRange(
                    packCount, sectionOffset, ROW_H, ROW_GAP, scrollOff, listH);
            for (int i = packRange.first(); i < packRange.lastExclusive(); i++) {
                int y = listTop + sectionOffset + i * (ROW_H + ROW_GAP) - scrollOff;
                PackFolderTree.PackItem item = currentView.packs().get(i);
                SemanticActionControl ctrl = i < availablePackControls.size() ? availablePackControls.get(i) : null;
                if (ctrl != null) {
                    ctrl.setBounds(leftX, y, cardW, ROW_H);
                    ctrl.setAvailable(true);
                    ctrl.updatePointer(mouseX, mouseY);
                }
                boolean hover = inBox(mouseX, mouseY, leftX, y, cardW, ROW_H)
                        && mouseY >= listTop && mouseY <= listTop + listH;
                boolean focused = ctrl != null && ctrl.isFocused();
                PackSelectionModel.Entry entry = item.originalIndex() >= 0 && item.originalIndex() < unselectedEntries.size()
                        ? unselectedEntries.get(item.originalIndex()) : null;
                drawAvailablePackRow(ctx, leftX, y, cardW, item, entry, hover, focused, onBg, secondary, accent, mouseX, mouseY);
            }

            if (currentView.folders().isEmpty() && currentView.packs().isEmpty()) {
                int stateTop = listTop + sectionOffset - scrollOff;
                int stateH = Math.max(0, listTop + listH - stateTop);
                com.aurora.client.ui.component.ListStateView.Spec spec = currentView.searching()
                        ? com.aurora.client.ui.component.ListStateView.noResults("resource packs", searchQuery)
                        : com.aurora.client.ui.component.ListStateView.empty(
                                IconCatalog.glyph("folder_open"),
                                "No available packs here",
                                "Drop packs into resourcepacks/ or open another folder");
                com.aurora.client.ui.component.ListStateView.render(ctx, this.font, leftX, stateTop, cardW, stateH, spec);
            }
        }
        ctx.disableScissor();

        if (maxScroll > 0) {
            int sbX = leftX + leftW - SCROLLBAR_W;
            ScrollbarChrome.track(ctx, sbX, listTop, listH, ThemeToken.ON_BACKGROUND);
            int guiScale = this.minecraft != null ? this.minecraft.getWindow().getGuiScale() : 2;
            ScrollbarChrome.draw(ctx, sbX,
                    ScrollbarChrome.thumb(leftScroll, listTop, listH, maxScroll, 24.0, guiScale),
                    inBox(mouseX, mouseY, sbX - 4, listTop, SCROLLBAR_W + 8, listH),
                    ThemeToken.ON_BACKGROUND);
        }
    }

    private void renderRightPane(GuiGraphicsExtractor ctx, int mouseX, int mouseY,
                                 int onBg, int secondary, int accent) {
        int cardW = rightW - SCROLLBAR_W - SCROLLBAR_GAP;
        if (cardW <= 0 || listH <= 0) return;
        int maxScroll = Math.max(0, rightContentHeight() - listH);
        int scrollOff = (int) Math.round(rightScroll.current());

        stepPackDrag(mouseY, maxScroll);
        scrollOff = (int) Math.round(rightScroll.current());
        boolean dragging = packDrag.active();
        ctx.enableScissor(rightX, listTop, rightX + rightW, listTop + listH);
        PackFolderTree.VisibleRange visible = PackFolderTree.visibleRange(
                selectedEntries.size(), 0, ROW_H, ROW_GAP, scrollOff, listH);
        // Parting rows can slide one pitch into view from either edge.
        int first = dragging ? Math.max(0, visible.first() - 1) : visible.first();
        int last = dragging ? Math.min(selectedEntries.size(), visible.lastExclusive() + 1) : visible.lastExclusive();

        for (int i = first; i < last; i++) {
            if (packDrag.hides(i)) continue;
            int y = listTop + i * (ROW_H + ROW_GAP) - scrollOff;
            PackSelectionModel.Entry entry = selectedEntries.get(i);
            SelectedRowControls rowCtrls = i < selectedRowControls.size() ? selectedRowControls.get(i) : null;
            boolean hover = !dragging && inBox(mouseX, mouseY, rightX, y, cardW, ROW_H)
                    && mouseY >= listTop && mouseY <= listTop + listH;
            float offset = packDrag.offset(i);
            if (offset != 0f) { ctx.pose().pushMatrix(); ctx.pose().translate(0f, offset); }
            try {
                drawSelectedPackRow(ctx, rightX, y, cardW, entry, rowCtrls, hover, mouseX, mouseY, onBg, secondary, accent);
            } finally {
                if (offset != 0f) ctx.pose().popMatrix();
            }
        }
        if (dragging) drawLiftedPack(ctx, cardW, scrollOff, onBg, secondary, accent);
        if (selectedEntries.isEmpty()) {
            com.aurora.client.ui.component.ListStateView.render(ctx, this.font, rightX, listTop, cardW, listH,
                    com.aurora.client.ui.component.ListStateView.empty(
                            IconCatalog.glyph("inventory_2"),
                            "No selected packs",
                            "Click a pack on the left to enable it"));
        }
        ctx.disableScissor();

        if (maxScroll > 0) {
            int sbX = rightX + rightW - SCROLLBAR_W;
            ScrollbarChrome.track(ctx, sbX, listTop, listH, ThemeToken.ON_BACKGROUND);
            int guiScale = this.minecraft != null ? this.minecraft.getWindow().getGuiScale() : 2;
            ScrollbarChrome.draw(ctx, sbX,
                    ScrollbarChrome.thumb(rightScroll, listTop, listH, maxScroll, 24.0, guiScale),
                    inBox(mouseX, mouseY, sbX - 4, listTop, SCROLLBAR_W + 8, listH),
                    ThemeToken.ON_BACKGROUND);
        }
    }

    /**
     * The dragged pack: the real row, lifted (scale and a deepening soft shadow) and lit as a
     * hovered enabled card. Its controls stay where they are; this is only its picture.
     */
    private void drawLiftedPack(GuiGraphicsExtractor ctx, int cardW, int scrollOff, int onBg, int secondary, int accent) {
        int index = packDrag.cardIndex();
        if (index < 0 || index >= selectedEntries.size()) return;
        float lift = Math.max(0f, packDrag.lift());
        float top = listTop + packDrag.cardY() - scrollOff, scale = packDrag.scale();
        ctx.pose().pushMatrix();
        try {
            ctx.pose().translate(rightX + cardW / 2f, top + ROW_H / 2f);
            ctx.pose().scale(scale, scale);
            ctx.pose().translate(-cardW / 2f, -ROW_H / 2f);
            com.aurora.client.util.AuroraShapes.dropShadow(ctx, 0, Math.round(2 + 3 * lift), cardW, ROW_H,
                    MaterialSurface.CARD_RADIUS, Math.min(1f, .5f * lift));
            drawSelectedPackRow(ctx, 0, 0, cardW, selectedEntries.get(index), null, true, -1, -1, onBg, secondary, accent);
        } finally {
            ctx.pose().popMatrix();
        }
    }

    private void drawFolderRow(GuiGraphicsExtractor ctx, int x, int y, int w,
                               String iconGlyph, String name, String countText,
                               boolean hover, boolean focused, int onBg, int secondary, int accent, boolean showChevron) {
        float r = MaterialSurface.CARD_RADIUS;
        // Flat like an OFF feature card; only applied packs are raised (owner, 2026-12-09).
        // Focus uses the canonical 1 px accent hairline only — never tinting the row surface.
        MaterialSurface.selection(ctx, x, y, w, FOLDER_ROW_H, r, false, hover ? 0.8f : 0f);
        if (focused) {
            RenderUtil.drawRoundedOutlineAA(ctx, x, y, w, FOLDER_ROW_H, r, 1f,
                    ThemeManager.withAlpha(accent, 0x99));
        }
        MaterialIconRenderer.drawIcon(ctx, this.font, iconGlyph,
                x + 15f, y + FOLDER_ROW_H / 2f, 14f, showChevron ? accent : secondary);

        int countW = this.font.width(countText);
        int rightReserve = countW + (showChevron ? 22 : 10);
        int nameX = x + 28;
        int nameMax = Math.max(20, w - (nameX - x) - rightReserve - 6);
        String fittedName = AuroraFontRenderer.ellipsize(this.font, name, nameMax, 0);
        int textY = AuroraFontRenderer.textY(this.font, y, FOLDER_ROW_H);
        ctx.text(this.font, fittedName, nameX, textY, onBg, false);

        int countX = x + w - rightReserve;
        ctx.text(this.font, countText, countX, textY, secondary, false);
        if (showChevron) {
            MaterialIconRenderer.drawIcon(ctx, this.font, ICON_CHEVRON,
                    x + w - 10f, y + FOLDER_ROW_H / 2f, 12f, secondary);
        }
    }

    private void drawAvailablePackRow(GuiGraphicsExtractor ctx, int x, int y, int w,
                                      PackFolderTree.PackItem item, PackSelectionModel.Entry entry,
                                      boolean hover, boolean focused, int onBg, int secondary, int accent,
                                      int mouseX, int mouseY) {
        float r = MaterialSurface.CARD_RADIUS;
        // Not applied, so it wears the OFF feature card's flat face (owner, 2026-12-09).
        // Focus uses the canonical 1 px accent hairline only — never tinting the row surface.
        MaterialSurface.selection(ctx, x, y, w, ROW_H, r, false, hover ? 0.8f : 0f);
        if (focused) {
            RenderUtil.drawRoundedOutlineAA(ctx, x, y, w, ROW_H, r, 1f,
                    ThemeManager.withAlpha(accent, 0x99));
        }

        int iconX = x + 6;
        int iconY = y + (ROW_H - ICON_SIZE) / 2;
        drawPackIcon(ctx, item.id(), iconX, iconY, ICON_SIZE, secondary);

        int addX = x + w - 6 - ACTION_BTN;
        int addY = y + (ROW_H - ACTION_BTN) / 2;
        int textX = iconX + ICON_SIZE + 8;
        int textMax = Math.max(24, addX - textX - 6);

        // Name over a caption (§4.1): the folder, description or compatibility note.
        int lineY = AuroraFontRenderer.labelOverCaptionY(this.font, y, ROW_H);
        String title = AuroraFontRenderer.ellipsize(this.font, item.title(), textMax, 0);
        ctx.text(this.font, title, textX, lineY, onBg, false);

        PackCompatibility availCompat = compatibilityOf(entry);
        String sub = buildSubtitle(item.folderPath(), item.description(),
                availCompat,
                currentView != null && currentView.searching());
        int subColor = entry != null && !availCompat.isCompatible()
                ? ThemeManager.color(ThemeToken.STATUS_WARNING) : secondary;
        String fittedSub = AuroraFontRenderer.ellipsizeCaption(this.font, sub, textMax);
        ctx.text(this.font, AuroraFontRenderer.caption(fittedSub),
                textX, AuroraFontRenderer.captionUnder(this.font, lineY), subColor, false);
        offerFullText("pack-text:" + item.id(), item.title(), title, sub, fittedSub, textX, y, textMax, mouseX, mouseY);

        if (entry != null && entry.canSelect()) {
            MaterialSurface.control(ctx, addX, addY, ACTION_BTN, ACTION_BTN, MaterialSurface.FIELD_RADIUS,
                    false, false, false, hover ? 1f : 0f, 0f);
            MaterialIconRenderer.drawIcon(ctx, this.font, ICON_ADD,
                    addX + ACTION_BTN / 2f, addY + ACTION_BTN / 2f, 12f, hover ? accent : onBg);
        }
    }

    /**
     * The full name and description when either line was cut to fit (DESIGN_LANGUAGE section 4.1:
     * truncated text is exposed through a tooltip). Only over the text, so the row's buttons keep
     * their own tooltips.
     */
    private static void offerFullText(String key, String title, String fittedTitle, String sub, String fittedSub,
                                      int textX, int y, int textMax, int mouseX, int mouseY) {
        if (title.equals(fittedTitle) && sub.equals(fittedSub)) return;
        if (mouseX < textX || mouseX >= textX + textMax || mouseY < y || mouseY >= y + ROW_H) return;
        com.aurora.client.ui.component.TooltipPresenter.offer(key, sub.isEmpty() ? title : title + ": " + sub,
                textX, y, textMax, ROW_H);
    }

    private void drawSelectedPackRow(GuiGraphicsExtractor ctx, int x, int y, int w,
                                     PackSelectionModel.Entry entry, SelectedRowControls rowCtrls,
                                     boolean hover, int mouseX, int mouseY, int onBg, int secondary, int accent) {
        float r = MaterialSurface.CARD_RADIUS;
        // A selected pack is on, so it wears the enabled feature card's glazed face (owner, 2026-12-07).
        MaterialSurface.selection(ctx, x, y, w, ROW_H, r, true, hover ? 0.8f : 0f);

        int iconX = x + 6;
        int iconY = y + (ROW_H - ICON_SIZE) / 2;
        drawPackIcon(ctx, entry.getId(), iconX, iconY, ICON_SIZE, secondary);

        int btnY = y + (ROW_H - ACTION_BTN) / 2;
        int removeX = x + w - 6 - ACTION_BTN;
        int downX = removeX - 3 - ACTION_BTN;
        int upX = downX - 3 - ACTION_BTN;
        boolean canUp = rowCtrls != null ? rowCtrls.canUp() : entry.canMoveUp();
        boolean canDown = rowCtrls != null ? rowCtrls.canDown() : entry.canMoveDown();
        boolean canRemove = rowCtrls != null ? rowCtrls.canRemove() : entry.canUnselect();
        boolean hasControls = canRemove || canUp || canDown;
        int controlsLeft = hasControls ? upX : (x + w - 48);

        int textX = iconX + ICON_SIZE + 8;
        int textMax = Math.max(24, controlsLeft - textX - 6);

        PackCompatibility selCompat = compatibilityOf(entry);
        String rawTitle;
        String sub;
        if (rowCtrls != null) {
            rawTitle = rowCtrls.title();
            sub = rowCtrls.subtitle();
        } else {
            PackMeta m = metaOf(entry);
            rawTitle = m.title();
            sub = buildSubtitle(m.folderPath(), m.description(), selCompat, !m.folderPath().isEmpty());
        }
        int lineY = AuroraFontRenderer.labelOverCaptionY(this.font, y, ROW_H);
        String title = AuroraFontRenderer.ellipsize(this.font, rawTitle, textMax, 0);
        ctx.text(this.font, title, textX, lineY, onBg, false);

        int subColor = !selCompat.isCompatible()
                ? ThemeManager.color(ThemeToken.STATUS_WARNING) : secondary;
        String fittedSub = AuroraFontRenderer.ellipsizeCaption(this.font, sub, textMax);
        ctx.text(this.font, AuroraFontRenderer.caption(fittedSub),
                textX, AuroraFontRenderer.captionUnder(this.font, lineY), subColor, false);
        offerFullText("pack-text:" + entry.getId(), rawTitle, title, sub, fittedSub,
                textX, y, textMax, mouseX, mouseY);

        if (hasControls) {
            if (canUp) {
                SemanticActionControl upCtrl = rowCtrls != null ? rowCtrls.up() : null;
                if (upCtrl != null) {
                    upCtrl.setBounds(upX, btnY, ACTION_BTN, ACTION_BTN);
                    upCtrl.setAvailable(true);
                    upCtrl.updatePointer(mouseX, mouseY);
                }
                boolean upHover = inBox(mouseX, mouseY, upX, btnY, ACTION_BTN, ACTION_BTN);
                boolean upFocus = upCtrl != null && upCtrl.isFocused();
                drawMiniAction(ctx, upX, btnY, ICON_UP, upHover, upFocus, onBg, accent);
                Object tipKey = upCtrl != null ? upCtrl : entry.getId() + ":up";
                if (upHover) com.aurora.client.ui.component.TooltipPresenter.offer(tipKey, "Move up", upX, btnY, ACTION_BTN, ACTION_BTN);
                else if (upFocus) com.aurora.client.ui.component.TooltipPresenter.offerFocused(tipKey, "Move up", upX, btnY, ACTION_BTN, ACTION_BTN);
            }
            if (canDown) {
                SemanticActionControl downCtrl = rowCtrls != null ? rowCtrls.down() : null;
                if (downCtrl != null) {
                    downCtrl.setBounds(downX, btnY, ACTION_BTN, ACTION_BTN);
                    downCtrl.setAvailable(true);
                    downCtrl.updatePointer(mouseX, mouseY);
                }
                boolean downHover = inBox(mouseX, mouseY, downX, btnY, ACTION_BTN, ACTION_BTN);
                boolean downFocus = downCtrl != null && downCtrl.isFocused();
                drawMiniAction(ctx, downX, btnY, ICON_DOWN, downHover, downFocus, onBg, accent);
                Object tipKey = downCtrl != null ? downCtrl : entry.getId() + ":down";
                if (downHover) com.aurora.client.ui.component.TooltipPresenter.offer(tipKey, "Move down", downX, btnY, ACTION_BTN, ACTION_BTN);
                else if (downFocus) com.aurora.client.ui.component.TooltipPresenter.offerFocused(tipKey, "Move down", downX, btnY, ACTION_BTN, ACTION_BTN);
            }
            if (canRemove) {
                SemanticActionControl removeCtrl = rowCtrls != null ? rowCtrls.remove() : null;
                if (removeCtrl != null) {
                    removeCtrl.setBounds(removeX, btnY, ACTION_BTN, ACTION_BTN);
                    removeCtrl.setAvailable(true);
                    removeCtrl.updatePointer(mouseX, mouseY);
                }
                int danger = ThemeManager.color(ThemeToken.STATUS_ERROR);
                boolean remHover = inBox(mouseX, mouseY, removeX, btnY, ACTION_BTN, ACTION_BTN);
                boolean remFocus = removeCtrl != null && removeCtrl.isFocused();
                drawMiniAction(ctx, removeX, btnY, ICON_CLOSE, remHover, remFocus, onBg, danger);
                Object tipKey = removeCtrl != null ? removeCtrl : entry.getId() + ":remove";
                if (remHover) com.aurora.client.ui.component.TooltipPresenter.offer(tipKey, "Remove pack", removeX, btnY, ACTION_BTN, ACTION_BTN);
                else if (remFocus) com.aurora.client.ui.component.TooltipPresenter.offerFocused(tipKey, "Remove pack", removeX, btnY, ACTION_BTN, ACTION_BTN);
            }
        } else {
            ctx.text(this.font, "Required", x + w - 46, AuroraFontRenderer.textY(this.font, y, ROW_H), secondary, false);
        }
    }

    private void drawMiniAction(GuiGraphicsExtractor ctx, int x, int y, String glyph,
                                boolean hovered, boolean focused, int onBg, int activeColor) {
        // Unified raised cached face; hover lifts icon color, focus draws the canonical 1 px hairline (never tint).
        MaterialSurface.control(ctx, x, y, ACTION_BTN, ACTION_BTN, MaterialSurface.FIELD_RADIUS,
                false, false, false, hovered ? 1f : 0f, 0f);
        if (focused) {
            RenderUtil.drawRoundedOutlineAA(ctx, x, y, ACTION_BTN, ACTION_BTN, MaterialSurface.FIELD_RADIUS, 1f,
                    ThemeManager.withAlpha(MaterialSurface.color(ThemeToken.ACCENT), 0x99));
        }
        MaterialIconRenderer.drawIcon(ctx, this.font, glyph,
                x + ACTION_BTN / 2f, y + ACTION_BTN / 2f, 11f, hovered ? activeColor : onBg);
    }

    private void drawPackIcon(GuiGraphicsExtractor ctx, String packId, int x, int y, int size, int secondary) {
        Pack pack = packById.get(packId);
        PackIconLoader.LoadedIcon icon = PackIconLoader.request(pack);
        if (icon != null) {
            ctx.blit(NativePipelines.GUI_TEXTURED, icon.textureId(),
                    x, y, 0f, 0f, size, size, size, size);
        } else {
            MaterialSurface.cached(ctx, x, y, size, size, MaterialSurface.FIELD_RADIUS,
                    ThemeManager.withAlpha(MaterialSurface.color(ThemeToken.SURFACE_VARIANT), 170), 0, 0, false);
            MaterialIconRenderer.drawIcon(ctx, this.font, ICON_PACK,
                    x + size / 2f, y + size / 2f, 14f, secondary);
        }
    }

    private static String buildSubtitle(String folder, String description, PackCompatibility compat, boolean showFolder) {
        StringBuilder sb = new StringBuilder();
        if (!compat.isCompatible()) sb.append("Incompatible • ");
        if (showFolder && folder != null && !folder.isEmpty()) {
            sb.append(folder);
            if (description != null && !description.isBlank()) sb.append(" • ");
        }
        if (description != null && !description.isBlank()) {
            sb.append(description.replace('\n', ' ').trim());
        } else if (sb.isEmpty()) {
            sb.append("Resource pack");
        }
        return sb.toString();
    }
}
