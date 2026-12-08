package com.aurora.client.screen;

import com.aurora.client.adapter.NativeUi;
import com.aurora.client.screenshot.ScreenshotIO;
import com.aurora.client.screenshot.ScreenshotIndex;
import com.aurora.client.theme.ThemeManager;
import com.aurora.client.theme.ThemeToken;
import com.aurora.client.ui.component.Button;
import com.aurora.client.ui.component.ButtonWidget;
import com.aurora.client.ui.component.GlassSurface;
import com.aurora.client.ui.component.MaterialSurface;
import com.aurora.client.ui.component.ScrollbarChrome;
import com.aurora.client.ui.component.ThemedScreen;
import com.aurora.client.ui.component.Toast;
import com.aurora.client.ui.interaction.ArmedAction;
import com.aurora.client.ui.util.AuroraFontRenderer;
import com.aurora.client.ui.util.FieldMessage;
import com.aurora.client.ui.util.MaterialIconRenderer;
import com.aurora.client.ui.util.RenderUtil;
import com.aurora.client.ui.util.UiDensity;
import com.aurora.client.util.AuroraTheme;
import com.aurora.client.util.SmoothScroll;
import com.mojang.blaze3d.platform.InputConstants;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.network.chat.Component;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.CompletableFuture;

/**
 * In-game Screenshot Manager: browse {@code screenshots/} with async-decoded
 * thumbnails, search, inspect full previews, rename, delete (with 3 s
 * press-again confirmation), copy image to system clipboard, and perform
 * non-destructive drag-to-crop saves.
 */
public class ScreenshotManagerScreen extends Screen implements ThemedScreen {
    @Override public boolean parentGlassOnly() { return true; }

    private static final int CARD_GAP = 8;
    private static final int CARD_MIN_W = 132;
    private static final int CARD_THUMB_H = 74;
    private static final int CARD_FOOTER_H = 26;
    private static final int CARD_H = CARD_THUMB_H + CARD_FOOTER_H;

    private final Screen parent;
    private final SmoothScroll scroll = new SmoothScroll(60.0).boundedMotion();
    private final Toast toast = new Toast();
    private final ArmedAction deleteConfirm = new ArmedAction();

    private Path screenshotsDir;
    private List<ScreenshotIndex.Entry> allEntries = List.of();
    private List<ScreenshotIndex.Entry> filteredEntries = List.of();
    private String lastFilterQuery = null;
    private boolean needsScan = true;
    private long scanSequence;
    private long detailSession;
    private ScanSelection scanSelection;
    private record ScanSelection(Path path, long detailSession) {}
    /** Keyboard-focused grid card index (-1 = none). */
    private int focusedGridIndex = -1;

    // Detail mode state (null = grid view)
    private ScreenshotIndex.Entry selected;
    private boolean cropMode;
    private boolean draggingCrop;
    private boolean savingCrop;
    private float cropX0, cropY0, cropX1, cropY1;
    private int previewX, previewY, previewW, previewH;

    // Frame geometry
    private int panelX, panelY, panelW, panelH;
    private int bodyX, bodyY, bodyW, bodyH;
    private int headerRightLimit, detailTitleX;

    // Widgets
    private EditBox searchField;
    private EditBox renameField;
    private String renameError;
    private ButtonWidget deleteBtn;
    private boolean deleteBtnArmed;
    private ButtonWidget cropBtn;
    private ButtonWidget saveCropBtn;

    public ScreenshotManagerScreen(Screen parent) {
        super(Component.literal("Screenshots"));
        this.parent = parent;
    }

    private Path dir() {
        if (screenshotsDir == null && this.minecraft != null) {
            screenshotsDir = this.minecraft.gameDirectory.toPath().resolve("screenshots");
        }
        return screenshotsDir;
    }

    @Override
    protected void init() {
        var frame = UiDensity.window(this.width, this.height);
        panelX = frame.x();
        panelY = frame.y();
        panelW = frame.width();
        panelH = frame.height();

        int pad = UiDensity.TITLE_X;
        bodyX = panelX + pad;
        bodyW = panelW - pad * 2;

        if (needsScan) {
            needsScan = false;
            rescanAsync(null);
        }

        int bh = UiDensity.HEADER_BUTTON_H;
        int doneW = UiDensity.HEADER_BUTTON_W;
        int doneX = panelX + panelW - UiDensity.FRAME_EDGE - doneW;
        int headerBtnY = panelY + UiDensity.HEADER_TOP;

        if (selected == null) {
            buildGridWidgets(headerBtnY, bh, doneX, doneW);
        } else {
            buildDetailWidgets(headerBtnY, bh, doneX, doneW);
        }
    }

    private void buildGridWidgets(int headerBtnY, int bh, int doneX, int doneW) {
        int folderW = Math.max(76, this.font.width("Open folder") + 22);
        int folderX = doneX - folderW - 6;
        headerRightLimit = folderX - 8;
        this.addRenderableWidget(ButtonWidget.semantic(folderX, headerBtnY, folderW, bh,
                Component.literal("Open folder"),
                "Opens Minecraft's screenshots folder in your file manager.",
                this::openScreenshotsFolder).glassBackground(true));
        this.addRenderableWidget(ButtonWidget.semantic(doneX, headerBtnY, doneW, bh,
                Component.literal("Done"), "Returns to the previous screen.", this::onClose)
                .glassStyle(Button.GlassStyle.STAINED).primary(true));

        int toolsY = panelY + UiDensity.HEADER + 4;
        String prevQuery = searchField != null ? searchField.getValue() : "";
        searchField = new EditBox(this.font, bodyX, toolsY, bodyW, bh, Component.literal("Search screenshots"));
        searchField.setMaxLength(80);
        searchField.setHint(Component.literal("Search screenshots"));
        searchField.setValue(prevQuery);
        searchField.setResponder(q -> {
            lastFilterQuery = null;
            scroll.set(0);
            refreshFiltered();
        });
        this.addRenderableWidget(searchField);

        bodyY = toolsY + bh + 8;
        bodyH = Math.max(40, panelY + panelH - UiDensity.FRAME_EDGE - bodyY);
        renameField = null;
        deleteBtn = null;
        cropBtn = null;
        saveCropBtn = null;
    }

    private void buildDetailWidgets(int headerBtnY, int bh, int doneX, int doneW) {
        int backW = Math.max(54, this.font.width("Back") + 22);
        detailTitleX = panelX + UiDensity.TITLE_X + backW + 8;
        headerRightLimit = doneX - 8;
        this.addRenderableWidget(ButtonWidget.semantic(panelX + UiDensity.TITLE_X, headerBtnY, backW, bh,
                Component.literal("Back"), "Returns to the screenshots grid.", this::leaveDetail)
                .glassBackground(true));
        this.addRenderableWidget(ButtonWidget.semantic(doneX, headerBtnY, doneW, bh,
                Component.literal("Done"), "Returns to the previous screen.", this::onClose)
                .glassStyle(Button.GlassStyle.STAINED).primary(true));

        int renameY = panelY + UiDensity.HEADER + 4;
        int applyW = 64;
        int fieldW = Math.max(80, bodyW - applyW - 6);
        renameField = new EditBox(this.font, bodyX, renameY, fieldW, bh, Component.literal("Rename screenshot"));
        renameField.setMaxLength(120);
        renameField.setValue(selected.displayName());
        renameField.setResponder(v -> renameError = ScreenshotIndex.validateRename(v, dir(), selected.path()));
        this.addRenderableWidget(renameField);
        this.addRenderableWidget(ButtonWidget.semantic(bodyX + fieldW + 6, renameY, applyW, bh,
                Component.literal("Rename"), "Renames this screenshot file.", this::commitRename)
                .glassBackground(true));

        int actionY = panelY + panelH - UiDensity.FRAME_EDGE - bh;
        int gap = 6;
        int count = cropMode ? 5 : 4;
        String cropLabel = cropMode ? "Cancel crop" : "Crop";
        String saveLabel = savingCrop ? "Saving..." : "Save crop";
        String delLabel = deleteConfirm.isArmed() ? "Confirm delete" : "Delete";
        // Size bottom action buttons from their natural label widths (+ 22 px padding so Button
        // never ellipsizes), distributing leftover slack evenly across the row.
        int[] nat = cropMode
                ? new int[]{
                        Math.max(44, this.font.width("Copy") + 22),
                        Math.max(64, this.font.width(cropLabel) + 22),
                        Math.max(60, this.font.width(saveLabel) + 22),
                        Math.max(44, this.font.width("Open") + 22),
                        Math.max(68, this.font.width("Confirm delete") + 22)
                }
                : new int[]{
                        Math.max(48, this.font.width("Copy") + 22),
                        Math.max(48, this.font.width(cropLabel) + 22),
                        Math.max(48, this.font.width("Open") + 22),
                        Math.max(68, this.font.width("Confirm delete") + 22)
                };
        int avail = Math.max(count * 36, bodyW - gap * (count - 1));
        int natSum = 0;
        for (int n : nat) natSum += n;
        int[] widths = new int[count];
        int used = 0;
        for (int i = 0; i < count; i++) {
            widths[i] = i == count - 1
                    ? Math.max(36, avail - used)
                    : (natSum <= avail
                            ? nat[i] + (avail - natSum) / count
                            : Math.max(36, (int) Math.floor(nat[i] * (avail / (double) natSum))));
            used += widths[i];
        }
        int bx = bodyX;
        int slot = 0;

        this.addRenderableWidget(ButtonWidget.semantic(bx, actionY, widths[slot], bh,
                Component.literal("Copy"), "Copies this screenshot image to your system clipboard.", this::copySelected)
                .glassBackground(true));
        bx += widths[slot++] + gap;

        cropBtn = this.addRenderableWidget(ButtonWidget.semantic(bx, actionY, widths[slot], bh,
                Component.literal(cropLabel),
                "Drag on the preview image to select a region and save a cropped copy.",
                this::toggleCropMode).glassBackground(true));
        bx += widths[slot++] + gap;

        saveCropBtn = null;
        if (cropMode) {
            saveCropBtn = this.addRenderableWidget(ButtonWidget.semantic(bx, actionY, widths[slot], bh,
                    Component.literal(saveLabel),
                    "Saves the selected region as a new PNG file alongside the original.",
                    this::saveCrop).glassStyle(Button.GlassStyle.STAINED).primary(true));
            saveCropBtn.active = !savingCrop;
            bx += widths[slot++] + gap;
        }

        this.addRenderableWidget(ButtonWidget.semantic(bx, actionY, widths[slot], bh,
                Component.literal("Open"), "Opens this screenshot in your system image viewer.",
                () -> { if (selected != null) NativeUi.openPath(selected.path()); })
                .glassBackground(true));
        bx += widths[slot++] + gap;

        deleteBtn = this.addRenderableWidget(ButtonWidget.semantic(bx, actionY, Math.max(36, bodyX + bodyW - bx), bh,
                Component.literal(delLabel),
                "Deletes this screenshot permanently. Press again to confirm.",
                this::deleteSelected).destructive(true));
        deleteBtnArmed = deleteConfirm.isArmed();

        bodyY = renameY + bh + 12;
        bodyH = Math.max(40, actionY - 8 - bodyY);
        searchField = null;
    }

    private void rescanAsync(Path selectAfter) {
        Path folder = dir();
        long sequence = ++scanSequence;
        if (selectAfter != null) scanSelection = new ScanSelection(selectAfter, detailSession);
        CompletableFuture.supplyAsync(() -> ScreenshotIndex.scan(folder)).thenAccept(list -> {
            if (this.minecraft == null) return;
            this.minecraft.execute(() -> {
                if (sequence != scanSequence) return;
                allEntries = list;
                lastFilterQuery = null;
                refreshFiltered();
                ScanSelection selection = scanSelection;
                scanSelection = null;
                if (selection != null && selection.detailSession() == detailSession) {
                    for (ScreenshotIndex.Entry e : allEntries) {
                        if (e.path().equals(selection.path())) {
                            openDetail(e);
                            return;
                        }
                    }
                }
            });
        });
    }

    private void refreshFiltered() {
        String q = searchField != null ? searchField.getValue() : "";
        if (q.equals(lastFilterQuery)) return;
        lastFilterQuery = q;
        filteredEntries = ScreenshotIndex.filter(allEntries, q);
        if (focusedGridIndex >= filteredEntries.size()) {
            focusedGridIndex = filteredEntries.isEmpty() ? -1 : filteredEntries.size() - 1;
        }
    }

    private void openDetail(ScreenshotIndex.Entry entry) {
        detailSession++;
        selected = entry;
        cropMode = false;
        draggingCrop = false;
        savingCrop = false;
        renameError = null;
        deleteConfirm.disarm();
        rebuildWidgets();
    }

    private void leaveDetail() {
        openDetail(null);
    }

    private void openScreenshotsFolder() {
        Path folder = dir();
        if (folder == null) return;
        try { Files.createDirectories(folder); } catch (Exception ignored) {}
        NativeUi.openPath(folder);
    }

    private void commitRename() {
        if (selected == null || renameField == null) return;
        String raw = renameField.getValue();
        String problem = ScreenshotIndex.validateRename(raw, dir(), selected.path());
        if (problem != null) {
            renameError = problem;
            return;
        }
        try {
            Path renamed = ScreenshotIndex.rename(selected.path(), raw);
            String fileName = renamed.getFileName().toString();
            openDetail(new ScreenshotIndex.Entry(renamed, fileName, ScreenshotIndex.stripPng(fileName),
                    selected.modifiedMs(), selected.sizeBytes()));
            toast.flash("Renamed → " + renamed.getFileName(), 1800L);
            rescanAsync(null);
        } catch (Exception e) {
            renameError = e.getMessage() != null ? e.getMessage() : "Could not rename";
        }
    }

    private void copySelected() {
        if (selected == null) return;
        ScreenshotIO.copyImageToClipboardAsync(selected.path()).thenAccept(msg -> {
            if (this.minecraft != null) this.minecraft.execute(() -> toast.flash(msg, 1800L));
        });
    }

    private void toggleCropMode() {
        if (savingCrop) return;
        cropMode = !cropMode;
        draggingCrop = false;
        if (cropMode) {
            cropX0 = 0.15f; cropY0 = 0.15f;
            cropX1 = 0.85f; cropY1 = 0.85f;
        }
        rebuildWidgets();
    }

    private void saveCrop() {
        if (selected == null || !cropMode || savingCrop || previewW <= 0 || previewH <= 0) return;
        long session = detailSession;
        Path src = selected.path();
        float x0 = cropX0, y0 = cropY0, x1 = cropX1, y1 = cropY1;
        savingCrop = true;
        if (saveCropBtn != null) {
            saveCropBtn.active = false;
            saveCropBtn.setMessage(Component.literal("Saving..."));
        }
        ScreenshotIO.cropAsync(src, x0, y0, x1, y1).whenComplete((out, err) -> {
            if (this.minecraft == null) return;
            this.minecraft.execute(() -> {
                if (session != detailSession) {
                    if (err == null && !needsScan) rescanAsync(null);
                    return;
                }
                savingCrop = false;
                if (err != null) {
                    Throwable cause = err instanceof java.util.concurrent.CompletionException ce && ce.getCause() != null
                            ? ce.getCause() : err;
                    toast.flash("Crop failed: " + cause.getMessage(), 2200L);
                    if (saveCropBtn != null) {
                        saveCropBtn.active = true;
                        saveCropBtn.setMessage(Component.literal("Save crop"));
                    }
                } else {
                    cropMode = false;
                    draggingCrop = false;
                    rebuildWidgets();
                    toast.flash("Saved " + out.getFileName(), 2000L);
                    rescanAsync(out);
                }
            });
        });
    }

    private void deleteSelected() {
        if (selected == null) return;
        if (deleteConfirm.press()) {
            Path victim = selected.path();
            try {
                if (ScreenshotIndex.delete(dir(), victim)) {
                    toast.flash("Deleted " + victim.getFileName(), 1800L);
                    leaveDetail();
                    rescanAsync(null);
                }
            } catch (Exception e) {
                toast.flash("Delete failed", 2000L);
            }
        }
        syncDeleteButton();
    }

    private void syncDeleteButton() {
        if (deleteBtn == null) return;
        boolean armed = deleteConfirm.isArmed();
        if (armed == deleteBtnArmed) return;
        deleteBtnArmed = armed;
        deleteBtn.setMessage(Component.literal(armed ? "Confirm delete" : "Delete"));
    }

    private int columns() {
        return Math.max(1, (bodyW + CARD_GAP) / (CARD_MIN_W + CARD_GAP));
    }

    private int cardWidth() {
        int cols = columns();
        return (bodyW - CARD_GAP * (cols - 1)) / cols;
    }

    private int totalGridHeight() {
        if (filteredEntries.isEmpty()) return 0;
        int cols = columns();
        int rows = (filteredEntries.size() + cols - 1) / cols;
        return rows * CARD_H + Math.max(0, rows - 1) * CARD_GAP;
    }

    @Override
    public void onClose() {
        if (selected != null) {
            leaveDetail();
            return;
        }
        NativeUi.setScreen(this.minecraft, parent);
    }

    @Override
    public void removed() {
        super.removed();
        ++scanSequence;
        ++detailSession;
        scanSelection = null;
        savingCrop = false;
        needsScan = true;
        ScreenshotIO.retireAll();
    }

    @Override
    public boolean keyPressed(KeyEvent event) {
        int key = event.key();
        if (renameField != null && renameField.isFocused()) {
            if (key == InputConstants.KEY_RETURN || key == InputConstants.KEY_NUMPADENTER) {
                commitRename();
                return true;
            }
            if (key == InputConstants.KEY_ESCAPE) {
                renameField.setFocused(false);
                return true;
            }
        }
        if (deleteConfirm.isArmed() && key == InputConstants.KEY_ESCAPE) {
            deleteConfirm.disarm();
            syncDeleteButton();
            return true;
        }
        if (cropMode && key == InputConstants.KEY_ESCAPE) {
            toggleCropMode();
            return true;
        }
        // Grid view shortcuts, Escape unwinding (clear search first), and arrow navigation.
        if (selected == null) {
            if (key == InputConstants.KEY_F && event.hasControlDown() && searchField != null) {
                this.setFocused(searchField);
                searchField.setFocused(true);
                searchField.moveCursorToEnd(false);
                focusedGridIndex = -1;
                return true;
            }
            if (key == InputConstants.KEY_ESCAPE && searchField != null && !searchField.getValue().isEmpty()) {
                searchField.setValue("");
                searchField.setFocused(false);
                return true;
            }
            boolean searchFocused = searchField != null && searchField.isFocused();
            int dx = !searchFocused && key == InputConstants.KEY_LEFT ? -1
                    : !searchFocused && key == InputConstants.KEY_RIGHT ? 1 : 0;
            int dy = key == InputConstants.KEY_UP ? -1
                    : key == InputConstants.KEY_DOWN ? 1 : 0;
            if ((dx != 0 || dy != 0) && !filteredEntries.isEmpty()
                    && (searchFocused || focusedGridIndex >= 0 || this.getFocused() == null)) {
                int cols = columns();
                int next = com.aurora.client.ui.util.GridNav.step(focusedGridIndex, filteredEntries.size(), cols, dx, dy);
                if (next >= 0) {
                    if (searchFocused) searchField.setFocused(false);
                    this.setFocused(null);
                    focusedGridIndex = next;
                    int max = Math.max(0, totalGridHeight() - bodyH);
                    double target = com.aurora.client.ui.util.GridNav.revealItem(
                            next, cols, CARD_H, CARD_GAP, scroll.target(), max, bodyH, 8);
                    if (com.aurora.client.config.AuroraConfig.get().reducedMotion) scroll.set(target);
                    else if (target != scroll.target()) scroll.retarget(target, max);
                    return true;
                }
            }
            if (focusedGridIndex >= 0 && focusedGridIndex < filteredEntries.size() && this.getFocused() == null
                    && (key == InputConstants.KEY_RETURN || key == InputConstants.KEY_NUMPADENTER
                    || key == InputConstants.KEY_SPACE)) {
                openDetail(filteredEntries.get(focusedGridIndex));
                return true;
            }
        }
        return super.keyPressed(event);
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double horizontal, double vertical) {
        if (selected == null && mouseX >= bodyX && mouseX <= bodyX + bodyW && mouseY >= bodyY && mouseY <= bodyY + bodyH) {
            int max = Math.max(0, totalGridHeight() - bodyH);
            scroll.wheel(vertical, 30.0, max);
            return true;
        }
        return super.mouseScrolled(mouseX, mouseY, horizontal, vertical);
    }

    @Override
    public boolean mouseClicked(MouseButtonEvent event, boolean doubleClick) {
        if (deleteConfirm.isArmed() && (deleteBtn == null || !deleteBtn.isMouseOver(event.x(), event.y()))) {
            deleteConfirm.disarm();
            syncDeleteButton();
        }
        if (super.mouseClicked(event, doubleClick)) return true;

        if (selected == null) {
            focusedGridIndex = -1;
            if (event.button() == InputConstants.MOUSE_BUTTON_LEFT
                    && event.x() >= bodyX && event.x() < bodyX + bodyW
                    && event.y() >= bodyY && event.y() < bodyY + bodyH) {
                int cols = columns();
                int cw = cardWidth();
                int scrollOff = (int) Math.round(scroll.current());
                for (int i = 0; i < filteredEntries.size(); i++) {
                    int r = i / cols, c = i % cols;
                    int cx = bodyX + c * (cw + CARD_GAP);
                    int cy = bodyY + r * (CARD_H + CARD_GAP) - scrollOff;
                    if (event.x() >= cx && event.x() < cx + cw && event.y() >= cy && event.y() < cy + CARD_H) {
                        openDetail(filteredEntries.get(i));
                        return true;
                    }
                }
            }
        } else if (cropMode && event.button() == InputConstants.MOUSE_BUTTON_LEFT && previewW > 0 && previewH > 0) {
            if (event.x() >= previewX && event.x() <= previewX + previewW
                    && event.y() >= previewY && event.y() <= previewY + previewH) {
                cropX0 = (float) ((event.x() - previewX) / previewW);
                cropY0 = (float) ((event.y() - previewY) / previewH);
                cropX1 = cropX0;
                cropY1 = cropY0;
                draggingCrop = true;
                return true;
            }
        }
        return false;
    }

    @Override
    public boolean mouseDragged(MouseButtonEvent event, double dragX, double dragY) {
        if (draggingCrop && previewW > 0 && previewH > 0) {
            cropX1 = Math.max(0f, Math.min(1f, (float) ((event.x() - previewX) / previewW)));
            cropY1 = Math.max(0f, Math.min(1f, (float) ((event.y() - previewY) / previewH)));
            return true;
        }
        return super.mouseDragged(event, dragX, dragY);
    }

    @Override
    public boolean mouseReleased(MouseButtonEvent event) {
        if (draggingCrop) {
            draggingCrop = false;
            return true;
        }
        return super.mouseReleased(event);
    }

    @Override
    public void extractBackground(GuiGraphicsExtractor g, int mouseX, int mouseY, float delta) {
        if (GlassSurface.liveWorldBackdrop()) return;
        GlassSurface.renderMenuPanorama(this, g, delta);
    }

    @Override
    public void extractRenderState(GuiGraphicsExtractor ctx, int mouseX, int mouseY, float delta) {
        ScreenshotIO.pumpUploads();
        syncDeleteButton();

        float radius = AuroraTheme.RADIUS_LARGE;
        GlassSurface.beginGlassPass();
        GlassSurface.container(ctx, panelX, panelY, panelW, panelH, radius);
        GlassSurface.overlayDim(ctx, this.width, this.height);
        MaterialSurface.parent(ctx, panelX, panelY, panelW, panelH, radius, MaterialSurface.frameInset(radius));

        int onBg = MaterialSurface.color(ThemeToken.ON_BACKGROUND);
        int secondary = ThemeManager.color(ThemeToken.ON_BACKGROUND_SECONDARY);
        int muted = ThemeManager.color(ThemeToken.ON_BACKGROUND_MUTED);

        if (selected == null) {
            int titleX = panelX + UiDensity.TITLE_X;
            String title = AuroraFontRenderer.ellipsizeRole(this.font, "Screenshots (" + allEntries.size() + ")",
                    Math.max(40, headerRightLimit - titleX), AuroraFontRenderer.Role.TITLE);
            ctx.text(this.font, AuroraFontRenderer.role(title, AuroraFontRenderer.Role.TITLE),
                    titleX,
                    AuroraFontRenderer.roleTextY(this.font, panelY + UiDensity.HEADER_TOP, UiDensity.TOOL, AuroraFontRenderer.Role.TITLE),
                    onBg, false);
            renderGrid(ctx, mouseX, mouseY, onBg, muted);
        } else {
            String title = AuroraFontRenderer.ellipsizeRole(this.font, selected.displayName(),
                    Math.max(40, headerRightLimit - detailTitleX), AuroraFontRenderer.Role.TITLE);
            ctx.text(this.font, AuroraFontRenderer.role(title, AuroraFontRenderer.Role.TITLE),
                    detailTitleX,
                    AuroraFontRenderer.roleTextY(this.font, panelY + UiDensity.HEADER_TOP, UiDensity.TOOL, AuroraFontRenderer.Role.TITLE),
                    onBg, false);
            renderDetailPreview(ctx, secondary, muted);
        }

        super.extractRenderState(ctx, mouseX, mouseY, delta);

        if (selected != null && renameError != null && renameField != null) {
            FieldMessage.draw(ctx, this.font, renameError, renameField.getX(),
                    renameField.getY() + renameField.getHeight(), renameField.getWidth());
        }
        toast.render(ctx, this.font, this.width, this.height, Math.round(AuroraTheme.RADIUS_SMALL));
    }

    private void renderGrid(GuiGraphicsExtractor ctx, int mouseX, int mouseY, int onBg, int muted) {
        refreshFiltered();
        int maxScroll = Math.max(0, totalGridHeight() - bodyH);
        scroll.advance(maxScroll);
        int scrollOff = (int) Math.round(scroll.current());

        if (filteredEntries.isEmpty()) {
            com.aurora.client.ui.component.ListStateView.Spec spec = allEntries.isEmpty()
                    ? com.aurora.client.ui.component.ListStateView.empty(
                            IconCatalog.glyph("photo_library"),
                            "No screenshots yet",
                            "Press F2 in-game to capture one")
                    : com.aurora.client.ui.component.ListStateView.noResults(
                            "screenshots", searchField != null ? searchField.getValue() : "");
            com.aurora.client.ui.component.ListStateView.render(ctx, this.font, bodyX, bodyY, bodyW, bodyH, spec);
            return;
        }

        int cols = columns();
        int cw = cardWidth();
        int rowStride = CARD_H + CARD_GAP;
        int firstRow = Math.max(0, Math.ceilDiv(scrollOff - CARD_H, rowStride));
        int lastRow = (scrollOff + bodyH) / rowStride;
        int end = Math.min(filteredEntries.size(), (lastRow + 1) * cols);
        boolean gridFocused = this.getFocused() == null;
        float small = AuroraTheme.RADIUS_SMALL;
        ctx.enableScissor(bodyX, bodyY, bodyX + bodyW, bodyY + bodyH);
        for (int i = firstRow * cols; i < end; i++) {
            int r = i / cols, c = i % cols;
            int cx = bodyX + c * (cw + CARD_GAP);
            int cy = bodyY + r * rowStride - scrollOff;

            ScreenshotIndex.Entry entry = filteredEntries.get(i);
            boolean hot = mouseX >= cx && mouseX < cx + cw && mouseY >= cy && mouseY < cy + CARD_H
                    && mouseY >= bodyY && mouseY < bodyY + bodyH;
            MaterialSurface.selection(ctx, cx, cy, cw, CARD_H, small, false, hot ? 1f : 0f);
            if (gridFocused && i == focusedGridIndex) {
                RenderUtil.drawRoundedOutlineAA(ctx, cx, cy, cw, CARD_H, small, 1f,
                        ThemeManager.withAlpha(MaterialSurface.color(ThemeToken.ACCENT), 0x99));
            }

            int tx = cx + 4, ty = cy + 4, tw = cw - 8, th = CARD_THUMB_H - 6;
            ScreenshotIO.LoadedTexture thumb = ScreenshotIO.thumbnail(entry);
            if (thumb != null) {
                drawAspectTexture(ctx, thumb, tx, ty, tw, th);
            } else {
                RenderUtil.drawRoundedRectAA(ctx, tx, ty, tw, th, small, ThemeManager.color(ThemeToken.SURFACE_INSET));
                MaterialIconRenderer.drawIcon(ctx, this.font, IconCatalog.glyph("image"),
                        tx + tw / 2f, ty + th / 2f, 16f, muted);
            }

            String label = AuroraFontRenderer.ellipsize(this.font, entry.displayName(), cw - 12, 0);
            ctx.text(this.font, label, cx + 6, cy + CARD_THUMB_H + 2, onBg, false);
            String meta = ScreenshotIndex.formatSize(entry.sizeBytes());
            ctx.text(this.font, meta, cx + 6, cy + CARD_THUMB_H + 13, muted, false);
        }
        ctx.disableScissor();

        if (maxScroll > 0 && this.minecraft != null) {
            int sx = bodyX + bodyW + 3;
            double scale = this.minecraft.getWindow().getGuiScale();
            ScrollbarChrome.track(ctx, sx, bodyY, bodyH, ThemeToken.ON_OVERLAY);
            ScrollbarChrome.draw(ctx, sx, ScrollbarChrome.thumb(scroll, bodyY, bodyH, maxScroll, 24.0, scale),
                    false, ThemeToken.ON_OVERLAY);
        }
    }

    private void renderDetailPreview(GuiGraphicsExtractor ctx, int secondary, int muted) {
        float small = AuroraTheme.RADIUS_SMALL;
        RenderUtil.drawRoundedRectAA(ctx, bodyX, bodyY, bodyW, bodyH, small, ThemeManager.color(ThemeToken.SURFACE_INSET));

        ScreenshotIO.LoadedTexture tex = ScreenshotIO.preview(selected);
        boolean failed = tex == null && ScreenshotIO.previewFailed(selected);
        if (cropBtn != null) cropBtn.active = !savingCrop && (cropMode || tex != null);
        if (saveCropBtn != null) saveCropBtn.active = !savingCrop && tex != null;
        if (tex == null) {
            previewW = 0; previewH = 0;
            com.aurora.client.ui.component.ListStateView.render(ctx, this.font, bodyX, bodyY, bodyW, bodyH,
                    failed ? com.aurora.client.ui.component.ListStateView.error("Preview unavailable", null)
                            : com.aurora.client.ui.component.ListStateView.loading("preview"));
            return;
        }

        int pad = 6;
        int availW = Math.max(1, bodyW - pad * 2);
        int availH = Math.max(1, bodyH - pad * 2 - 14);
        double scale = Math.min((double) availW / tex.width(), (double) availH / tex.height());
        previewW = Math.max(1, (int) Math.round(tex.width() * scale));
        previewH = Math.max(1, (int) Math.round(tex.height() * scale));
        previewX = bodyX + (bodyW - previewW) / 2;
        previewY = bodyY + pad + (availH - previewH) / 2;

        ctx.blit(RenderPipelines.GUI_TEXTURED, tex.id(),
                previewX, previewY, 0f, 0f, previewW, previewH, previewW, previewH, previewW, previewH, -1);

        if (cropMode) {
            int cx0 = previewX + Math.round(Math.min(cropX0, cropX1) * previewW);
            int cy0 = previewY + Math.round(Math.min(cropY0, cropY1) * previewH);
            int cx1 = previewX + Math.round(Math.max(cropX0, cropX1) * previewW);
            int cy1 = previewY + Math.round(Math.max(cropY0, cropY1) * previewH);
            int dim = 0x88000000;
            ctx.fill(previewX, previewY, previewX + previewW, cy0, dim);
            ctx.fill(previewX, cy1, previewX + previewW, previewY + previewH, dim);
            ctx.fill(previewX, cy0, cx0, cy1, dim);
            ctx.fill(cx1, cy0, previewX + previewW, cy1, dim);
            int accent = ThemeManager.color(ThemeToken.ACCENT);
            ctx.fill(cx0, cy0, cx1, cy0 + 1, accent);
            ctx.fill(cx0, Math.max(cy0, cy1 - 1), cx1, cy1, accent);
            ctx.fill(cx0, cy0, cx0 + 1, cy1, accent);
            ctx.fill(Math.max(cx0, cx1 - 1), cy0, cx1, cy1, accent);
        }

        String info = tex.sourceWidth() + "×" + tex.sourceHeight() + "  •  "
                + ScreenshotIndex.formatSize(selected.sizeBytes())
                + (cropMode ? "  •  Drag on image to adjust crop" : "");
        AuroraFontRenderer.drawCentered(ctx, this.font, info,
                bodyX + bodyW / 2, bodyY + bodyH - 13, secondary);
    }

    private static void drawAspectTexture(GuiGraphicsExtractor ctx, ScreenshotIO.LoadedTexture tex,
                                          int boxX, int boxY, int boxW, int boxH) {
        double scale = Math.min((double) boxW / tex.width(), (double) boxH / tex.height());
        int dw = Math.max(1, (int) Math.round(tex.width() * scale));
        int dh = Math.max(1, (int) Math.round(tex.height() * scale));
        int dx = boxX + (boxW - dw) / 2;
        int dy = boxY + (boxH - dh) / 2;
        ctx.blit(RenderPipelines.GUI_TEXTURED, tex.id(),
                dx, dy, 0f, 0f, dw, dh, dw, dh, dw, dh, -1);
    }
}
