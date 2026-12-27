package com.aurora.client.memory;

import com.aurora.client.adapter.NativeGui;

import com.aurora.client.adapter.NativeUi;
import com.aurora.client.config.AuroraConfig;
import com.aurora.client.screen.FeatureIcons;
import com.aurora.client.screen.ManagerListScreen;
import com.aurora.client.theme.ThemeManager;
import com.aurora.client.theme.ThemeToken;
import com.aurora.client.ui.component.Button;
import com.aurora.client.ui.component.ButtonWidget;
import com.aurora.client.ui.component.GlassEditBox;
import com.aurora.client.ui.component.GlassSurface;
import com.aurora.client.ui.component.ListStateView;
import com.aurora.client.ui.component.MaterialSurface;
import com.aurora.client.ui.component.SegmentedControl;
import com.aurora.client.ui.interaction.MinecraftSemanticFeedback;
import com.aurora.client.ui.interaction.SemanticAction;
import com.aurora.client.ui.interaction.SemanticActionControl;
import com.aurora.client.ui.render.blur.BlurPanelRenderer;
import com.aurora.client.ui.util.AuroraFontRenderer;
import com.aurora.client.ui.util.RenderUtil;
import com.aurora.client.ui.util.TextAlignment;
import com.aurora.client.ui.util.UiDensity;
import com.aurora.client.ui.util.WordWrap;
import com.aurora.client.util.AuroraTheme;
import com.mojang.blaze3d.platform.InputConstants;
import net.minecraft.SharedConstants;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.client.input.CharacterEvent;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.Component;

import java.nio.file.Path;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;

/**
 * Memory's library (ADR 0012): every clip and recording with a thumbnail,
 * kind, duration, markers, date, size and server (omitted in Streamer Mode),
 * plus name search and sorting (Newest, Oldest, Longest, Largest). Click a
 * name to rename it. Watch asks before leaving a world. Actions includes
 * a two-step move to Trash with Undo.
 */
public final class MemoryLibraryScreen extends ManagerListScreen<MemoryClips.Entry> implements MemoryViewer.ReviewSource {
    private static final int ROW_H = 48;
    private static final int ROW_GAP = 6;
    private final MemorySearchCursor cursor = new MemorySearchCursor(ROW_H, ROW_GAP);
    private static final int ROW_INSET = 6;
    /** The name line; the rename field (16 high, its text 4 below its top) sits on it and ends above the details at {@link #DETAILS_Y}. */
    private static final int NAME_Y = 6;
    private static final int DETAILS_Y = 20;
    private static final int THUMB_W = 64;
    private static final int THUMB_H = 36;
    private static final int THUMB_GAP = 8;
    private static final int GAP = 6;
    private static final int RIGHT_INSET = 8;
    private int playWidth = 54;
    private int actionsWidth = 54;
    private static final int TOOLS_ROW = UiDensity.HEADER_BUTTON_H + 8;
    private static final int TOOLS_GAP = 8;
    private static final int SEARCH_MIN = 76;
    private static final long CONFIRM_MS = 3_000;
    private static final DateTimeFormatter WHEN = DateTimeFormatter.ofPattern("MMM d, HH:mm", Locale.ENGLISH);
    private static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("MMM d, uuuu", Locale.ENGLISH);
    private static final String CLIP_GLYPH = FeatureIcons.get("memory");
    private static final String FOLDER_OFF = com.aurora.client.screen.IconCatalog.glyph("folder_off");
    private static final MemoryLibrary.Sort[] SORTS = MemoryLibrary.Sort.values();

    private enum Command {
        WATCH("Watch"), RESUME("Resume"), ACTIONS("Actions"), RESTORE("Restore");

        final String label;
        Command(String label) { this.label = label; }
        boolean playback() { return this == WATCH || this == RESUME; }
    }

    private record RowAction(Command command, Button button, SemanticActionControl control, int dy) {}
    private record RowActions(RowAction[] buttons, MemoryProgress.Point position,
                              List<MemoryLibrary.NamedMarker> markers, int searchVersion) {
        MemoryLibrary.NamedMarker marker() { return markers.isEmpty() ? null : markers.getFirst(); }
    }

    private final Map<MemoryClips.Entry, RowActions> actions = new HashMap<>();
    private final Map<MemoryClips.Entry, RowTextCache> rowTextCache = new HashMap<>();
    private int cachedRowTextWidth = -1;
    private int cachedRowTextStyle = -1;
    private boolean cachedRowTextStreamerMode;

    private record RowTextCache(String name, List<String> expanded, boolean otherVersion, String line1, String line2) {}

    private volatile List<MemoryClips.Entry> allRows = List.of();
    private List<MemoryClips.Entry> lastReconciledSource;
    private List<MemoryClips.Entry> memoSource;
    private String memoQuery;
    private int searchVersion;
    private MemoryLibrary.Sort memoSort;
    private MemoryLibrary.Filter memoFilter;
    private boolean memoStreamer;
    private boolean memoHidden;
    private boolean actionsHidden;

    private static boolean hiddenNames() {
        return com.aurora.client.util.StreamerMode.hideOtherNames();
    }
    private String summary = "";
    private final Set<Path> pending = new HashSet<>();
    private List<MemoryClips.Entry> memoRows = List.of();

    private EditBox searchField;
    private final SegmentedControl sortControl;
    private final List<SemanticActionControl> sortControls;
    private MemoryLibrary.Sort sort = MemoryLibrary.Sort.NEWEST;
    private int sortX, sortY, sortW;
    private static final MemoryLibrary.Filter[] FILTERS = MemoryLibrary.Filter.values();
    private MemoryLibrary.Filter filter = MemoryLibrary.Filter.ALL;
    private final SegmentedControl filterControl;
    private final List<SemanticActionControl> filterControls;
    private int filterW;

    private boolean loaded, scanning;
    private int scanRequest;
    private String scanProblem;
    private String problemLabel;
    private final MemoryMenu menu = new MemoryMenu();
    private ButtonWidget retry, storage, obs, undo;
    private Path undoFile, conflict;
    private long nextFightHint;
    private String fightHint;
    private Path confirmingDelete;
    private long confirmUntil;

    private record Position(String query, MemoryLibrary.Sort sort, MemoryLibrary.Filter filter,
                            Path file, int row, double scroll, boolean hidden, boolean fromSearch) {
        MemoryLibraryScreen reopen() {
            var library = new MemoryLibraryScreen(new TitleScreen());
            library.sort = sort;
            library.filter = filter;
            library.restore = this;
            return library;
        }
    }

    private Position restore;
    private boolean scanOnOpen = true;

    @Override
    public MemoryViewer.Destination returnTo(Path file) {
        var saved = restore != null ? restore : new Position(searchField == null ? "" : searchField.getValue(),
                sort, filter, file, indexOf(file), scroll.current(), hiddenNames(), false);
        return new MemoryViewer.Destination("Memory Library", saved::reopen);
    }

    private int indexOf(Path file) {
        var rows = currentRows();
        for (int i = 0; i < rows.size(); i++) if (rows.get(i).file().equals(file)) return i;
        return -1;
    }

    /** Locate a linked clip without starting playback or leaving the current world. */
    public void locate(MemoryClips.Entry entry) {
        String query = query();
        if (indexOf(entry.file()) < 0) {
            setFilter(MemoryLibrary.Filter.ALL);
            String name = entry.displayName();
            int end = Math.min(name.length(), 64);
            if (end > 0 && Character.isHighSurrogate(name.charAt(end - 1))) end--;
            query = name.substring(0, end);
            if (searchField != null) searchField.setValue(query);
        }
        // Anchor this file at the top even when several clips share a display name.
        restore = new Position(query, sort, filter, entry.file(), 0, 0, hiddenNames(), false);
        confirmingDelete = null;
    }

    public MemoryLibraryScreen(Screen parent) {
        super(Component.literal("Memory Library"), parent);
        filterControl = new SegmentedControl(Arrays.stream(FILTERS).map(MemoryLibrary.Filter::label).toArray(String[]::new),
                () -> filter.ordinal(), i -> setFilter(FILTERS[i])).trackHeight(UiDensity.HEADER_BUTTON_H).glassEnabled(true);
        filterControls = filterControl.interactionControls("Show");
        for (var control : filterControls) registerSemanticControl(control);
        this.sortControl = new SegmentedControl(
                MemoryLibrary.Sort.labels(),
                () -> sort.ordinal(),
                idx -> {
                    if (idx >= 0 && idx < SORTS.length && SORTS[idx] != sort) {
                        sort = SORTS[idx];
                        scroll.set(0);
                    }
                }).trackHeight(UiDensity.HEADER_BUTTON_H).glassEnabled(true);
        this.sortControls = sortControl.interactionControls("Sort");
        for (SemanticActionControl control : sortControls) registerSemanticControl(control);
    }

    MemoryLibraryScreen trash() {
        filter = MemoryLibrary.Filter.TRASH;
        return this;
    }

    private boolean inTrash() { return filter == MemoryLibrary.Filter.TRASH; }

    private void setFilter(MemoryLibrary.Filter next) {
        boolean wasTrash = inTrash();
        filter = next;
        confirmingDelete = null;
        scroll.set(0);
        if (wasTrash != inTrash()) {
            cancelEdit();
            loaded = false;
            allRows = List.of();
            reload();
        }
    }

    @Override
    protected void rebuildWidgets() {
        boolean editingSearch = searching();
        super.rebuildWidgets();
        if (editingSearch && toolsShown()) {
            setFocused(searchField);
            scroll.set(cursor.reveal((int) layoutScroll(), viewportHeight()));
        }
    }

    @Override
    protected void init() {
        super.init();
        menu.close();
        MemoryProjects.ensureLoaded();
        rowTextCache.clear();
        obs = addRenderableWidget(ButtonWidget.semantic(0, 0, 44, UiDensity.HEADER_BUTTON_H, Component.literal("OBS"),
                "Control screen recording or open the OBS videos folder.", MemoryObs::open));
        storage = addRenderableWidget(ButtonWidget.semantic(0, 0, 70, UiDensity.HEADER_BUTTON_H, Component.literal("Storage"),
                "Check disk usage or open the Memories folder.", StorageManager::settings));
        undo = addRenderableWidget(ButtonWidget.semantic(0, 0, 54, UiDensity.HEADER_BUTTON_H, Component.literal("Undo"),
                "Restore the most recently trashed clip.", () -> { if (undoFile != null) restoreClip(undoFile, ""); }));
        undo.tooltip(Component.literal("Restore the last clip moved to Trash."));
        NativeGui.visible(undo, undoFile != null);
        if (searchField == null) {
            searchField = new EditBox(this.font, 0, 0, SEARCH_MIN, UiDensity.HEADER_BUTTON_H,
                    Component.literal("Search clips and marker names"));
            searchField.setMaxLength(64);
            searchField.setHint(Component.literal("Search clips or markers"));
            if (restore != null && (!hiddenNames() || restore.hidden())) searchField.setValue(restore.query());
            searchField.setResponder(v -> {
                if (v.trim().equals(memoQuery)) return;
                restore = null;
                scroll.set(0);
            });
        }
        headerLayoutWidth = -1;
        layoutHeaderIfNeeded();
        this.addRenderableWidget(searchField);
        retry = addRenderableWidget(ButtonWidget.semantic(0, 0, 66, UiDensity.HEADER_BUTTON_H, Component.literal("Retry"),
                "Check the Memories folder again without changing your search.", () -> {
                    if (scanning) return;
                    reload(true);
                }));
        NativeGui.visible(retry, false);
        updateProblemLabel();
        // Dragging a window edge used to queue a directory scan for every intermediate size.
        if (scanOnOpen) {
            scanOnOpen = false;
            reload();
        }
    }

    private void layoutHeader() {
        if (searchField == null) return;
        int left = listX();
        int totalW = listWidth();
        // Text-only buttons reserve ten pixels on either side of their centered label.
        playWidth = Math.max(54, Math.max(font.width("Resume"), font.width("Restore")) + 20);
        actionsWidth = Math.max(54, font.width("Actions") + 20);
        int maxLabel = 0;
        for (MemoryLibrary.Sort s : SORTS) {
            maxLabel = Math.max(maxLabel, this.font.width(s.label()));
        }
        int desiredSegW = maxLabel + 2 * TextAlignment.FACE_PAD + 4;
        int desiredSortW = desiredSegW * SORTS.length + 2 * (SORTS.length - 1);
        int maxSortW = Math.max(100, totalW - TOOLS_GAP - SEARCH_MIN - (undoFile == null ? 0 : 60));
        sortW = Math.min(desiredSortW, maxSortW);
        int searchW = Math.max(SEARCH_MIN, totalW - sortW - TOOLS_GAP - (undoFile == null ? 0 : 60));
        int y = toolbarY() + TOOLS_ROW;

        searchField.setX(left);
        searchField.setY(y);
        searchField.setWidth(searchW);
        sortX = left + searchW + TOOLS_GAP;
        sortY = y;
        sortControl.layout(sortX, sortY, sortW, UiDensity.HEADER_BUTTON_H);
        int widest = 0;
        for (var f : FILTERS) widest = Math.max(widest, font.width(f.label()));
        storage.setX(left + totalW - storage.getWidth());
        storage.setY(y + TOOLS_ROW);
        obs.setX(storage.getX() - GAP - obs.getWidth());
        obs.setY(y + TOOLS_ROW);
        undo.setX(left + totalW - undo.getWidth());
        undo.setY(y);
        filterW = Math.min(totalW - storage.getWidth() - obs.getWidth() - 2 * GAP, (widest + 2 * TextAlignment.FACE_PAD + 4) * FILTERS.length + 6);
        filterControl.layout(left, y + TOOLS_ROW, filterW, UiDensity.HEADER_BUTTON_H);
    }

    private void reload() { reload(false); }

    private void updateProblemLabel() {
        problemLabel = scanProblem == null ? null : AuroraFontRenderer.ellipsizeCaption(font, scanProblem,
                Math.max(1, listWidth() - retry.getWidth() - 12));
        if (scanProblem != null) retry.tooltip(Component.literal(scanProblem + ". Check the folder again."));
    }

    private void reload(boolean retried) {
        if (scanOnOpen) return; // An operation finished after leaving. Re-read on the next visit.
        int request = ++scanRequest;
        scanning = true;
        MemoryClips.scanLibrary(minecraft, inTrash(), scan -> {
            if (request != scanRequest) return;
            scanning = false;
            allRows = scan.entries();
            loaded = true;
            scanProblem = scan.incomplete() ? scan.problem() : null;
            updateProblemLabel();
            if (retried) flash(scanProblem == null ? "Memories refreshed" : "Checked again. " + scanProblem);
            // A trim or a new recording can have displaced the watched row while the viewer was open.
            var saved = restore;
            if (saved != null && !(scan.incomplete() && allRows.isEmpty())) {
                int now = indexOf(saved.file());
                int shift = now < 0 || saved.row() < 0 ? 0 : (now - saved.row()) * (rowHeight() + rowGap());
                scroll.set(Math.max(0, saved.scroll() + shift));
                if (saved.fromSearch() && now >= 0 && restore == saved) {
                    cursor.select(now);
                    setFocused(searchField);
                    scroll.set(cursor.reveal((int) layoutScroll(), viewportHeight()));
                }
                restore = null;
            }
            rowTextCache.clear();
            if (conflict != null && inTrash() && NativeUi.screen(minecraft) == this) {
                int index = indexOf(conflict);
                if (index < 0 && !query().isEmpty()) {
                    searchField.setValue("");
                    index = indexOf(conflict);
                }
                if (index >= 0) {
                    cursor.select(index);
                    scroll.set(cursor.reveal((int) layoutScroll(), viewportHeight()));
                    startEditing(currentRows().get(index), "");
                    editorError = "Name in use. Restore as…";
                }
                conflict = null;
            }
        });
    }

    private String query() {
        return searchField == null ? "" : searchField.getValue().trim();
    }

    private int textDx() { return ROW_INSET + (showThumbnail() ? THUMB_W + THUMB_GAP : 0); }
    private boolean showThumbnail() { return watchDx() - ROW_INSET - THUMB_W - THUMB_GAP - GAP >= 100; }
    private int actionsDx() { return listWidth() - RIGHT_INSET - actionsWidth; }
    private int watchDx() { return (inTrash() ? listWidth() - RIGHT_INSET : actionsDx() - GAP) - playWidth; }
    private int nameWidth() { return Math.max(48, watchDx() - textDx() - GAP); }

    @Override protected int listWidth() { return frameListWidth(); }
    @Override protected int listTop() {
        return super.listTop() + (toolsShown() ? 2 * TOOLS_ROW + 2 : 0) + (scanProblem != null ? TOOLS_ROW : 0);
    }
    @Override protected int rowHeight() { return ROW_H; }
    @Override protected int rowGap() { return ROW_GAP; }
    @Override protected int nameInputLimit() { return 256; }
    @Override protected int nameColumnWidth() { return nameWidth(); }
    @Override protected int editorFieldX(int listX) { return listX + textDx(); }
    @Override protected int editorFieldYOffset() { return NAME_Y - 4; }
    @Override protected String rowLayoutId(MemoryClips.Entry row) { return "memory/" + row.file(); }
    @Override protected String headerTitle() { return "Memory Library"; }

    @Override
    protected List<MemoryClips.Entry> currentRows() {
        List<MemoryClips.Entry> source = allRows;
        boolean hidden = hiddenNames();
        if (hidden && !memoHidden && memoSource != null) {
            cancelEdit();
            if (searchField != null) searchField.setValue("");
        }
        String q = query();
        boolean streamer = AuroraConfig.get().streamerModeEnabled;
        if (source != memoSource || !q.equals(memoQuery) || sort != memoSort
                || filter != memoFilter || streamer != memoStreamer || hidden != memoHidden) {
            if (!q.equals(memoQuery) || streamer != memoStreamer || hidden != memoHidden) {
                rowTextCache.clear();
                searchVersion++;
            }
            cursor.select(0);
            memoRows = MemoryLibrary.filterAndSort(source, q, sort, filter, streamer);
            memoFilter = filter;
            memoStreamer = streamer;
            memoHidden = hidden;
            summary = memoRows.size() + " of " + source.size() + MemoryText.SEPARATOR
                    + MemoryLibrary.formatSize(memoRows.stream().mapToLong(MemoryClips.Entry::bytes).sum());
            memoSource = source;
            memoQuery = q;
            memoSort = sort;
        }
        return memoRows;
    }

    @Override
    protected Component emptyMessage() {
        if (!loaded) return Component.literal("Loading…");
        if (scanProblem != null && allRows.isEmpty()) return Component.literal(scanProblem);
        if (!allRows.isEmpty() && !query().isEmpty()) {
            return Component.literal(com.aurora.client.ui.util.ListStateText.noResultsTitle("clips", searchField.getValue()));
        }
        return Component.literal("No clips or recordings yet");
    }

    @Override
    protected ListStateView.Spec emptyStateSpec() {
        if (!loaded || scanning && allRows.isEmpty()) return ListStateView.loading("clips");
        if (scanProblem != null && allRows.isEmpty())
            return new ListStateView.Spec(ListStateView.Kind.ERROR, FOLDER_OFF,
                    "Memories unavailable", "Check the folder, then choose Retry");
        if (!allRows.isEmpty() && !query().isEmpty()) {
            return ListStateView.noResults("clips", searchField.getValue());
        }
        if (inTrash()) return ListStateView.empty(CLIP_GLYPH, "Trash is empty", "Select All to see saved clips");
        if (filter == MemoryLibrary.Filter.PULSAR) {
            long now = System.nanoTime();
            if (fightHint == null || now - nextFightHint >= 0) {
                fightHint = MemoryStatus.fightHint();
                nextFightHint = now + 250_000_000L;
            }
            return ListStateView.empty(CLIP_GLYPH, "No Pulsar clips", fightHint);
        }
        if (!allRows.isEmpty()) return ListStateView.empty(CLIP_GLYPH,
                filter == MemoryLibrary.Filter.MARKED ? "No marked memories" : "No " + filter.label().toLowerCase(Locale.ROOT),
                filter == MemoryLibrary.Filter.MARKED ? "Press M while watching to add a marker" : "Select All to see every memory");
        return ListStateView.empty(CLIP_GLYPH, "No clips or recordings yet",
                MemoryStatus.needsKeys() ? "Bind Save Clip or Record in Memory's settings"
                        : !AuroraConfig.get().memoryEnabled ? "Turn on Memory to capture new footage"
                        : "Use Save Clip or Record in a world to get started");
    }

    @Override protected Component emptyHint() {
        return loaded && allRows.isEmpty() && !inTrash() && scanProblem == null && MemoryProjects.library().isEmpty() ? Component.literal("Capture setup") : null;
    }

    @Override protected ButtonWidget createEmptyAction() {
        return ButtonWidget.semantic(0, 0, 120, UiDensity.HEADER_BUTTON_H,
                Component.literal(MemoryStatus.needsKeys() ? "Set up keys" : "Memory settings"),
                "Open capture settings.", () -> MemoryStatus.setup(this));
    }

    @Override protected ButtonWidget createToolbarActionBtn() {
        return ButtonWidget.semantic(16, 16, 100, 22, Component.literal("Projects"),
                "Open a saved project and edit its shots.", this::projects);
    }

    private void projects() {
        if (!MemoryProjects.ready()) {
            flash(MemoryProjects.label());
            MemoryProjects.load();
            return;
        }
        var items = new java.util.ArrayList<MemoryMenu.Item>();
        var projects = MemoryProjects.library();
        if (projects.isEmpty()) { flash("Create a project from Edit while watching a clip"); return; }
        for (int i = 0; i < projects.size(); i++) {
            int index = i;
            var project = projects.get(i);
            String name = hiddenNames() ? "Project " + (i + 1) : project.name();
            int count = project.cuts().size();
            items.add(new MemoryMenu.Item(name + SEPARATOR + count + (count == 1 ? " shot" : " shots"),
                    project == MemoryProjects.selected(), () -> MemoryProjects.resume(minecraft, this, index)));
        }
        menu.open(font, items, listX() + listWidth() - 158, toolbarY(), 98, UiDensity.HEADER_BUTTON_H, width, height);
    }

    @Override
    public void extractRenderState(GuiGraphicsExtractor ctx, int mouseX, int mouseY, float delta) {
        MemoryThumbnails.pumpUploads();
        super.extractRenderState(ctx, menu.isOpen() ? -1 : mouseX, menu.isOpen() ? -1 : mouseY, delta);
        menu.render(ctx, font, mouseX, mouseY);
    }

    private int headerLayoutWidth = -1;
    private int headerLayoutStyleKey = Integer.MIN_VALUE;

    private void layoutHeaderIfNeeded() {
        int styleKey = AuroraFontRenderer.styleKey();
        if (headerLayoutWidth == this.width && headerLayoutStyleKey == styleKey) return;
        headerLayoutWidth = this.width;
        headerLayoutStyleKey = styleKey;
        layoutHeader();
    }

    @Override
    protected void paintHeaderGlassPass(GuiGraphicsExtractor ctx) {
        layoutHeaderIfNeeded();
        boolean tools = toolsShown();
        NativeGui.visible(obs, tools);
        if (tools) obs.renderGlassPass(ctx);
        NativeGui.visible(storage, tools);
        if (tools) storage.renderGlassPass(ctx);
        NativeGui.visible(undo, undoFile != null);
        if (undoFile != null) {
            undo.active = !pending.contains(undoFile);
            undo.renderGlassPass(ctx);
        }
        NativeGui.visible(retry, scanProblem != null);
        retry.active = NativeGui.visible(retry) && !scanning;
        if (NativeGui.visible(retry)) {
            retry.setX(listX() + listWidth() - retry.getWidth());
            retry.setY(sortY + (tools ? 2 * TOOLS_ROW : 0));
            retry.renderGlassPass(ctx);
        }
        NativeGui.visible(searchField, tools);
        searchField.active = tools;
        for (SemanticActionControl control : sortControls) control.setAvailable(tools);
        for (var control : filterControls) control.setAvailable(tools);
        if (!tools) return;
        filterControl.renderGlassPass(ctx, listX(), sortY + TOOLS_ROW, filterW, UiDensity.HEADER_BUTTON_H);
        if (searchField instanceof GlassEditBox glassField) glassField.aurora$renderGlassPass(ctx);
        sortControl.renderGlassPass(ctx, sortX, sortY, sortW, UiDensity.HEADER_BUTTON_H);
    }

    // Trash must remain reachable even after the last clip is moved.
    private boolean toolsShown() { return loaded || !query().isEmpty(); }

    @Override
    public void removed() {
        super.removed();
        scanOnOpen = true;
        ++scanRequest;
        scanning = false;
        MemoryThumbnails.retireAll();
    }

    // ---- Rows ----

    @Override
    protected void reconcileRowCaches(List<MemoryClips.Entry> visibleRows) {
        List<MemoryClips.Entry> source = allRows;
        if (searching()) cursor.follow(visibleRows.size(), (int) layoutScroll(), viewportHeight());
        boolean hidden = hiddenNames();
        boolean changed = hidden != actionsHidden;
        if (source == lastReconciledSource && !changed) return;
        actionsHidden = hidden;
        lastReconciledSource = source;
        Set<MemoryClips.Entry> live = new HashSet<>(source);
        for (var it = actions.entrySet().iterator(); it.hasNext(); ) {
            var entry = it.next();
            if (!changed && live.contains(entry.getKey())) continue;
            for (RowAction action : entry.getValue().buttons()) unregisterSemanticControl(action.control());
            it.remove();
        }
        rowTextCache.keySet().retainAll(live);
    }

    private int actionX(int x, RowAction action) {
        return x + (action.command() != Command.ACTIONS ? watchDx() : actionsDx());
    }

    private int actionWidth(RowAction action) {
        return action.command() != Command.ACTIONS ? playWidth : actionsWidth;
    }

    @Override
    protected void paintRowGlassPass(GuiGraphicsExtractor ctx, int x, int y, int w, MemoryClips.Entry row) {
        paintTemplatedRowSurface(ctx, x, y,
                () -> {
                    paintRowShadow(ctx, x, y, w);
                    rowGlassDrawn.put(row, MaterialSurface.unified()
                            ? GlassSurface.card(ctx, x, y, w, ROW_H, AuroraTheme.RADIUS_SMALL)
                            : GlassSurface.control(ctx, x, y, w, ROW_H, AuroraTheme.RADIUS_SMALL, BlurPanelRenderer.Priority.ROW));
                },
                () -> {
                    int bh = UiDensity.FIELD_H;
                    for (RowAction action : actions(row).buttons()) {
                        int top = y + action.dy(), left = actionX(x, action), width = actionWidth(action);
                        action.button().layout(left, top, width, bh);
                        action.control().setAvailable(top + bh > listClipTop() && top < listClipBottom());
                        action.button().renderGlassPass(ctx, left, top, width, bh);
                    }
                },
                () -> rowGlassDrawn.getOrDefault(row, false));
    }

    @Override
    protected void paintRow(GuiGraphicsExtractor ctx, int x, int y, int w, MemoryClips.Entry row, int index, int mouseX, int mouseY) {
        if (MaterialSurface.unified() || !rowGlassDrawn.getOrDefault(row, false)) paintFlatRow(ctx, x, y, w);

        if (showThumbnail()) MemoryPreview.draw(ctx, font, row, x + ROW_INSET, y + (ROW_H - THUMB_H) / 2, THUMB_W, THUMB_H);

        int tx = x + textDx();
        int tw = nameWidth();
        RowActions play = actions(row);
        boolean editingName = editing(row);
        boolean streamerMode = AuroraConfig.get().streamerModeEnabled;
        int styleKey = AuroraFontRenderer.styleKey();
        if (tw != cachedRowTextWidth || styleKey != cachedRowTextStyle || streamerMode != cachedRowTextStreamerMode) {
            cachedRowTextWidth = tw;
            cachedRowTextStyle = styleKey;
            cachedRowTextStreamerMode = streamerMode;
            rowTextCache.clear();
        }
        RowTextCache text = rowTextCache.get(row);
        if (text == null) {
            boolean otherVersion = row.meta().protocolVersion() != SharedConstants.getCurrentVersion().protocolVersion();
            String l1 = MemoryText.fitCaptionParts(font, primaryDetails(row, otherVersion, play.position()), tw);
            var marker = play.marker();
            String markerInfo = play.markers().size() > 1 ? play.markers().size() + " matches" : "Marker";
            String l2 = marker == null ? MemoryText.fitCaptionPartsEllipsizeLastWord(font, secondaryDetails(row, streamerMode), tw)
                    : AuroraFontRenderer.ellipsizeCaption(font, markerInfo + MemoryText.SEPARATOR + marker.name(), tw);
            String name = row.title().text();
            List<String> expanded = List.of();
            if (!name.isBlank() && font.width(name) > tw - 6) {
                int lines = Math.clamp((ROW_H - 2 * NAME_Y) / AuroraFontRenderer.linePitch(font), 1, 3);
                expanded = WordWrap.lines(name, tw - 6, lines, font::width);
                name = WordWrap.lines(name, tw - 6, 1, font::width).getFirst();
            }
            text = new RowTextCache(name, expanded, otherVersion, l1, l2);
            rowTextCache.put(row, text);
        }
        // Unfold a long title in its own row. Transparent tooltips over metadata are hard to read.
        boolean expand = !editingName && text.expanded().size() > 1 && mouseX >= tx && mouseX < tx + tw
                && mouseY >= Math.max(y, listClipTop()) && mouseY < Math.min(y + ROW_H, listClipBottom());
        int lines = expand ? text.expanded().size() : 1;
        if (!editingName) {
            int pitch = AuroraFontRenderer.linePitch(font);
            for (int i = 0; i < lines; i++)
                ctx.text(font, expand ? text.expanded().get(i) : text.name(), tx, y + NAME_Y + i * pitch,
                        ThemeManager.color(ThemeToken.ON_BACKGROUND), false);
        }
        int detailsY = AuroraFontRenderer.captionY(font, y + DETAILS_Y, -1);
        int lowerY = detailsY + AuroraFontRenderer.captionPitch(font);
        if (lines < 3 && (!editingName || editorError == null)) {
            ctx.text(font, AuroraFontRenderer.caption(text.line1()), tx, lines == 2 ? lowerY : detailsY, text.otherVersion()
                    ? ThemeManager.color(ThemeToken.SEMANTIC_WARNING)
                    : ThemeManager.color(ThemeToken.ON_BACKGROUND_SECONDARY), false);
        }
        if (lines == 1) {
            ctx.text(font, AuroraFontRenderer.caption(text.line2()), tx, lowerY,
                    play.marker() == null ? ThemeManager.withAlpha(ThemeManager.color(ThemeToken.ON_BACKGROUND), 0xA8)
                            : ThemeManager.color(ThemeToken.ON_BACKGROUND), false);
        }

        int bh = UiDensity.FIELD_H;
        if (showThumbnail() && play.position() != null) {
            int left = x + ROW_INSET, top = y + (ROW_H + THUMB_H) / 2 - 2;
            RenderUtil.drawRoundedRectAA(ctx, left, top, THUMB_W, 2, AuroraTheme.RADIUS_SMALL,
                    ThemeManager.color(ThemeToken.ON_BACKGROUND_FAINT));
            RenderUtil.drawRoundedRectAA(ctx, left, top, Math.max(2, THUMB_W * play.position().fraction()), 2, AuroraTheme.RADIUS_SMALL,
                    ThemeManager.color(ThemeToken.ACCENT));
        }
        boolean busy = pending.contains(row.file());
        boolean selected = searching() && index == cursor.index();
        if (selected) ctx.fill(x, y + 2, x + 2, y + ROW_H - 2, ThemeManager.color(ThemeToken.ACCENT));
        for (RowAction action : play.buttons()) {
            Button button = action.button();
            int top = y + action.dy(), left = actionX(x, action), width = actionWidth(action);
            button.disabled(busy || action.command().playback() && text.otherVersion());
            button.layout(left, top, width, bh);
            sync(action.control(), left, width, top, mouseX, mouseY);
            button.focused(action.control().isFocused()
                    || (selected && action == play.buttons()[0] && !busy && (inTrash() || !text.otherVersion())));
            button.render(ctx, left, top, width, bh, mouseX, mouseY);
        }
    }

    private static final String SEPARATOR = MemoryText.SEPARATOR;

    /** {@code Clip · 1:00 · 2 markers}, or the Minecraft version first when incompatible. */
    private static String primaryDetails(MemoryClips.Entry row, boolean otherVersion, MemoryProgress.Point point) {
        MemoryClipFile.Meta meta = row.meta();
        StringBuilder b = new StringBuilder();
        if (otherVersion) b.append("Needs Minecraft ").append(meta.minecraftVersion()).append(SEPARATOR);
        b.append(MemoryLibrary.kindLabel(meta)).append(SEPARATOR);
        if (point == null) b.append(MemoryNotices.duration(meta.footageMs()));
        else b.append(MemoryTimelineView.formatPrecise(point.offsetMs())).append(" / ").append(MemoryTimelineView.formatPrecise(point.timelineMs()));
        if (meta.playable().size() > 1) {
            int pauses = meta.playable().size() - 1;
            b.append(SEPARATOR).append(pauses).append(pauses == 1 ? " pause skipped" : " pauses skipped");
        }
        b.append(SEPARATOR).append(MemoryLibrary.markerLabel(row.markerCount()));
        return b.toString();
    }

    /** {@code Dec 10, 14:32 · 14.2 MB · Singleplayer} (server omitted in Streamer Mode). */
    private static String secondaryDetails(MemoryClips.Entry row, boolean streamerMode) {
        MemoryClipFile.Meta meta = row.meta();
        var when = row.title().generated() ? DATE : WHEN;
        StringBuilder b = new StringBuilder(when.format(meta.recordedAt().atZone(ZoneId.systemDefault())));
        b.append(SEPARATOR).append(MemoryLibrary.formatSize(row.bytes()));
        String server = MemoryLibrary.serverLabel(meta, streamerMode);
        if (server != null) b.append(SEPARATOR).append(server);
        return b.toString();
    }

    private void sync(SemanticActionControl control, int bx, int bw, int by, int mouseX, int mouseY) {
        int bh = UiDensity.FIELD_H;
        control.setBounds(bx, by, bw, bh);
        control.setAvailable(by + bh > listClipTop() && by < listClipBottom());
        control.updatePointer(mouseX, mouseY);
        if (mouseY >= listClipTop() && mouseY < listClipBottom()) {
            com.aurora.client.screen.setting.FeatureSetting.hoverTooltip(control, control.action().accessibleName().getString(),
                    bx, by, bw, bh, mouseX, mouseY);
        }
    }

    @Override
    protected void prepareRowFocus(MemoryClips.Entry row, int x, int y, int width) {
        int bh = UiDensity.FIELD_H;
        for (RowAction action : actions(row).buttons())
            locateRowFocus(action.control(), actionX(x, action), y + action.dy(), actionWidth(action), bh);
    }

    private boolean confirming(MemoryClips.Entry row) {
        return row.file().equals(confirmingDelete) && System.currentTimeMillis() < confirmUntil;
    }

    private RowActions actions(MemoryClips.Entry row) {
        RowActions cached = actions.get(row);
        if (cached != null && (row.namedMarkers().isEmpty() || cached.searchVersion() == searchVersion)) return cached;
        var matches = MemoryLibrary.matchingMarkers(row, memoQuery, memoStreamer);
        if (cached != null) {
            if (matches.equals(cached.markers())) {
                var same = new RowActions(cached.buttons(), cached.position(), matches, searchVersion);
                actions.put(row, same);
                return same;
            }
            for (RowAction action : cached.buttons()) unregisterSemanticControl(action.control());
        }
        boolean compatible = row.meta().protocolVersion() == SharedConstants.getCurrentVersion().protocolVersion();
        var point = compatible && !inTrash() ? MemoryClips.PROGRESS.get(row.file(), row.meta()) : null;
        RowAction[] buttons = inTrash()
                ? new RowAction[]{action(row, Command.RESTORE, 0, true)}
                : new RowAction[]{action(row, point == null ? Command.WATCH : Command.RESUME,
                        point == null ? 0 : point.offsetMs(), compatible), action(row, Command.ACTIONS, 0, true)};
        var result = new RowActions(buttons, point, matches, searchVersion);
        actions.put(row, result);
        return result;
    }

    private RowAction action(MemoryClips.Entry row, Command command, long offsetMs, boolean enabled) {
        boolean primary = command != Command.ACTIONS && enabled;
        Button button = new Button(command.label, () -> {}).disabled(!enabled).primary(primary)
                .glassStyle(primary ? Button.GlassStyle.STAINED : Button.GlassStyle.NEUTRAL)
                .priority(BlurPanelRenderer.Priority.DETAIL);
        String hint = switch (command) {
            case RESTORE -> "Restore with the original name unless it is already in use.";
            case ACTIONS -> "Restart, rename, jump to matching markers, review a fight or move to Trash.";
            case RESUME -> "Continue at " + MemoryTimelineView.formatPrecise(offsetMs);
            case WATCH -> !enabled ? "Needs Minecraft " + row.meta().minecraftVersion()
                    : row.meta().fightId() != null ? "Follow your player from the beginning."
                    : "Play from the beginning with a free camera.";
        };
        SemanticActionControl control = new SemanticActionControl(SemanticAction.button(
                Component.literal(command.label + MemoryText.SEPARATOR + row.title().text()),
                () -> Component.literal(hint), Component::empty,
                () -> enabled && !pending.contains(row.file()),
                () -> activate(row, command, offsetMs)),
                MinecraftSemanticFeedback.INSTANCE, button::triggerPressAnimation, SemanticActionControl.PointerRouting.MANUAL);
        registerSemanticControl(control);
        return new RowAction(command, button, control, (ROW_H - UiDensity.FIELD_H) / 2);
    }

    private void activate(MemoryClips.Entry row, Command command, long offsetMs) {
        commitEditors();
        if (pending.contains(row.file()) || editorError != null) return;
        switch (command) {
            case ACTIONS -> openActions(row);
            case RESTORE -> restoreClip(row.file(), "");
            case WATCH, RESUME -> MemoryViewer.watchEntry(minecraft, this, row, offsetMs, null);
        }
    }

    private void openActions(MemoryClips.Entry row) {
        var items = new java.util.ArrayList<MemoryMenu.Item>();
        var play = actions(row);
        boolean compatible = row.meta().protocolVersion() == SharedConstants.getCurrentVersion().protocolVersion();
        if (compatible && (play.position() != null || !play.markers().isEmpty())) items.add(new MemoryMenu.Item("Restart", () -> MemoryViewer.watchEntry(minecraft, this, row)));
        if (!compatible) items.add(new MemoryMenu.Item("Needs Minecraft " + row.meta().minecraftVersion(), false, false, () -> {}));
        items.add(new MemoryMenu.Item("Rename", () -> startEditing(row, row.displayName())));
        if (compatible && !play.markers().isEmpty()) {
            items.add(new MemoryMenu.Item("Matching markers (" + play.markers().size() + ")", () -> jump(row, play)));
        }
        if (row.meta().fightId() != null) items.add(new MemoryMenu.Item("Pulsar History",
                () -> dev.phenomena.PhenomenaClient.openFight(this, row.meta().fightId(), row.file(),
                        () -> flash("Recording unavailable in Pulsar History"))));
        items.add(new MemoryMenu.Item(confirming(row) ? "Confirm move to Trash" : "Move to Trash", () -> {
            if (confirming(row)) moveToTrash(row);
            else {
                confirmingDelete = row.file();
                confirmUntil = System.currentTimeMillis() + CONFIRM_MS;
                openActions(row);
            }
        }));
        var anchor = play.buttons()[1].control();
        menu.open(font, items, anchor.getX(), anchor.getY(), actionsWidth, UiDensity.FIELD_H, width, height);
    }

    private void jump(MemoryClips.Entry row, RowActions play) {
        if (play.markers().size() == 1) MemoryViewer.watchEntry(minecraft, this, row, -1, play.marker());
        else NativeUi.setScreen(minecraft, new MemoryMarkerScreen(this, row, play.markers()));
    }

    private void moveToTrash(MemoryClips.Entry row) {
        confirmingDelete = null;
        if (!pending.add(row.file())) return;
        CompletableFuture.supplyAsync(() -> MemoryClips.moveToTrash(row.file()), MemoryRecorder.IO_WORKER)
                .whenCompleteAsync((file, failure) -> {
                    pending.remove(row.file());
                    if (file != null) {
                        undoFile = file;
                        headerLayoutWidth = -1;
                        flash("Moved to Trash · Undo to restore");
                    } else flash("Couldn’t move this clip to Trash");
                    reload();
                }, minecraft);
    }

    private void restoreClip(Path file, String name) {
        if (!pending.add(file)) return;
        CompletableFuture.supplyAsync(() -> {
            try { return MemoryClips.restore(file, name); }
            catch (java.io.IOException e) { throw new java.util.concurrent.CompletionException(e); }
        }, MemoryRecorder.IO_WORKER).whenCompleteAsync((restored, error) -> {
            pending.remove(file);
            if (restored != null) {
                if (file.equals(undoFile)) { undoFile = null; headerLayoutWidth = -1; }
                flash("Clip restored");
                StorageManager.scan();
            } else if (error != null && error.getCause() instanceof java.nio.file.FileAlreadyExistsException) {
                conflict = file;
                if (!inTrash()) {
                    searchField.setValue("");
                    setFilter(MemoryLibrary.Filter.TRASH);
                    return;
                }
            } else flash("Couldn’t restore. Check the file and permissions.");
            reload();
        }, minecraft);
    }

    // ---- Input and rename ----

    @Override
    protected boolean editorClickFirst(MouseButtonEvent event, boolean doubleClick) {
        EditBox editor = layoutRenameField();
        return editor != null && editor.mouseClicked(event, doubleClick);
    }

    @Override
    protected boolean rowAreaClickFirst(double mouseX, double mouseY) {
        if (toolsShown() && (sortControl.mouseClicked(mouseX, mouseY, InputConstants.MOUSE_BUTTON_LEFT)
                || filterControl.mouseClicked(mouseX, mouseY, InputConstants.MOUSE_BUTTON_LEFT))) {
            commitEditors();
            if (getFocused() == searchField) setFocused(null);
            return true;
        }
        return false;
    }

    @Override
    protected boolean rowClicked(double mouseX, double mouseY, com.aurora.client.ui.layout.ScreenLayout.Box box, MemoryClips.Entry row) {
        int left = InputConstants.MOUSE_BUTTON_LEFT;
        for (RowAction action : actions(row).buttons()) {
            if (action.control().activateFromPointer(mouseX, mouseY, left)) {
                setFocused(action.control());
                return true;
            }
        }
        if (pending.contains(row.file()) || inTrash()) return true;
        int nameLeft = editorFieldX((int) box.x());
        if (mouseX >= nameLeft && mouseX < nameLeft + nameWidth()) {
            if (getFocused() == searchField) setFocused(null);
            startEditing(row, row.displayName());
            return true;
        }
        return false;
    }

    private boolean searching() {
        return searchField != null && NativeGui.visible(searchField) && searchField.isFocused();
    }

    private int viewportHeight() { return Math.max(1, listClipBottom() - listTop()); }

    private boolean resultKey(int key) {
        int step = switch (key) {
            case InputConstants.KEY_DOWN, InputConstants.KEY_PAGEDOWN -> 1;
            case InputConstants.KEY_UP, InputConstants.KEY_PAGEUP -> -1;
            default -> 0;
        };
        if (step == 0 && key != InputConstants.KEY_RETURN && key != InputConstants.KEY_NUMPADENTER) return false;
        // A keystroke may arrive before the first frame after a paste or an async directory refresh.
        var rows = currentRows();
        if (rows.isEmpty()) return true;
        boolean page = key == InputConstants.KEY_PAGEUP || key == InputConstants.KEY_PAGEDOWN;
        scroll.set(cursor.move(rows.size(), (int) layoutScroll(), viewportHeight(), step, page));
        if (step != 0) return true;
        var row = rows.get(cursor.index());
        if (!inTrash() && row.meta().protocolVersion() != SharedConstants.getCurrentVersion().protocolVersion()) {
            flash("Needs Minecraft " + row.meta().minecraftVersion());
            return true;
        }
        // Reuse the primary button including its busy check, feedback and leave-world confirmation.
        var play = actions(row);
        // Stay returns to this instance. Playback reconstructs it through returnTo.
        if (!inTrash() && !pending.contains(row.file())) restore = new Position(searchField.getValue(), sort,
                filter, row.file(), cursor.index(), scroll.current(), hiddenNames(), true);
        if (!inTrash() && !pending.contains(row.file()) && !play.markers().isEmpty()) {
            jump(row, play);
            return true;
        }
        var primary = play.buttons()[0];
        if (!primary.control().action().activate(MinecraftSemanticFeedback.INSTANCE, primary.button()::triggerPressAnimation))
            restore = null;
        return true;
    }

    @Override public Component getNarrationMessage() {
        if (!searching() || cursor.index() >= memoRows.size()) return super.getNarrationMessage();
        var row = memoRows.get(cursor.index());
        var cached = actions.get(row);
        if (cached == null) return super.getNarrationMessage();
        var action = cached.buttons()[0].control().action();
        var result = Component.literal("Result " + (cursor.index() + 1) + " of " + memoRows.size() + ". ");
        if (!inTrash() && !cached.markers().isEmpty()
                && row.meta().protocolVersion() == SharedConstants.getCurrentVersion().protocolVersion())
            return result.append("Jump to matching marker in " + row.title().text());
        return result.append(action.accessibleName()).append(". ").append(action.description());
    }

    @Override public boolean mouseClicked(MouseButtonEvent event, boolean doubleClick) {
        return menu.mouseClicked(event.x(), event.y()) || super.mouseClicked(event, doubleClick);
    }

    @Override public boolean mouseScrolled(double mx, double my, double horizontal, double vertical) {
        return menu.mouseScrolled(vertical) || super.mouseScrolled(mx, my, horizontal, vertical);
    }

    @Override
    public boolean keyPressed(KeyEvent event) {
        if (menu.keyPressed(event)) return true;
        if (nameField != null && nameField.isFocused() && renameEditorVisible()) {
            return super.keyPressed(event);
        }
        int key = event.key();
        if (key == InputConstants.KEY_F && event.hasControlDown() && toolsShown() && searchField != null) {
            this.setFocused(searchField);
            searchField.moveCursorToEnd(false);
            searchField.setHighlightPos(0);
            return true;
        }
        if (key == InputConstants.KEY_ESCAPE && searchField != null && !searchField.getValue().isEmpty()) {
            searchField.setValue("");
            if (getFocused() == searchField) setFocused(null);
            return true;
        }
        if (key == InputConstants.KEY_ESCAPE && filter != MemoryLibrary.Filter.ALL) {
            setFilter(MemoryLibrary.Filter.ALL);
            return true;
        }
        if (searchField != null && searchField.isFocused()) {
            if (key == InputConstants.KEY_ESCAPE) {
                setFocused(null);
                return true;
            }
            if (resultKey(key) || searchField.keyPressed(event)) return true;
        }
        return super.keyPressed(event);
    }

    @Override
    public boolean charTyped(CharacterEvent event) {
        if (menu.isOpen()) return true;
        if (nameField != null && nameField.isFocused() && renameEditorVisible()) {
            return super.charTyped(event);
        }
        if (searchField != null && searchField.isFocused() && searchField.charTyped(event)) {
            scroll.set(0);
            return true;
        }
        return super.charTyped(event);
    }

    @Override
    protected String renameProblem(MemoryClips.Entry row, String candidate) {
        if (inTrash()) return MemoryLibrary.nameProblem(candidate);
        if (row.displayName().equals(candidate)) return null;
        String problem = MemoryLibrary.nameProblem(candidate);
        if (problem != null) return problem;
        for (MemoryClips.Entry other : allRows) {
            if (other != row && other.name().equalsIgnoreCase(candidate)) return "Another clip has that name";
        }
        return null;
    }

    @Override
    protected void applyRename(MemoryClips.Entry row, String newValue) {
        if (inTrash()) { restoreClip(row.file(), newValue); return; }
        if (row.displayName().equals(newValue)) return;
        update(row, () -> MemoryClips.rename(row.file(), newValue) != null, "Renamed to " + newValue);
    }

    private void update(MemoryClips.Entry row, java.util.function.Supplier<Boolean> operation, String success) {
        if (!pending.add(row.file())) return;
        CompletableFuture.supplyAsync(operation, MemoryRecorder.IO_WORKER).whenCompleteAsync((ok, error) -> {
            pending.remove(row.file());
            flash(Boolean.TRUE.equals(ok) ? success : "Couldn't update " + row.title().text());
            reload();
        }, minecraft);
    }

    @Override protected void commitEditors() { commitEdit(); }

    @Override
    protected void paintEditorGlassPass(GuiGraphicsExtractor ctx, List<MemoryClips.Entry> rows, int listX) {
        if (layoutRenameField() == null || !renameEditorVisible()) return;
        if (nameField instanceof GlassEditBox glassField) glassField.aurora$renderGlassPass(ctx);
    }

    private int hintIndex = -1;
    private int hintCount;
    private RowActions hintActions;
    private String hintText;

    private String resultSummary(List<MemoryClips.Entry> rows) {
        if (!searching() || rows.isEmpty()) return summary;
        var row = rows.get(cursor.index());
        var play = actions.get(row);
        if (play == null || !inTrash() && row.meta().protocolVersion() != SharedConstants.getCurrentVersion().protocolVersion())
            return summary;
        if (hintIndex != cursor.index() || hintCount != rows.size() || hintActions != play) {
            hintIndex = cursor.index();
            hintCount = rows.size();
            hintActions = play;
            hintText = (hintIndex + 1) + "/" + hintCount + SEPARATOR + "Enter to "
                    + (!inTrash() && !play.markers().isEmpty() ? "jump to marker" : play.buttons()[0].command().label.toLowerCase(Locale.ROOT));
        }
        return hintText;
    }

    @Override
    protected void paintTail(GuiGraphicsExtractor ctx, int mouseX, int mouseY, float delta, List<MemoryClips.Entry> rows, int listX) {
        if (toolsShown()) {
            int fy = sortY + TOOLS_ROW;
            filterControl.renderShapes(ctx, listX, fy, filterW, UiDensity.HEADER_BUTTON_H);
            filterControl.renderOverlay(ctx, listX, fy, filterW, UiDensity.HEADER_BUTTON_H, mouseX, mouseY);
            String summary = resultSummary(rows);
            int sw = AuroraFontRenderer.captionWidth(font, summary);
            if (sw + TOOLS_GAP <= obs.getX() - listX - filterW - GAP) {
                ctx.text(font, AuroraFontRenderer.caption(summary), obs.getX() - GAP - sw,
                        AuroraFontRenderer.captionY(font, fy + 6, -1), ThemeManager.color(ThemeToken.ON_BACKGROUND_SECONDARY), false);
            }
            sortControl.renderShapes(ctx, sortX, sortY, sortW, UiDensity.HEADER_BUTTON_H);
            sortControl.renderOverlay(ctx, sortX, sortY, sortW, UiDensity.HEADER_BUTTON_H, mouseX, mouseY);
        }
        if (NativeGui.visible(retry) && problemLabel != null) {
            ctx.text(font, AuroraFontRenderer.caption(scanning ? "Checking files…" : problemLabel), listX + 4,
                    AuroraFontRenderer.captionY(font, retry.getY() + 6, -1),
                    ThemeManager.color(ThemeToken.ON_SURFACE), false);
        }
        renderToast(ctx);
        EditBox editor = layoutRenameField();
        if (editor != null && renameEditorVisible()) {
            renderEditorClipped(ctx, editor, listX, mouseX, mouseY, delta);
            if (editorError != null) renderFieldMessage(ctx, editor, editorError, listX);
        }
    }
}
