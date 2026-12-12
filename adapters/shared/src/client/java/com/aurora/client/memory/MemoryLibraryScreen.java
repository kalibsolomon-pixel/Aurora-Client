package com.aurora.client.memory;

import com.aurora.client.adapter.NativeUi;
import com.aurora.client.config.AuroraConfig;
import com.aurora.client.screen.FeatureIcons;
import com.aurora.client.screen.IconCatalog;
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
import com.aurora.client.ui.util.MaterialIconRenderer;
import com.aurora.client.ui.util.RenderUtil;
import com.aurora.client.ui.util.TextAlignment;
import com.aurora.client.ui.util.UiDensity;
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
import net.minecraft.client.renderer.RenderPipelines;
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
 * name to rename it; Watch plays it (asking first inside a world); Delete asks
 * once more on the same button before removing the file and its sidecars.
 */
public final class MemoryLibraryScreen extends ManagerListScreen<MemoryClips.Entry> implements MemoryViewer.ReviewSource {
    private static final int ROW_H = 48;
    private static final int ROW_INSET = 6;
    /** The name line; the rename field (16 high, its text 4 below its top) sits on it and ends above the details at {@link #DETAILS_Y}. */
    private static final int NAME_Y = 6;
    private static final int DETAILS_Y = 20;
    private static final int THUMB_W = 64;
    private static final int THUMB_H = 36;
    private static final int THUMB_GAP = 8;
    private static final int GAP = 6;
    private static final int RIGHT_INSET = 8;
    private static final int BTN_WATCH_W = 48;
    private static final int BTN_DELETE_W = 54;
    private static final int TOOLS_ROW = UiDensity.HEADER_BUTTON_H + 8;
    private static final int TOOLS_GAP = 8;
    private static final int SEARCH_MIN = 76;
    private static final long CONFIRM_MS = 3_000;
    private static final Component SURE = Component.literal("Sure?");
    private static final Component DELETE = Component.literal("Delete");
    private static final DateTimeFormatter WHEN = DateTimeFormatter.ofPattern("MMM d, HH:mm", Locale.ENGLISH);
    private static final String CLIP_GLYPH = FeatureIcons.get("memory");
    private static final String VIDEO_GLYPH = IconCatalog.glyph("videocam");
    private static final MemoryLibrary.Sort[] SORTS = MemoryLibrary.Sort.values();

    private final Map<MemoryClips.Entry, Button> watchButtons = new HashMap<>();
    private final Map<MemoryClips.Entry, Button> deleteButtons = new HashMap<>();
    private final Map<MemoryClips.Entry, SemanticActionControl> watchControls = new HashMap<>();
    private final Map<MemoryClips.Entry, SemanticActionControl> deleteControls = new HashMap<>();
    private final Map<MemoryClips.Entry, RowTextCache> rowTextCache = new HashMap<>();
    private int cachedRowTextWidth = -1;
    private int cachedRowTextStyle = -1;
    private boolean cachedRowTextStreamerMode;

    private record RowTextCache(boolean otherVersion, String line1, String line2) {}

    private volatile List<MemoryClips.Entry> allRows = List.of();
    private List<MemoryClips.Entry> lastReconciledSource;
    private List<MemoryClips.Entry> memoSource;
    private String memoQuery;
    private MemoryLibrary.Sort memoSort;
    private MemoryLibrary.Filter memoFilter;
    private boolean memoStreamer;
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

    private boolean loaded;
    private Path confirmingDelete;
    private long confirmUntil;

    private record Position(String query, MemoryLibrary.Sort sort, MemoryLibrary.Filter filter,
                            Path file, int row, double scroll) {
        MemoryLibraryScreen reopen() {
            var library = new MemoryLibraryScreen(new TitleScreen());
            library.sort = sort;
            library.filter = filter;
            library.restore = this;
            return library;
        }
    }

    private Position restore;

    @Override
    public MemoryViewer.Destination returnTo(Path file) {
        var saved = new Position(searchField == null ? "" : searchField.getValue(), sort, filter, file, indexOf(file), scroll.current());
        return new MemoryViewer.Destination("Memories", saved::reopen);
    }

    private int indexOf(Path file) {
        var rows = currentRows();
        for (int i = 0; i < rows.size(); i++) if (rows.get(i).file().equals(file)) return i;
        return -1;
    }

    public MemoryLibraryScreen(Screen parent) {
        super(Component.literal("Memories"), parent);
        filterControl = new SegmentedControl(Arrays.stream(FILTERS).map(MemoryLibrary.Filter::label).toArray(String[]::new),
                () -> filter.ordinal(), i -> {
                    filter = FILTERS[i];
                    confirmingDelete = null;
                    scroll.set(0);
                }).trackHeight(UiDensity.HEADER_BUTTON_H).glassEnabled(true);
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

    @Override
    protected void init() {
        super.init();
        reload();
        nameFitCache.clear();
        rowTextCache.clear();
        String query = searchField != null ? searchField.getValue() : restore == null ? "" : restore.query();
        boolean searchFocused = searchField != null && searchField.isFocused();
        searchField = new EditBox(this.font, 0, 0, SEARCH_MIN, UiDensity.HEADER_BUTTON_H, Component.literal("Search clips"));
        searchField.setMaxLength(64);
        searchField.setHint(Component.literal("Search memories"));
        layoutHeader();
        searchField.setValue(query);
        searchField.setFocused(searchFocused);
        searchField.setResponder(v -> {
            restore = null;
            scroll.set(0);
        });
        this.addRenderableWidget(searchField);
    }

    private void layoutHeader() {
        if (searchField == null) return;
        int left = listX();
        int totalW = listWidth();
        int maxLabel = 0;
        for (MemoryLibrary.Sort s : SORTS) {
            maxLabel = Math.max(maxLabel, this.font.width(s.label()));
        }
        int desiredSegW = maxLabel + 2 * TextAlignment.FACE_PAD + 4;
        int desiredSortW = desiredSegW * SORTS.length + 2 * (SORTS.length - 1);
        int maxSortW = Math.max(112, totalW - TOOLS_GAP - SEARCH_MIN);
        sortW = Math.min(desiredSortW, maxSortW);
        int searchW = Math.max(SEARCH_MIN, totalW - sortW - TOOLS_GAP);
        int y = toolbarY() + TOOLS_ROW;

        searchField.setX(left);
        searchField.setY(y);
        searchField.setWidth(searchW);
        sortX = left + searchW + TOOLS_GAP;
        sortY = y;
        sortControl.layout(sortX, sortY, sortW, UiDensity.HEADER_BUTTON_H);
        int widest = 0;
        for (var f : FILTERS) widest = Math.max(widest, font.width(f.label()));
        filterW = Math.min(totalW, (widest + 2 * TextAlignment.FACE_PAD + 4) * FILTERS.length + 6);
        filterControl.layout(left, y + TOOLS_ROW, filterW, UiDensity.HEADER_BUTTON_H);
    }

    private void reload() {
        MemoryClips.listLater(minecraft, list -> {
            allRows = list;
            loaded = true;
            // A trim or a new recording can have displaced the watched row while the viewer was open.
            if (restore != null) {
                int now = indexOf(restore.file());
                int shift = now < 0 || restore.row() < 0 ? 0 : (now - restore.row()) * (rowHeight() + rowGap());
                scroll.set(Math.max(0, restore.scroll() + shift));
                restore = null;
            }
            nameFitCache.clear();
            rowTextCache.clear();
        });
    }

    private String query() {
        return searchField == null ? "" : searchField.getValue().trim();
    }

    private int textDx() { return ROW_INSET + THUMB_W + THUMB_GAP; }
    private int deleteDx() { return listWidth() - RIGHT_INSET - BTN_DELETE_W; }
    private int watchDx() { return deleteDx() - GAP - BTN_WATCH_W; }
    private int nameWidth() { return Math.max(48, watchDx() - textDx() - GAP); }

    @Override protected int listWidth() { return frameListWidth(); }
    @Override protected int listTop() { return super.listTop() + (toolsShown() ? 2 * TOOLS_ROW + 2 : 0); }
    @Override protected int rowHeight() { return ROW_H; }
    @Override protected int rowGap() { return 6; }
    @Override protected int nameColumnWidth() { return nameWidth(); }
    @Override protected int editorFieldX(int listX) { return listX + textDx(); }
    @Override protected int editorFieldYOffset() { return NAME_Y - 4; }
    @Override protected String rowLayoutId(MemoryClips.Entry row) { return "memory/" + row.file().getFileName(); }
    @Override protected String headerTitle() { return "Memories"; }

    @Override
    protected List<MemoryClips.Entry> currentRows() {
        List<MemoryClips.Entry> source = allRows;
        String q = query();
        boolean streamer = AuroraConfig.get().streamerModeEnabled;
        if (source != memoSource || !q.equals(memoQuery) || sort != memoSort
                || filter != memoFilter || streamer != memoStreamer) {
            memoRows = MemoryLibrary.filterAndSort(source, q, sort, filter, streamer);
            memoFilter = filter;
            memoStreamer = streamer;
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
        if (!allRows.isEmpty() && !query().isEmpty()) {
            return Component.literal(com.aurora.client.ui.util.ListStateText.noResultsTitle("clips", searchField.getValue()));
        }
        return Component.literal("No clips or recordings yet");
    }

    @Override
    protected ListStateView.Spec emptyStateSpec() {
        if (!loaded) return ListStateView.loading("clips");
        if (!allRows.isEmpty() && !query().isEmpty()) {
            return ListStateView.noResults("clips", searchField.getValue());
        }
        if (filter == MemoryLibrary.Filter.PULSAR) return ListStateView.empty(CLIP_GLYPH,
                "No Pulsar clips", "Use Save clip in Pulsar after a fight");
        if (!allRows.isEmpty()) return ListStateView.empty(CLIP_GLYPH,
                filter == MemoryLibrary.Filter.MARKED ? "No marked memories" : "No " + filter.label().toLowerCase(Locale.ROOT),
                filter == MemoryLibrary.Filter.MARKED ? "Press M while watching to add a marker" : "Select All to see every memory");
        return ListStateView.empty(CLIP_GLYPH, "No clips or recordings yet",
                "Bind Save Clip or Record in Memory's settings");
    }

    @Override
    protected ButtonWidget createToolbarActionBtn() {
        return ButtonWidget.semantic(16, 16, 160, 22, Component.literal("Folder"),
                "Opens the folder your clips and recordings are in.", () -> {
                    Path folder = MemoryClips.directory();
                    try { java.nio.file.Files.createDirectories(folder); } catch (java.io.IOException ignored) { }
                    NativeUi.openPath(folder);
                }).glassBackground(true).theming(Button.Theming.OUTLINED);
    }

    @Override
    public void extractRenderState(GuiGraphicsExtractor ctx, int mouseX, int mouseY, float delta) {
        MemoryThumbnails.pumpUploads();
        super.extractRenderState(ctx, mouseX, mouseY, delta);
    }

    @Override
    protected void paintHeaderGlassPass(GuiGraphicsExtractor ctx) {
        layoutHeader();
        boolean tools = toolsShown();
        searchField.visible = tools;
        searchField.active = tools;
        for (SemanticActionControl control : sortControls) control.setAvailable(tools);
        for (var control : filterControls) control.setAvailable(tools);
        if (!tools) return;
        filterControl.renderGlassPass(ctx, listX(), sortY + TOOLS_ROW, filterW, UiDensity.HEADER_BUTTON_H);
        if (searchField instanceof GlassEditBox glassField) glassField.aurora$renderGlassPass(ctx);
        sortControl.renderGlassPass(ctx, sortX, sortY, sortW, UiDensity.HEADER_BUTTON_H);
    }

    /**
     * Search and sort appear with the first clip (DESIGN_LANGUAGE section 11.10a): an empty
     * library shows only its empty state. A leftover query keeps them, so it can be cleared.
     */
    private boolean toolsShown() {
        return !allRows.isEmpty() || !query().isEmpty();
    }

    @Override
    public void removed() {
        super.removed();
        MemoryThumbnails.retireAll();
    }

    // ---- Rows ----

    @Override
    protected void reconcileRowCaches(List<MemoryClips.Entry> visibleRows) {
        List<MemoryClips.Entry> source = allRows;
        if (source == lastReconciledSource) return;
        lastReconciledSource = source;
        Set<MemoryClips.Entry> live = new HashSet<>(source);
        boolean changed = watchButtons.keySet().retainAll(live);
        changed |= deleteButtons.keySet().retainAll(live);
        rowTextCache.keySet().retainAll(live);
        drop(watchControls, live);
        drop(deleteControls, live);
        if (changed) nameFitCache.clear();
    }

    private void drop(Map<MemoryClips.Entry, SemanticActionControl> controls, Set<MemoryClips.Entry> live) {
        for (var it = controls.entrySet().iterator(); it.hasNext(); ) {
            var entry = it.next();
            if (!live.contains(entry.getKey())) {
                unregisterSemanticControl(entry.getValue());
                it.remove();
            }
        }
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
                    int by = y + (ROW_H - bh) / 2;
                    boolean visible = y + ROW_H > listClipTop() && y < listClipBottom();
                    Button watch = watchButton(row);
                    watch.layout(x + watchDx(), by, BTN_WATCH_W, bh);
                    watchControl(row).setBounds(x + watchDx(), by, BTN_WATCH_W, bh);
                    watchControl(row).setAvailable(visible);
                    watch.renderGlassPass(ctx, x + watchDx(), by, BTN_WATCH_W, bh);
                    Button delete = deleteButton(row);
                    delete.layout(x + deleteDx(), by, BTN_DELETE_W, bh);
                    deleteControl(row).setBounds(x + deleteDx(), by, BTN_DELETE_W, bh);
                    deleteControl(row).setAvailable(visible);
                    delete.renderGlassPass(ctx, x + deleteDx(), by, BTN_DELETE_W, bh);
                },
                () -> rowGlassDrawn.getOrDefault(row, false));
    }

    @Override
    protected void paintRow(GuiGraphicsExtractor ctx, int x, int y, int w, MemoryClips.Entry row, int index, int mouseX, int mouseY) {
        if (MaterialSurface.unified() || !rowGlassDrawn.getOrDefault(row, false)) paintFlatRow(ctx, x, y, w);

        paintThumbnail(ctx, x + ROW_INSET, y + (ROW_H - THUMB_H) / 2, row);

        int tx = x + textDx();
        int tw = nameWidth();
        if (!editing(row)) {
            ctx.text(font, fitName(row.name()), tx, y + NAME_Y, ThemeManager.color(ThemeToken.ON_BACKGROUND), false);
        }

        boolean streamerMode = AuroraConfig.get().streamerModeEnabled;
        int styleKey = AuroraFontRenderer.styleKey();
        if (tw != cachedRowTextWidth || styleKey != cachedRowTextStyle || streamerMode != cachedRowTextStreamerMode) {
            cachedRowTextWidth = tw;
            cachedRowTextStyle = styleKey;
            cachedRowTextStreamerMode = streamerMode;
            rowTextCache.clear();
        }
        RowTextCache text = rowTextCache.computeIfAbsent(row, r -> {
            boolean otherVersion = r.meta().protocolVersion() != SharedConstants.getCurrentVersion().protocolVersion();
            String l1 = MemoryText.fitCaptionParts(font, primaryDetails(r, otherVersion), tw);
            String l2 = MemoryText.fitCaptionPartsEllipsizeLastWord(font, secondaryDetails(r, streamerMode), tw);
            return new RowTextCache(otherVersion, l1, l2);
        });
        int detailsY = AuroraFontRenderer.captionY(font, y + DETAILS_Y, -1);
        ctx.text(font, AuroraFontRenderer.caption(text.line1()), tx, detailsY, text.otherVersion()
                ? ThemeManager.color(ThemeToken.SEMANTIC_WARNING)
                : ThemeManager.color(ThemeToken.ON_BACKGROUND_SECONDARY), false);
        ctx.text(font, AuroraFontRenderer.caption(text.line2()), tx, detailsY + AuroraFontRenderer.captionPitch(font),
                ThemeManager.withAlpha(ThemeManager.color(ThemeToken.ON_BACKGROUND), 0x88), false);

        int bh = UiDensity.FIELD_H;
        int by = y + (ROW_H - bh) / 2;
        Button watch = watchButton(row);
        watch.disabled(text.otherVersion() || pending.contains(row.file()));
        watch.layout(x + watchDx(), by, BTN_WATCH_W, bh);
        sync(watchControl(row), x + watchDx(), BTN_WATCH_W, y, mouseX, mouseY);
        watch.focused(watchControl(row).isFocused());
        watch.render(ctx, x + watchDx(), by, BTN_WATCH_W, bh, mouseX, mouseY);
        Button delete = deleteButton(row);
        delete.disabled(pending.contains(row.file()));
        delete.label(confirming(row) ? SURE : DELETE);
        delete.layout(x + deleteDx(), by, BTN_DELETE_W, bh);
        sync(deleteControl(row), x + deleteDx(), BTN_DELETE_W, y, mouseX, mouseY);
        delete.focused(deleteControl(row).isFocused());
        delete.render(ctx, x + deleteDx(), by, BTN_DELETE_W, bh, mouseX, mouseY);
    }

    private void paintThumbnail(GuiGraphicsExtractor ctx, int tx, int ty, MemoryClips.Entry row) {
        MemoryThumbnails.LoadedTexture thumb = MemoryThumbnails.request(row.file());
        if (thumb != null) {
            double srcAspect = (double) thumb.width() / thumb.height();
            double dstAspect = (double) THUMB_W / THUMB_H;
            int regionW;
            int regionH;
            float u;
            float v;
            if (srcAspect > dstAspect) {
                regionH = thumb.height();
                regionW = Math.max(1, Math.min(thumb.width(), (int) Math.round(thumb.height() * dstAspect)));
                u = (thumb.width() - regionW) / 2f;
                v = 0f;
            } else {
                regionW = thumb.width();
                regionH = Math.max(1, Math.min(thumb.height(), (int) Math.round(thumb.width() / dstAspect)));
                u = 0f;
                v = (thumb.height() - regionH) / 2f;
            }
            ctx.blit(RenderPipelines.GUI_TEXTURED, thumb.id(),
                    tx, ty, u, v, THUMB_W, THUMB_H, regionW, regionH, thumb.width(), thumb.height(), -1);
            RenderUtil.drawRoundedOutlineAA(ctx, tx, ty, THUMB_W, THUMB_H, AuroraTheme.RADIUS_SMALL, 1.0f,
                    ThemeManager.withAlpha(ThemeManager.color(ThemeToken.ON_BACKGROUND), 0x26));
        } else {
            MaterialSurface.inset(ctx, tx, ty, THUMB_W, THUMB_H, AuroraTheme.RADIUS_SMALL, false);
            String glyph = MemoryClipFile.KIND_RECORDING.equals(row.meta().kind()) ? VIDEO_GLYPH : CLIP_GLYPH;
            MaterialIconRenderer.drawIcon(ctx, font, glyph,
                    tx + THUMB_W / 2f, ty + THUMB_H / 2f, 16f,
                    ThemeManager.color(ThemeToken.ON_BACKGROUND_MUTED));
        }
    }

    private static final String SEPARATOR = MemoryText.SEPARATOR;

    /** {@code Clip · 1:00 · 2 markers}, or the Minecraft version first when incompatible. */
    private static String primaryDetails(MemoryClips.Entry row, boolean otherVersion) {
        MemoryClipFile.Meta meta = row.meta();
        StringBuilder b = new StringBuilder();
        if (otherVersion) b.append("Needs Minecraft ").append(meta.minecraftVersion()).append(SEPARATOR);
        b.append(MemoryLibrary.kindLabel(meta));
        b.append(SEPARATOR).append(MemoryNotices.duration(meta.footageMs()));
        if (meta.playable().size() > 1) {
            int pauses = meta.playable().size() - 1;
            b.append(SEPARATOR).append(pauses).append(pauses == 1 ? " pause" : " pauses");
        }
        b.append(SEPARATOR).append(MemoryLibrary.markerLabel(row.markerCount()));
        return b.toString();
    }

    /** {@code Dec 10, 14:32 · 14.2 MB · Singleplayer} (server omitted in Streamer Mode). */
    private static String secondaryDetails(MemoryClips.Entry row, boolean streamerMode) {
        MemoryClipFile.Meta meta = row.meta();
        StringBuilder b = new StringBuilder(WHEN.format(meta.recordedAt().atZone(ZoneId.systemDefault())));
        b.append(SEPARATOR).append(MemoryLibrary.formatSize(row.bytes()));
        String server = MemoryLibrary.serverLabel(meta, streamerMode);
        if (server != null) b.append(SEPARATOR).append(server);
        return b.toString();
    }

    private void sync(SemanticActionControl control, int bx, int bw, int rowY, int mouseX, int mouseY) {
        int bh = UiDensity.FIELD_H;
        int by = rowY + (ROW_H - bh) / 2;
        control.setBounds(bx, by, bw, bh);
        control.setAvailable(rowY + ROW_H > listClipTop() && rowY < listClipBottom());
        control.updatePointer(mouseX, mouseY);
        if (mouseY >= listClipTop() && mouseY < listClipBottom()) {
            com.aurora.client.screen.setting.FeatureSetting.hoverTooltip(control, control.action().accessibleName().getString(),
                    bx, by, bw, bh, mouseX, mouseY);
        }
    }

    @Override
    protected void prepareRowFocus(MemoryClips.Entry row, int x, int y, int width) {
        int bh = UiDensity.FIELD_H;
        int by = y + (ROW_H - bh) / 2;
        locateRowFocus(watchControl(row), x + watchDx(), by, BTN_WATCH_W, bh);
        locateRowFocus(deleteControl(row), x + deleteDx(), by, BTN_DELETE_W, bh);
    }

    private boolean confirming(MemoryClips.Entry row) {
        return row.file().equals(confirmingDelete) && System.currentTimeMillis() < confirmUntil;
    }

    private Button watchButton(MemoryClips.Entry row) {
        return watchButtons.computeIfAbsent(row, k -> {
            boolean compatible = k.meta().protocolVersion() == SharedConstants.getCurrentVersion().protocolVersion();
            Button b = new Button("Watch", () -> {}).disabled(!compatible).glassBackground(true).priority(BlurPanelRenderer.Priority.DETAIL);
            SemanticActionControl control = new SemanticActionControl(SemanticAction.button(
                    Component.literal("Watch " + k.name()),
                    () -> Component.literal(!compatible ? "Requires Minecraft " + k.meta().minecraftVersion()
                            : k.meta().fightId() != null ? "Follow your player through this fight."
                            : "Play this clip with a timeline and a free camera."),
                    Component::empty,
                    () -> compatible && !pending.contains(k.file()),
                    () -> {
                        commitEditors();
                        if (!pending.contains(k.file())) MemoryViewer.watchEntry(minecraft, this, k);
                    }),
                    MinecraftSemanticFeedback.INSTANCE, b::triggerPressAnimation, SemanticActionControl.PointerRouting.MANUAL);
            watchControls.put(k, control);
            registerSemanticControl(control);
            return b;
        });
    }

    private SemanticActionControl watchControl(MemoryClips.Entry row) {
        watchButton(row);
        return watchControls.get(row);
    }

    private Button deleteButton(MemoryClips.Entry row) {
        return deleteButtons.computeIfAbsent(row, k -> {
            Button b = new Button("Delete", () -> {}).destructive(true);
            SemanticActionControl control = new SemanticActionControl(SemanticAction.button(
                    Component.literal("Delete " + k.name()),
                    () -> Component.literal("Deletes this file. Press again within three seconds to confirm."),
                    Component::empty,
                    () -> !pending.contains(k.file()),
                    () -> {
                        commitEditors();
                        if (pending.contains(k.file())) return;
                        if (!confirming(k)) {
                            confirmingDelete = k.file();
                            confirmUntil = System.currentTimeMillis() + CONFIRM_MS;
                            return;
                        }
                        confirmingDelete = null;
                        if (editing(k)) cancelEdit();
                        update(k, () -> MemoryClips.delete(k.file()), "Deleted " + k.name());
                    }),
                    MinecraftSemanticFeedback.INSTANCE, b::triggerPressAnimation, SemanticActionControl.PointerRouting.MANUAL);
            deleteControls.put(k, control);
            registerSemanticControl(control);
            return b;
        });
    }

    private SemanticActionControl deleteControl(MemoryClips.Entry row) {
        deleteButton(row);
        return deleteControls.get(row);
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
            if (searchField != null) searchField.setFocused(false);
            return true;
        }
        return false;
    }

    @Override
    protected boolean rowClicked(double mouseX, double mouseY, com.aurora.client.ui.layout.ScreenLayout.Box box, MemoryClips.Entry row) {
        int left = InputConstants.MOUSE_BUTTON_LEFT;
        SemanticActionControl watch = watchControls.get(row);
        if (watch != null && watch.activateFromPointer(mouseX, mouseY, left)) {
            if (searchField != null) searchField.setFocused(false);
            setFocused(watch);
            return true;
        }
        SemanticActionControl delete = deleteControls.get(row);
        if (delete != null && delete.activateFromPointer(mouseX, mouseY, left)) {
            if (searchField != null) searchField.setFocused(false);
            return true;
        }
        if (pending.contains(row.file())) return true;
        int nameLeft = editorFieldX((int) box.x());
        if (mouseX >= nameLeft && mouseX < nameLeft + nameWidth()) {
            if (searchField != null) searchField.setFocused(false);
            startEditing(row, row.name());
            return true;
        }
        return false;
    }

    @Override
    public boolean keyPressed(KeyEvent event) {
        if (nameField != null && nameField.isFocused() && renameEditorVisible()) {
            return super.keyPressed(event);
        }
        int key = event.key();
        if (key == InputConstants.KEY_F && event.hasControlDown() && toolsShown() && searchField != null) {
            this.setFocused(searchField);
            searchField.setFocused(true);
            searchField.moveCursorToEnd(false);
            return true;
        }
        if (key == InputConstants.KEY_ESCAPE && searchField != null && !searchField.getValue().isEmpty()) {
            searchField.setValue("");
            searchField.setFocused(false);
            return true;
        }
        if (key == InputConstants.KEY_ESCAPE && filter != MemoryLibrary.Filter.ALL) {
            filter = MemoryLibrary.Filter.ALL;
            scroll.set(0);
            return true;
        }
        if (searchField != null && searchField.isFocused()) {
            if (key == InputConstants.KEY_ESCAPE) {
                searchField.setFocused(false);
                return true;
            }
            if (searchField.keyPressed(event)) {
                scroll.set(0);
                return true;
            }
        }
        return super.keyPressed(event);
    }

    @Override
    public boolean charTyped(CharacterEvent event) {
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
        if (candidate.matches(".*[\\\\/:*?\"<>|].*") || candidate.startsWith(".") || candidate.endsWith(".")) {
            return "Names can't use \\ / : * ? \" < > | or start or end with a dot";
        }
        for (MemoryClips.Entry other : allRows) {
            if (other != row && other.name().equalsIgnoreCase(candidate)) return "Another clip has that name";
        }
        return null;
    }

    @Override
    protected void applyRename(MemoryClips.Entry row, String newValue) {
        update(row, () -> MemoryClips.rename(row.file(), newValue) != null, "Renamed to " + newValue);
    }

    private void update(MemoryClips.Entry row, java.util.function.Supplier<Boolean> operation, String success) {
        if (!pending.add(row.file())) return;
        CompletableFuture.supplyAsync(operation, MemoryRecorder.WORKER).whenCompleteAsync((ok, error) -> {
            pending.remove(row.file());
            flash(Boolean.TRUE.equals(ok) ? success : "Couldn't update " + row.name());
            reload();
        }, minecraft);
    }

    @Override protected void commitEditors() { commitEdit(); }

    @Override
    protected void paintEditorGlassPass(GuiGraphicsExtractor ctx, List<MemoryClips.Entry> rows, int listX) {
        if (layoutRenameField() == null || !renameEditorVisible()) return;
        if (nameField instanceof GlassEditBox glassField) glassField.aurora$renderGlassPass(ctx);
    }

    @Override
    protected void paintTail(GuiGraphicsExtractor ctx, int mouseX, int mouseY, float delta, List<MemoryClips.Entry> rows, int listX) {
        if (toolsShown()) {
            int fy = sortY + TOOLS_ROW;
            filterControl.renderShapes(ctx, listX, fy, filterW, UiDensity.HEADER_BUTTON_H);
            filterControl.renderOverlay(ctx, listX, fy, filterW, UiDensity.HEADER_BUTTON_H, mouseX, mouseY);
            int sw = AuroraFontRenderer.captionWidth(font, summary);
            if (sw + TOOLS_GAP <= listWidth() - filterW) {
                ctx.text(font, AuroraFontRenderer.caption(summary), listX + listWidth() - sw,
                        AuroraFontRenderer.captionY(font, fy + 6, -1), ThemeManager.color(ThemeToken.ON_BACKGROUND_SECONDARY), false);
            }
            sortControl.renderShapes(ctx, sortX, sortY, sortW, UiDensity.HEADER_BUTTON_H);
            sortControl.renderOverlay(ctx, sortX, sortY, sortW, UiDensity.HEADER_BUTTON_H, mouseX, mouseY);
        }
        renderToast(ctx);
        EditBox editor = layoutRenameField();
        if (editor != null && renameEditorVisible()) {
            renderEditorClipped(ctx, editor, listX, mouseX, mouseY, delta);
            if (editorError != null) renderFieldMessage(ctx, editor, editorError, listX);
        }
    }
}
