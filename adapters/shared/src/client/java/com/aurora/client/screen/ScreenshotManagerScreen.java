package com.aurora.client.screen;

import com.aurora.client.adapter.NativeGui;

import com.aurora.client.adapter.NativeUi;
import com.aurora.client.screenshot.ScreenshotIO;
import com.aurora.client.screenshot.ScreenshotIndex;
import com.aurora.client.screenshot.ScreenshotRedaction;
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
import com.aurora.client.util.SmoothScroll;
import com.mojang.blaze3d.platform.InputConstants;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import com.aurora.client.adapter.NativePipelines;
import net.minecraft.network.chat.Component;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;

/**
 * In-game Screenshot Manager: browse {@code screenshots/} with async-decoded
 * thumbnails, search, inspect full previews, rename, delete (with 3 s
 * press-again confirmation), copy image to system clipboard, and perform
 * non-destructive crop and redaction saves.
 */
public class ScreenshotManagerScreen extends NativeGui.ScreenBase implements ThemedScreen {
    @Override public boolean parentGlassOnly() { return true; }
    @Override public boolean splitInspector() { return true; }

    private static final int CARD_GAP = 8;
    private static final int CARD_MIN_W = 132;
    private static final int CARD_THUMB_H = 74;
    private static final int CARD_FOOTER_H = 26;
    private static final int CARD_H = CARD_THUMB_H + CARD_FOOTER_H;

    private final Screen parent;
    private final SmoothScroll scroll = new SmoothScroll(20.0).boundedMotion();
    private final Toast toast = new Toast();
    private final ArmedAction deleteConfirm = new ArmedAction();

    private Path screenshotsDir;
    private List<ScreenshotIndex.Entry> allEntries = List.of();
    private List<ScreenshotIndex.Entry> filteredEntries = List.of();
    private String query = "";
    private boolean needsScan = true;
    private long scanSequence;
    private long detailSession;
    private ScanSelection scanSelection;
    private record ScanSelection(Path path, long detailSession) {}
    /** Keyboard-focused grid card index (-1 = none). */
    private int focusedGridIndex = -1;
    private Path focusedGridPath;

    // Detail mode state (null = grid view)
    private ScreenshotIndex.Entry selected;
    private enum EditMode { NONE, CROP, REDACT }
    private EditMode editMode = EditMode.NONE;
    private Path savedCopy;
    private boolean redactedCopy;

    private boolean viewingCopy() { return selected != null && selected.path().equals(savedCopy); }
    private boolean draggingEdit;
    private boolean savingEdit;
    private float cropX0, cropY0, cropX1, cropY1;
    private int previewX, previewY, previewW, previewH;
    private int sourceW, sourceH;
    private final List<ScreenshotRedaction.Rect> masks = new ArrayList<>();
    private int activeMask = -1;
    private ScreenshotRedaction.Rect draftMask;
    private double dragStartX, dragStartY;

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
    private ButtonWidget redactBtn;
    private ButtonWidget addMaskBtn;
    private ButtonWidget saveEditBtn;
    private final java.util.Map<Long, String> sizeLabelCache = new java.util.HashMap<>();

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
    protected void rebuildWidgets() {
        var focused = getFocused();
        super.rebuildWidgets();
        if (focused instanceof EditBox box && children().contains(box)) setFocused(box);
    }

    @Override
    protected void init() {
        previewW = previewH = 0;
        draggingEdit = false;
        draftMask = null;
        var frame = com.aurora.client.ui.util.SplitLayout.resolve(width, height).frame();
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
        if (searchField == null) {
            searchField = new EditBox(this.font, bodyX, toolsY, bodyW, bh, Component.literal("Search screenshots"));
            searchField.setMaxLength(80);
            searchField.setHint(Component.literal("Search screenshots"));
            searchField.setResponder(q -> {
                if (query.equals(q)) return;
                query = q;
                focusedGridPath = null;
                scroll.set(0);
                refreshFiltered();
            });
        }
        searchField.setX(bodyX);
        searchField.setY(toolsY);
        searchField.setWidth(bodyW);
        this.addRenderableWidget(searchField);

        bodyY = toolsY + bh + 8;
        bodyH = Math.max(40, panelY + panelH - UiDensity.FRAME_EDGE - bodyY);
        restoreGridFocus();
        deleteBtn = null;
        cropBtn = null;
        redactBtn = null;
        addMaskBtn = null;
        saveEditBtn = null;
    }

    private void buildDetailWidgets(int headerBtnY, int bh, int doneX, int doneW) {
        int backW = Math.max(54, this.font.width("Back") + 22);
        detailTitleX = panelX + UiDensity.TITLE_X + backW + 8;
        headerRightLimit = doneX - 8;
        this.addRenderableWidget(ButtonWidget.semantic(panelX + UiDensity.TITLE_X, headerBtnY, backW, bh,
                Component.literal("Back"), "Returns to the screenshots grid.", this::leaveDetail)
                .glassBackground(true));
        this.addRenderableWidget(ButtonWidget.semantic(doneX, headerBtnY, doneW, bh,
                Component.literal("Done"), "Closes the screenshot manager.", () -> NativeUi.setScreen(this.minecraft, parent))
                .glassStyle(Button.GlassStyle.STAINED).primary(true));

        int actionY = panelY + panelH - UiDensity.FRAME_EDGE - bh;
        bodyY = panelY + UiDensity.HEADER + 8;
        deleteBtn = cropBtn = redactBtn = addMaskBtn = saveEditBtn = null;
        if (editMode != EditMode.REDACT) {
            if (editMode == EditMode.NONE) buildRenameField(bh);
            buildFileActions(actionY, bh);
        } else {
            buildRedactionActions(actionY, bh);
        }
        bodyH = Math.max(40, actionY - 8 - bodyY);
    }

    private void buildRenameField(int bh) {
        int renameY = panelY + UiDensity.HEADER + 4;
        int applyW = 64;
        int deleteW = Math.min(bodyW / 3, buttonWidth("Confirm delete"));
        int fieldW = Math.max(40, bodyW - applyW - deleteW - 12);
        if (renameField == null) {
            renameField = new EditBox(this.font, bodyX, renameY, fieldW, bh, Component.literal("Rename screenshot"));
            // Let the validator explain oversized input instead of silently committing a clipped name.
            renameField.setMaxLength(Math.max(256, selected.displayName().length()));
            renameField.setValue(selected.displayName());
            renameField.setResponder(v -> renameError = ScreenshotIndex.validateRename(v, dir(), selected.path()));
        }
        renameField.setX(bodyX);
        renameField.setY(renameY);
        renameField.setWidth(fieldW);
        this.addRenderableWidget(renameField);
        this.addRenderableWidget(ButtonWidget.semantic(bodyX + fieldW + 6, renameY, applyW, bh,
                Component.literal("Rename"), "Renames this screenshot file.", this::commitRename)
                .glassBackground(true));
        deleteBtn = addRenderableWidget(ButtonWidget.semantic(bodyX + bodyW - deleteW, renameY, deleteW, bh,
                Component.literal(deleteConfirm.isArmed() ? "Confirm delete" : "Delete"),
                "Permanently deletes this screenshot. Press again to confirm.", this::deleteSelected).destructive(true));
        deleteBtnArmed = deleteConfirm.isArmed();
        bodyY = renameY + bh + 12;
    }

    private void buildFileActions(int y, int height) {
        int gap = 6;
        if (editMode == EditMode.CROP) {
            int half = (bodyW - gap) / 2;
            cropBtn = addRenderableWidget(ButtonWidget.semantic(bodyX, y, half, height,
                    Component.literal("Cancel crop"), "Keep the original screenshot.", this::cancelEdit));
            buildSaveAction(bodyX + half + gap, y, half, height, "Save cropped copy",
                    "Save the selected region as a new PNG alongside the original.");
            return;
        }
        String copy = viewingCopy() ? redactedCopy ? "Copy redacted" : "Copy cropped" : "Copy";
        int[] widths = UiDensity.fitRowWidths(bodyW, gap, buttonWidth(copy), buttonWidth("Crop"),
                buttonWidth("Redact"), buttonWidth("Open"), buttonWidth("Folder"));
        int x = bodyX;
        addRenderableWidget(ButtonWidget.semantic(x, y, widths[0], height, Component.literal(copy),
                "Copy " + selected.fileName() + " to the clipboard.", this::copySelected)
                .glassStyle(Button.GlassStyle.STAINED).primary(true));
        x += widths[0] + gap;
        cropBtn = addRenderableWidget(ButtonWidget.semantic(x, y, widths[1], height, Component.literal("Crop"),
                "Select a region to save as a cropped copy.", () -> enterEdit(EditMode.CROP)));
        cropBtn.active = false;
        x += widths[1] + gap;
        redactBtn = addRenderableWidget(ButtonWidget.semantic(x, y, widths[2], height, Component.literal("Redact"),
                "Cover private details with opaque masks and save a copy.", () -> enterEdit(EditMode.REDACT)));
        redactBtn.active = false;
        x += widths[2] + gap;
        addRenderableWidget(ButtonWidget.semantic(x, y, widths[3], height, Component.literal("Open"),
                "Open this screenshot in your image viewer.", () -> { if (selected != null) NativeUi.openPath(selected.path()); }));
        x += widths[3] + gap;
        addRenderableWidget(ButtonWidget.semantic(x, y, widths[4], height, Component.literal("Folder"),
                "Open the screenshots folder.", this::openScreenshotsFolder));
    }

    private void buildRedactionActions(int y, int height) {
        int gap = 6;
        int[] widths = UiDensity.fitRowWidths(bodyW, gap, buttonWidth("Cancel redaction"),
                buttonWidth("Add mask"), buttonWidth("Save redacted copy"));
        this.addRenderableWidget(ButtonWidget.semantic(bodyX, y, widths[0], height,
                Component.literal("Cancel redaction"), "Returns to the screenshot preview.", this::cancelEdit)
                .glassBackground(true));
        int x = bodyX + widths[0] + gap;
        addMaskBtn = this.addRenderableWidget(ButtonWidget.semantic(x, y, widths[1], height,
                Component.literal("Add mask"), "Adds a mask at the center. Page Up and Page Down select masks.",
                this::addCenteredMask).glassBackground(true));
        buildSaveAction(x + widths[1] + gap, y, widths[2], height, "Save redacted copy",
                "Saves a new PNG with the opaque masks applied.");
    }

    private void buildSaveAction(int x, int y, int width, int height, String label, String description) {
        saveEditBtn = this.addRenderableWidget(ButtonWidget.semantic(x, y, width, height,
                Component.literal(savingEdit ? "Saving..." : label), description,
                this::saveEdit).glassStyle(Button.GlassStyle.STAINED).primary(true));
        saveEditBtn.active = false;
    }

    private int buttonWidth(String label) { return Math.max(44, this.font.width(label) + 22); }

    private void rescanAsync(Path selectAfter) {
        Path folder = dir();
        long sequence = ++scanSequence;
        if (selectAfter != null) scanSelection = new ScanSelection(selectAfter, detailSession);
        CompletableFuture.supplyAsync(() -> ScreenshotIndex.scan(folder)).thenAccept(list -> {
            if (this.minecraft == null) return;
            this.minecraft.execute(() -> {
                if (sequence != scanSequence) return;
                allEntries = list;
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
        filteredEntries = ScreenshotIndex.filter(allEntries, query);
        if (selected == null) restoreGridFocus();
    }

    private void restoreGridFocus() {
        focusedGridIndex = ScreenshotIndex.indexOf(filteredEntries, focusedGridPath);
        if (focusedGridIndex >= 0) revealGridFocus(false);
    }

    private void revealGridFocus(boolean animate) {
        int max = Math.max(0, totalGridHeight() - bodyH);
        double target = com.aurora.client.ui.util.GridNav.revealItem(
                focusedGridIndex, columns(), CARD_H, CARD_GAP, scroll.target(), max, bodyH, 8);
        if (!animate || com.aurora.client.config.AuroraConfig.get().reducedMotion) {
            scroll.set(target);
        } else if (target != scroll.target()) {
            scroll.retarget(target, max);
        }
    }

    private void openDetail(ScreenshotIndex.Entry entry) {
        scroll.set(scroll.current());
        ScreenshotIO.invalidateDecodes();
        detailSession++;
        if (entry != null) focusedGridPath = entry.path();
        selected = entry;
        renameField = null;
        clearEdit();
        previewW = previewH = 0;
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
        if (selected == null || renameField == null || editMode != EditMode.NONE) return;
        String raw = renameField.getValue();
        if (raw.equals(selected.displayName())) {
            this.setFocused(null);
            return;
        }
        String problem = ScreenshotIndex.validateRename(raw, dir(), selected.path());
        if (problem != null) {
            renameError = problem;
            return;
        }
        try {
            Path renamed = ScreenshotIndex.rename(selected.path(), raw);
            if (viewingCopy()) savedCopy = renamed;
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
        if (selected == null || editMode != EditMode.NONE) return;
        ScreenshotIO.copyImageToClipboardAsync(selected.path()).thenAccept(msg -> {
            if (this.minecraft != null) this.minecraft.execute(() -> toast.flash(msg, 1800L));
        });
    }

    private void enterEdit(EditMode mode) {
        if (editMode != EditMode.NONE || previewW <= 0 || previewH <= 0) return;
        ++detailSession;
        deleteConfirm.disarm();
        editMode = mode;
        if (mode == EditMode.CROP) {
            cropX0 = 0.15f; cropY0 = 0.15f;
            cropX1 = 0.85f; cropY1 = 0.85f;
        }
        rebuildWidgets();
    }

    private void cancelEdit() {
        if (savingEdit) return;
        ++detailSession;
        clearEdit();
        rebuildWidgets();
    }

    private void clearEdit() {
        editMode = EditMode.NONE;
        draggingEdit = savingEdit = false;
        draftMask = null;
        masks.clear();
        activeMask = -1;
    }

    private void addCenteredMask() {
        if (savingEdit || draggingEdit || previewW <= 0 || previewH <= 0) return;
        activeMask = masks.size();
        masks.add(ScreenshotRedaction.fromDrag(sourceW * 0.4, sourceH * 0.4,
                sourceW * 0.6, sourceH * 0.6, sourceW, sourceH));
        this.setFocused(null);
    }

    private void saveEdit() {
        if (selected == null || editMode == EditMode.NONE || savingEdit || draggingEdit
                || previewW <= 0 || previewH <= 0) return;
        boolean redact = editMode == EditMode.REDACT;
        if (redact && masks.isEmpty()) return;

        long session = detailSession;
        savingEdit = true;
        saveEditBtn.active = false;
        saveEditBtn.setMessage(Component.literal("Saving..."));
        var export = redact
                ? ScreenshotIO.redactAsync(selected, sourceW, sourceH, masks)
                : ScreenshotIO.cropAsync(selected.path(), cropX0, cropY0, cropX1, cropY1);
        export.whenComplete((out, err) -> {
            if (this.minecraft == null) return;
            this.minecraft.execute(() -> {
                if (session != detailSession) {
                    if (err == null && !needsScan) rescanAsync(null);
                    return;
                }
                if (err != null) {
                    savingEdit = false;
                    Throwable cause = err instanceof java.util.concurrent.CompletionException ce && ce.getCause() != null
                            ? ce.getCause() : err;
                    toast.flash((redact ? "Redaction failed: " : "Crop failed: ") + cause.getMessage(), 2200L);
                    saveEditBtn.setMessage(Component.literal(redact ? "Save redacted copy" : "Save cropped copy"));
                } else {
                    // Drop all actions bound to the original before the edited copy is indexed.
                    savedCopy = out;
                    redactedCopy = redact;
                    openDetail(null);
                    toast.flash("Saved " + out.getFileName(), 2000L);
                    rescanAsync(out);
                }
            });
        });
    }

    private void deleteSelected() {
        if (selected == null || editMode != EditMode.NONE) return;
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
        } else toast.flash("Delete permanently? Press Confirm delete.", 2200L);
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
        clearEdit();
        needsScan = true;
        ScreenshotIO.retireAll();
    }

    @Override
    public boolean keyPressed(KeyEvent event) {
        int key = event.key();
        if (renameField != null && getFocused() == renameField) {
            if (key == InputConstants.KEY_RETURN || key == InputConstants.KEY_NUMPADENTER) {
                commitRename();
                return true;
            }
            if (key == InputConstants.KEY_ESCAPE) {
                this.setFocused(null);
                return true;
            }
        }
        if (deleteConfirm.isArmed() && key == InputConstants.KEY_ESCAPE) {
            deleteConfirm.disarm();
            syncDeleteButton();
            return true;
        }
        if (editMode != EditMode.NONE && key == InputConstants.KEY_ESCAPE) {
            cancelEdit();
            return true;
        }
        if (handleMaskKey(event)) return true;
        // Grid view shortcuts, Escape unwinding (clear search first), and arrow navigation.
        if (selected == null) {
            if (key == InputConstants.KEY_F && event.hasControlDown() && searchField != null) {
                this.setFocused(searchField);
                searchField.moveCursorToEnd(false);
                searchField.setHighlightPos(0);
                focusedGridPath = null;
                focusedGridIndex = -1;
                return true;
            }
            if (key == InputConstants.KEY_ESCAPE && searchField != null && !searchField.getValue().isEmpty()) {
                searchField.setValue("");
                this.setFocused(null);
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
                    this.setFocused(null);
                    focusedGridIndex = next;
                    focusedGridPath = filteredEntries.get(next).path();
                    revealGridFocus(true);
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

    private boolean handleMaskKey(KeyEvent event) {
        if (editMode != EditMode.REDACT || savingEdit || draggingEdit || masks.isEmpty()) return false;
        int key = event.key();
        if (key == InputConstants.KEY_PAGEUP || key == InputConstants.KEY_PAGEDOWN) {
            int direction = key == InputConstants.KEY_PAGEUP ? -1 : 1;
            activeMask = activeMask < 0 ? 0 : Math.floorMod(activeMask + direction, masks.size());
            this.setFocused(null);
            return true;
        }
        if (activeMask < 0 || this.getFocused() != null) return false;
        if (key == InputConstants.KEY_BACKSPACE || key == InputConstants.KEY_DELETE) {
            masks.remove(activeMask);
            activeMask = Math.min(activeMask, masks.size() - 1);
            return true;
        }
        int dx = key == InputConstants.KEY_LEFT ? -1 : key == InputConstants.KEY_RIGHT ? 1 : 0;
        int dy = key == InputConstants.KEY_UP ? -1 : key == InputConstants.KEY_DOWN ? 1 : 0;
        if (dx == 0 && dy == 0) return false;
        masks.set(activeMask, masks.get(activeMask).adjust(dx, dy, event.hasShiftDown(), sourceW, sourceH));
        return true;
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
        if (super.mouseClicked(event, doubleClick)) {
            // Vanilla focuses the clicked button after its callback, even if it rebuilt the screen.
            if (getFocused() != null && !children().contains(getFocused())) setFocused(null);
            return true;
        }

        if (selected == null) {
            focusedGridPath = null;
            focusedGridIndex = -1;
            if (event.button() == InputConstants.MOUSE_BUTTON_LEFT
                    && event.x() >= bodyX && event.x() < bodyX + bodyW
                    && event.y() >= bodyY && event.y() < bodyY + bodyH) {
                int i = com.aurora.client.ui.util.GridNav.itemAt(event.x() - bodyX,
                        event.y() - bodyY + Math.round(scroll.current()), filteredEntries.size(),
                        columns(), cardWidth(), CARD_H, CARD_GAP);
                if (i >= 0) {
                    openDetail(filteredEntries.get(i));
                    return true;
                }
            }
        } else if (editMode != EditMode.NONE && !savingEdit && event.button() == InputConstants.MOUSE_BUTTON_LEFT
                && previewW > 0 && previewH > 0
                && event.x() >= previewX && event.x() <= previewX + previewW
                && event.y() >= previewY && event.y() <= previewY + previewH) {
            this.setFocused(null);
            dragStartX = imageX(event.x());
            dragStartY = imageY(event.y());
            if (editMode == EditMode.CROP) {
                cropX0 = cropX1 = (float) (dragStartX / sourceW);
                cropY0 = cropY1 = (float) (dragStartY / sourceH);
            }
            draggingEdit = true;
            return true;
        }
        return false;
    }

    private double imageX(double x) { return (x - previewX) * sourceW / previewW; }
    private double imageY(double y) { return (y - previewY) * sourceH / previewH; }

    private void updateDrag(MouseButtonEvent event) {
        double x = imageX(event.x());
        double y = imageY(event.y());
        if (editMode == EditMode.CROP) {
            cropX1 = Math.clamp((float) (x / sourceW), 0f, 1f);
            cropY1 = Math.clamp((float) (y / sourceH), 0f, 1f);
        } else if (draftMask != null || Math.abs(x - dragStartX) >= sourceW / (double) previewW
                || Math.abs(y - dragStartY) >= sourceH / (double) previewH) {
            draftMask = ScreenshotRedaction.fromDrag(dragStartX, dragStartY, x, y, sourceW, sourceH);
        }
    }

    @Override
    public boolean mouseDragged(MouseButtonEvent event, double dragX, double dragY) {
        if (draggingEdit && previewW > 0 && previewH > 0) {
            updateDrag(event);
            return true;
        }
        return super.mouseDragged(event, dragX, dragY);
    }

    @Override
    public boolean mouseReleased(MouseButtonEvent event) {
        if (draggingEdit && event.button() == InputConstants.MOUSE_BUTTON_LEFT) {
            draggingEdit = false;
            if (previewW > 0 && previewH > 0) updateDrag(event);
            if (editMode == EditMode.REDACT) {
                if (draftMask == null) {
                    activeMask = -1;
                    for (int i = masks.size() - 1; i >= 0; i--) {
                        if (!masks.get(i).contains(dragStartX, dragStartY)) continue;
                        activeMask = i;
                        break;
                    }
                } else if (!draftMask.empty()) {
                    activeMask = masks.size();
                    masks.add(draftMask);
                }
                draftMask = null;
            }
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
        syncDeleteButton();

        float radius = MaterialSurface.WINDOW_RADIUS;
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
            String prefix = viewingCopy() ? (redactedCopy ? "Redacted copy · " : "Cropped copy · ") : "";
            String title = AuroraFontRenderer.ellipsizeRole(this.font, prefix + selected.displayName(),
                    Math.max(40, headerRightLimit - detailTitleX), AuroraFontRenderer.Role.TITLE);
            ctx.text(this.font, AuroraFontRenderer.role(title, AuroraFontRenderer.Role.TITLE),
                    detailTitleX,
                    AuroraFontRenderer.roleTextY(this.font, panelY + UiDensity.HEADER_TOP, UiDensity.TOOL, AuroraFontRenderer.Role.TITLE),
                    viewingCopy() ? ThemeManager.color(ThemeToken.ACCENT) : onBg, false);
            renderDetailPreview(ctx, secondary, muted);
        }

        super.extractRenderState(ctx, mouseX, mouseY, delta);

        if (editMode == EditMode.NONE && renameError != null && renameField != null) {
            FieldMessage.draw(ctx, this.font, renameError, renameField.getX(),
                    renameField.getY() + renameField.getHeight(), renameField.getWidth());
        }
        ScreenshotIO.pumpUploads(); // Only upload images requested by this frame.
        toast.render(ctx, this.font, this.width, this.height, Math.round(MaterialSurface.FIELD_RADIUS));
    }

    private void renderGrid(GuiGraphicsExtractor ctx, int mouseX, int mouseY, int onBg, int muted) {
        int maxScroll = Math.max(0, totalGridHeight() - bodyH);
        scroll.reducedMotion(com.aurora.client.config.AuroraConfig.get().reducedMotion).advance(maxScroll);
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
        float small = MaterialSurface.fieldRadius();
        com.aurora.client.ui.util.MenuScaleContext.enableScissor(ctx, bodyX, bodyY, bodyX + bodyW, bodyY + bodyH);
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
            // The file size is a caption (§4.1) under the name.
            String meta = sizeLabelCache.computeIfAbsent(entry.sizeBytes(), ScreenshotIndex::formatSize);
            ctx.text(this.font, AuroraFontRenderer.caption(meta), cx + 6,
                    AuroraFontRenderer.captionY(this.font, cy + CARD_THUMB_H + 13, -1), muted, false);
        }
        ctx.disableScissor();

        if (maxScroll > 0 && this.minecraft != null) {
            int sx = bodyX + bodyW + 3;
            double scale = com.aurora.client.ui.util.MenuScaleContext.activeScale();
            ScrollbarChrome.track(ctx, sx, bodyY, bodyH, ThemeToken.ON_OVERLAY);
            ScrollbarChrome.draw(ctx, sx, ScrollbarChrome.thumb(scroll, bodyY, bodyH, maxScroll, 24.0, scale),
                    false, ThemeToken.ON_OVERLAY);
        }
    }

    private void renderDetailPreview(GuiGraphicsExtractor ctx, int secondary, int muted) {
        float small = MaterialSurface.fieldRadius();
        RenderUtil.drawRoundedRectAA(ctx, bodyX, bodyY, bodyW, bodyH, small, ThemeManager.color(ThemeToken.SURFACE_INSET));

        ScreenshotIO.LoadedTexture tex = ScreenshotIO.preview(selected);
        boolean failed = tex == null && ScreenshotIO.previewFailed(selected);
        if (cropBtn != null) cropBtn.active = !savingEdit && (editMode == EditMode.CROP || tex != null);
        if (redactBtn != null) redactBtn.active = tex != null;
        if (addMaskBtn != null) addMaskBtn.active = !savingEdit && !draggingEdit && tex != null;
        if (saveEditBtn != null) {
            saveEditBtn.active = !savingEdit && !draggingEdit && tex != null
                    && (editMode != EditMode.REDACT || !masks.isEmpty());
        }
        if (tex == null) {
            previewW = 0; previewH = 0;
            com.aurora.client.ui.component.ListStateView.render(ctx, this.font, bodyX, bodyY, bodyW, bodyH,
                    failed ? com.aurora.client.ui.component.ListStateView.error("Preview unavailable", null)
                            : com.aurora.client.ui.component.ListStateView.loading("preview"));
            return;
        }

        int pad = 6;
        sourceW = tex.sourceWidth();
        sourceH = tex.sourceHeight();
        int infoH = editMode == EditMode.NONE ? 14 : 26;
        int availW = Math.max(1, bodyW - pad * 2);
        int availH = Math.max(1, bodyH - pad * 2 - infoH);
        double scale = Math.min((double) availW / tex.width(), (double) availH / tex.height());
        previewW = Math.max(1, (int) Math.round(tex.width() * scale));
        previewH = Math.max(1, (int) Math.round(tex.height() * scale));
        previewX = bodyX + (bodyW - previewW) / 2;
        previewY = bodyY + pad + (availH - previewH) / 2;

        ctx.blit(NativePipelines.GUI_TEXTURED, tex.id(),
                previewX, previewY, 0f, 0f, previewW, previewH, previewW, previewH, previewW, previewH, -1);

        if (editMode == EditMode.CROP) {
            var bounds = ScreenshotIndex.computeCropRect(sourceW, sourceH, cropX0, cropY0, cropX1, cropY1);
            boolean valid = bounds.width() >= 4 && bounds.height() >= 4;
            saveEditBtn.active &= valid;
            drawPreviewCaption(ctx, "X " + bounds.x() + " · Y " + bounds.y() + " · "
                    + bounds.width() + "×" + bounds.height() + " px" + (valid ? "" : " · Minimum 4×4"),
                    bodyY + bodyH - 25, secondary);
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
        } else if (editMode == EditMode.REDACT) {
            for (int i = 0; i < masks.size(); i++) {
                if (i != activeMask) drawMask(ctx, masks.get(i), false, i + 1);
            }
            if (activeMask >= 0) drawMask(ctx, masks.get(activeMask), true, activeMask + 1);
            if (draftMask != null) drawMask(ctx, draftMask, true, masks.size() + 1);
        }

        String info = tex.sourceWidth() + "×" + tex.sourceHeight() + "  •  "
                + ScreenshotIndex.formatSize(selected.sizeBytes())
                + (editMode == EditMode.CROP ? "  •  Drag on image to adjust crop" : "");
        if (editMode == EditMode.REDACT) {
            String hint = masks.isEmpty() ? "Drag on the image to cover sensitive details"
                    : "Click a mask to select it. Arrows move, Shift + arrows resize, Delete removes.";
            drawPreviewCaption(ctx, hint, bodyY + bodyH - 24, secondary);
            info = masks.isEmpty() ? "Opaque masks · Original kept"
                    : (activeMask < 0 ? masks.size() + " opaque masks"
                            : "Opaque mask " + (activeMask + 1) + " of " + masks.size()) + " · Page Up / Down to select";
        }
        drawPreviewCaption(ctx, info, bodyY + bodyH - 13, secondary);
    }

    private void drawPreviewCaption(GuiGraphicsExtractor ctx, String text, int y, int color) {
        String fitted = AuroraFontRenderer.ellipsizeCaption(this.font, text, Math.max(0, bodyW - 12));
        AuroraFontRenderer.drawCentered(ctx, this.font, AuroraFontRenderer.caption(fitted), bodyX + bodyW / 2,
                AuroraFontRenderer.captionY(this.font, y, 0), color);
    }

    private void drawMask(GuiGraphicsExtractor ctx, ScreenshotRedaction.Rect mask, boolean active, int number) {
        if (mask.empty()) return;
        int left = previewX + (int) ((double) mask.left() * previewW / sourceW);
        int top = previewY + (int) ((double) mask.top() * previewH / sourceH);
        int right = previewX + (int) Math.ceil((double) mask.right() * previewW / sourceW);
        int bottom = previewY + (int) Math.ceil((double) mask.bottom() * previewH / sourceH);
        ctx.fill(left, top, right, bottom, ScreenshotRedaction.MASK_ARGB);
        String label = Integer.toString(number);
        if (right - left >= font.width(label) + 6 && bottom - top >= font.lineHeight + 5)
            ctx.text(font, label, left + 3, top + 3, 0xffffffff, false);
        if (!active) return;
        int accent = MaterialSurface.color(ThemeToken.ACCENT);
        ctx.fill(left, top, right, top + 1, accent);
        ctx.fill(left, bottom - 1, right, bottom, accent);
        ctx.fill(left, top, left + 1, bottom, accent);
        ctx.fill(right - 1, top, right, bottom, accent);
    }

    private static void drawAspectTexture(GuiGraphicsExtractor ctx, ScreenshotIO.LoadedTexture tex,
                                          int boxX, int boxY, int boxW, int boxH) {
        double scale = Math.min((double) boxW / tex.width(), (double) boxH / tex.height());
        int dw = Math.max(1, (int) Math.round(tex.width() * scale));
        int dh = Math.max(1, (int) Math.round(tex.height() * scale));
        int dx = boxX + (boxW - dw) / 2;
        int dy = boxY + (boxH - dh) / 2;
        ctx.blit(NativePipelines.GUI_TEXTURED, tex.id(),
                dx, dy, 0f, 0f, dw, dh, dw, dh, dw, dh, -1);
    }
}
