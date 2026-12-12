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
    private int playWidth = 54;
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

    private enum Command {
        WATCH("Watch"), MARKER("Jump"), RESUME("Resume"), RESTART("Restart"), PULSAR("Pulsar"), DELETE("Delete");

        final String label;
        Command(String label) { this.label = label; }
        boolean playback() { return this != PULSAR && this != DELETE; }
    }

    private record RowAction(Command command, Button button, SemanticActionControl control, int dy) {}
    private record RowActions(RowAction[] buttons, MemoryProgress.Point position,
                              MemoryLibrary.NamedMarker marker, int searchVersion) {}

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
        var saved = restore != null ? restore : new Position(searchField == null ? "" : searchField.getValue(),
                sort, filter, file, indexOf(file), scroll.current());
        return new MemoryViewer.Destination("Memories", saved::reopen);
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
            filter = MemoryLibrary.Filter.ALL;
            String name = entry.name();
            int end = Math.min(name.length(), 64);
            if (end > 0 && Character.isHighSurrogate(name.charAt(end - 1))) end--;
            query = name.substring(0, end);
            if (searchField != null) searchField.setValue(query);
        }
        // Anchor this file at the top even when several clips share a display name.
        restore = new Position(query, sort, filter, entry.file(), 0, 0);
        confirmingDelete = null;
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
        rowTextCache.clear();
        String query = searchField != null ? searchField.getValue() : restore == null ? "" : restore.query();
        boolean searchFocused = searchField != null && searchField.isFocused();
        searchField = new EditBox(this.font, 0, 0, SEARCH_MIN, UiDensity.HEADER_BUTTON_H, Component.literal("Search clips and marker names"));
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
        // Text-only buttons reserve ten pixels on either side of their centered label.
        playWidth = Math.max(BTN_DELETE_W, Math.max(font.width("Resume"), font.width("Restart")) + 20);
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
            rowTextCache.clear();
        });
    }

    private String query() {
        return searchField == null ? "" : searchField.getValue().trim();
    }

    private int textDx() { return ROW_INSET + THUMB_W + THUMB_GAP; }
    private int deleteDx() { return listWidth() - RIGHT_INSET - BTN_DELETE_W; }
    private int watchDx() { return deleteDx() - GAP - playWidth; }
    private int nameWidth() { return Math.max(48, watchDx() - textDx() - GAP); }

    @Override protected int listWidth() { return frameListWidth(); }
    @Override protected int listTop() { return super.listTop() + (toolsShown() ? 2 * TOOLS_ROW + 2 : 0); }
    @Override protected int rowHeight() { return ROW_H; }
    @Override protected int rowGap() { return 6; }
    @Override protected int nameInputLimit() { return 256; }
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
            if (!q.equals(memoQuery) || streamer != memoStreamer) {
                rowTextCache.clear();
                searchVersion++;
            }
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
        for (var it = actions.entrySet().iterator(); it.hasNext(); ) {
            var entry = it.next();
            if (live.contains(entry.getKey())) continue;
            for (RowAction action : entry.getValue().buttons()) unregisterSemanticControl(action.control());
            it.remove();
        }
        rowTextCache.keySet().retainAll(live);
    }

    private int actionX(int x, RowAction action) {
        return x + (action.command().playback() ? watchDx() : deleteDx());
    }

    private int actionWidth(RowAction action) {
        return action.command().playback() ? playWidth : BTN_DELETE_W;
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

        paintThumbnail(ctx, x + ROW_INSET, y + (ROW_H - THUMB_H) / 2, row);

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
            String l2 = marker == null ? MemoryText.fitCaptionPartsEllipsizeLastWord(font, secondaryDetails(row, streamerMode), tw)
                    : AuroraFontRenderer.ellipsizeCaption(font, "Marker" + MemoryText.SEPARATOR + marker.name(), tw);
            String name = row.name();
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
        if (play.position() != null) {
            int left = x + ROW_INSET, top = y + (ROW_H + THUMB_H) / 2 - 2;
            RenderUtil.drawRoundedRectAA(ctx, left, top, THUMB_W, 2, AuroraTheme.RADIUS_SMALL,
                    ThemeManager.color(ThemeToken.ON_BACKGROUND_FAINT));
            RenderUtil.drawRoundedRectAA(ctx, left, top, Math.max(2, THUMB_W * play.position().fraction()), 2, AuroraTheme.RADIUS_SMALL,
                    ThemeManager.color(ThemeToken.ACCENT));
        }
        boolean busy = pending.contains(row.file());
        for (RowAction action : play.buttons()) {
            Button button = action.button();
            int top = y + action.dy(), left = actionX(x, action), width = actionWidth(action);
            button.disabled(busy || action.command().playback() && text.otherVersion());
            if (action.command() == Command.DELETE) button.label(confirming(row) ? SURE : DELETE);
            button.layout(left, top, width, bh);
            sync(action.control(), left, width, top, mouseX, mouseY);
            button.focused(action.control().isFocused());
            button.render(ctx, left, top, width, bh, mouseX, mouseY);
        }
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
    private static String primaryDetails(MemoryClips.Entry row, boolean otherVersion, MemoryProgress.Point point) {
        MemoryClipFile.Meta meta = row.meta();
        StringBuilder b = new StringBuilder();
        if (otherVersion) b.append("Needs Minecraft ").append(meta.minecraftVersion()).append(SEPARATOR);
        b.append(MemoryLibrary.kindLabel(meta));
        b.append(SEPARATOR);
        if (point == null || meta.playable().size() > 1) b.append(MemoryNotices.duration(meta.footageMs()));
        else b.append(MemoryTimelineView.formatPrecise(point.offsetMs())).append(" / ").append(MemoryTimelineView.formatPrecise(point.timelineMs()));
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
        var marker = MemoryLibrary.matchingMarker(row, memoQuery, memoStreamer);
        if (cached != null) {
            if (java.util.Objects.equals(marker, cached.marker())) {
                var same = new RowActions(cached.buttons(), cached.position(), marker, searchVersion);
                actions.put(row, same);
                return same;
            }
            for (RowAction action : cached.buttons()) unregisterSemanticControl(action.control());
        }
        boolean compatible = row.meta().protocolVersion() == SharedConstants.getCurrentVersion().protocolVersion();
        boolean linked = row.meta().fightId() != null;
        var point = compatible ? MemoryClips.PROGRESS.get(row.file(), row.meta()) : null;
        int center = (ROW_H - UiDensity.FIELD_H) / 2;
        int shift = (UiDensity.FIELD_H + 2) / 2;
        boolean jump = compatible && marker != null;
        RowAction[] buttons = new RowAction[2 + (point != null || jump ? 1 : 0) + (linked ? 1 : 0)];
        int i = 0;
        if (jump) {
            buttons[i++] = action(row, Command.MARKER, center - shift, 0, true, marker, true);
            buttons[i++] = point == null ? action(row, Command.WATCH, center + shift, 0, true)
                    : action(row, Command.RESUME, center + shift, point.offsetMs(), true, null, false);
        } else if (point == null) buttons[i++] = action(row, Command.WATCH, center, 0, compatible);
        else {
            buttons[i++] = action(row, Command.RESUME, center - shift, point.offsetMs(), true);
            buttons[i++] = action(row, Command.RESTART, center + shift, 0, true);
        }
        if (linked) buttons[i++] = action(row, Command.PULSAR, center - shift, 0, true);
        buttons[i] = action(row, Command.DELETE, linked ? center + shift : center, 0, true);
        var result = new RowActions(buttons, point, marker, searchVersion);
        actions.put(row, result);
        return result;
    }

    private RowAction action(MemoryClips.Entry row, Command command, int dy, long offsetMs, boolean enabled) {
        return action(row, command, dy, offsetMs, enabled, null, command == Command.RESUME);
    }

    private RowAction action(MemoryClips.Entry row, Command command, int dy, long offsetMs,
                             boolean enabled, MemoryLibrary.NamedMarker marker, boolean primary) {
        boolean resume = command == Command.RESUME;
        Button button = new Button(command.label, () -> {}).disabled(!enabled).primary(primary)
                .destructive(command == Command.DELETE);
        if (command != Command.DELETE) button.glassStyle(primary ? Button.GlassStyle.STAINED : Button.GlassStyle.NEUTRAL)
                .priority(BlurPanelRenderer.Priority.DETAIL);
        String at = marker != null ? " to marker · " + marker.name() : resume ? " at " + MemoryTimelineView.formatPrecise(offsetMs) : "";
        String hint = switch (command) {
            case PULSAR -> "Open the fight in Pulsar History without leaving your world.";
            case DELETE -> "Deletes this file. Press again within three seconds to confirm.";
            case MARKER -> "Open the clip paused at this marker with Edit controls.";
            case RESUME -> "Continue where you left off in this game session.";
            case WATCH, RESTART -> !enabled ? "Requires Minecraft " + row.meta().minecraftVersion()
                    : row.meta().fightId() != null ? "Follow your player from the beginning."
                    : "Play from the beginning with a free camera.";
        };
        SemanticActionControl control = new SemanticActionControl(SemanticAction.button(
                Component.literal(command.label + at + MemoryText.SEPARATOR + row.name()),
                () -> Component.literal(hint), Component::empty,
                () -> enabled && !pending.contains(row.file()),
                () -> activate(row, command, offsetMs, marker)),
                MinecraftSemanticFeedback.INSTANCE, button::triggerPressAnimation, SemanticActionControl.PointerRouting.MANUAL);
        registerSemanticControl(control);
        return new RowAction(command, button, control, dy);
    }

    private void activate(MemoryClips.Entry row, Command command, long offsetMs, MemoryLibrary.NamedMarker marker) {
        commitEditors();
        if (pending.contains(row.file()) || editorError != null) return;
        if (command == Command.DELETE && !confirming(row)) {
            confirmingDelete = row.file();
            confirmUntil = System.currentTimeMillis() + CONFIRM_MS;
            return;
        }
        confirmingDelete = null;
        switch (command) {
            case DELETE -> update(row, () -> MemoryClips.delete(row.file()), "Deleted " + row.name());
            case PULSAR -> dev.phenomena.PhenomenaClient.openFight(this, row.meta().fightId(),
                    () -> flash("Recording unavailable in Pulsar History"));
            case MARKER, WATCH, RESUME, RESTART -> MemoryViewer.watchEntry(minecraft, this, row, offsetMs, marker);
        }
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
        for (RowAction action : actions(row).buttons()) {
            if (action.control().activateFromPointer(mouseX, mouseY, left)) {
                if (searchField != null) searchField.setFocused(false);
                setFocused(action.control());
                return true;
            }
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
        if (row.name().equals(candidate)) return null;
        String problem = MemoryLibrary.nameProblem(candidate);
        if (problem != null) return problem;
        for (MemoryClips.Entry other : allRows) {
            if (other != row && other.name().equalsIgnoreCase(candidate)) return "Another clip has that name";
        }
        return null;
    }

    @Override
    protected void applyRename(MemoryClips.Entry row, String newValue) {
        if (row.name().equals(newValue)) return;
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
