package com.aurora.client.screen;

import com.aurora.client.adapter.NativeGui;
import com.aurora.client.adapter.NativeUi;

import com.aurora.client.config.AuroraConfig;
import com.aurora.client.config.AuroraConfig.Waypoint;
import com.aurora.client.feature.impl.WaypointFeature;
import com.aurora.client.theme.ThemeManager;
import com.aurora.client.theme.ThemeToken;
import com.aurora.client.ui.component.Button;
import com.aurora.client.ui.component.ButtonWidget;
import com.aurora.client.ui.component.MaterialSurface;
import com.aurora.client.ui.component.ThemedScreen;
import com.aurora.client.ui.component.ToggleSwitch;
import com.aurora.client.ui.util.UiDensity;
import com.aurora.client.util.HexText;
import com.aurora.client.worldmap.WaypointForm;
import com.aurora.client.worldmap.WaypointQuery;
import com.aurora.client.worldmap.WaypointStore;
import com.aurora.client.ui.util.AuroraFontRenderer;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.components.events.GuiEventListener;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.network.chat.Component;
import com.mojang.blaze3d.platform.InputConstants;

/** One transactional editor for manager and world map. Cancel never mutates a waypoint. */
public final class WaypointEditScreen extends NativeGui.ScreenBase implements ThemedScreen {
    /** The window owns the one backdrop capture; child buttons/rows use cached faces
     *  (a per-button blur tinted each control by whatever sat behind it). */
    @Override public boolean parentGlassOnly() { return true; }
    private final Screen parent;
    private final Waypoint original;
    private final Waypoint draft;
    private final boolean creating;
    private final String scope;
    private static final int X = 1, Y = 2, Z = 3, DIMENSION = 4, GROUP = 5, DESCRIPTION = 6, COLOR = 7;
    private static final String[] AXES = {"X", "Y", "Z"};
    private final EditBox[] fields = new EditBox[8];
    private boolean distributingCoordinates;
    private int lastTextField;

    public boolean isColorField(EditBox field) { return fields[COLOR] == field; }
    public int previewColor() { return draft.color | 0xff000000; }
    private final String[] labels = {"Name", "Coordinates", "Dimension ID", "Folder", "Description", "Color (ARGB)"};
    private String error = "";
    /** Whether {@link #error} names a field problem (cleared live) rather than a save-time condition. */
    private boolean errorFromFields;
    private int left, top, panelWidth;
    private ButtonWidget visible, marker, style, navigate, showFolder;
    private String revealOnSave;
    private boolean tracked;
    private final ToggleSwitch visibilitySwitch;
    private int noticeTop;

    public WaypointEditScreen(Screen parent, Waypoint waypoint, boolean creating) {
        super(Component.literal(creating ? "New Waypoint" : "Edit Waypoint"));
        this.parent = parent; this.original = waypoint; this.creating = creating;
        this.draft = new com.google.gson.Gson().fromJson(new com.google.gson.Gson().toJson(waypoint), Waypoint.class);
        scope = WaypointFeature.scopeKey();
        visibilitySwitch = new ToggleSwitch(() -> draft.visible, ignored -> {}).capsule();
    }

    /** Field rows: label column, field height and pitch inside the uniform window. */
    private static final int LABEL_W = 112, FIELD_H = UiDensity.FIELD_H, PITCH = 22, CAPTION = 14;
    private int frameHeight;
    private int fieldH = FIELD_H, pitch = PITCH, captionH = CAPTION, fieldsTopY, labelCol;

    private int fieldY(int i) {
        return fieldsTopY + i * pitch + (i >= 5 ? pitch + captionH : 0);
    }

    @Override public void setFocused(GuiEventListener listener) {
        super.setFocused(listener);
        // Vanilla clears focus before rebuilding the screen on resize.
        if (listener instanceof EditBox) {
            for (int i = 0; i < fields.length; i++) if (fields[i] == listener) lastTextField = i;
        }
    }

    @Override protected void init() {
        var frame = UiDensity.window(width, height);
        panelWidth = frame.width(); left = frame.x(); top = frame.y(); frameHeight = frame.height();
        int edge = UiDensity.TITLE_X;
        boolean tightY = frameHeight < 290;
        int bh = tightY ? 18 : UiDensity.HEADER_BUTTON_H;
        int by = top + frameHeight - (tightY ? 8 : edge) - bh;
        fieldH = tightY ? 15 : FIELD_H;
        captionH = tightY ? 13 : 18;
        fieldsTopY = top + (tightY ? 32 : UiDensity.HEADER + 4);
        pitch = Math.clamp((by - fieldsTopY - captionH - 16) / 8, fieldH + 1, PITCH);
        labelCol = Math.min(LABEL_W, Math.max(76, (panelWidth - 2 * edge) / 3));

        int fieldX = left + edge + labelCol;
        int fieldW = panelWidth - 2 * edge - labelCol;
        String[] values = {draft.name, Integer.toString(draft.x), Integer.toString(draft.y), Integer.toString(draft.z),
                draft.dimension, draft.group, draft.description, String.format("%08X", draft.color)};
        for (int i = 0; i < fields.length; i++) {
            boolean axis = i >= X && i <= Z;
            int row = axis ? 1 : i > Z ? i - 2 : i;
            int start = axis ? fieldX + (i - X) * (fieldW + 6) / 3 + 12 : fieldX;
            int end = axis ? fieldX + (i - X + 1) * (fieldW + 6) / 3 - 6 : fieldX + fieldW;
            if (i == GROUP) end -= fieldH + 4;
            if (i == COLOR) end -= Math.min(144, fieldW / 2) + 4;
            if (fields[i] == null) {
                String text = values[i] == null ? "" : values[i];
                String label = axis ? AXES[i - X] : labels[row];
                var field = new EditBox(font, start, fieldY(row), end - start, fieldH, Component.literal(label));
                fields[i] = field;
                field.setMaxLength(Math.max(text.length(), i == DESCRIPTION ? 256 : WaypointForm.NAME_LIMIT));
                field.setValue(text);
                if (axis) field.setResponder(this::coordinatesChanged);
                if (i == DIMENSION) field.setResponder(value -> refreshFieldError());
                if (i == GROUP) field.setResponder(value -> { revealOnSave = null; refreshNavigation(); });
                if (i == COLOR) field.setResponder(value -> {
                    Integer argb = HexText.parseArgb(value);
                    if (argb != null) draft.color = argb;
                    refreshFieldError();
                });
            } else {
                // Keep unfinished input, selection and undo across resizes.
                fields[i].setX(start);
                fields[i].setY(fieldY(row));
                fields[i].setWidth(end - start);
                fields[i].setHeight(fieldH);
            }
            addRenderableWidget(fields[i]);
        }
        addRenderableWidget(ButtonWidget.semantic(fieldX + fieldW - fieldH, fieldY(3), fieldH, fieldH,
                Component.literal("Choose folder"), "Choose an existing folder or type a new name.", () ->
                        NativeUi.setScreen(minecraft, new WaypointFolderScreen(this, true, fields[GROUP]::setValue)))
                .iconOnly(IconCatalog.glyph("folder_open")));
        int paintW = Math.min(144, fieldW / 2);
        addRenderableWidget(ButtonWidget.semantic(fieldX + fieldW - paintW, fieldY(5), paintW, fieldH,
                Component.literal("Paint blocks (" + draft.blockCount() + ")"),
                "Draw or erase blocks on a floor or wall.", () ->
                        NativeUi.setScreen(minecraft, new WaypointPaintScreen(this, draft))));
        int contentW = panelWidth - 2 * edge;
        WaypointFeature feature = WaypointFeature.get();
        tracked = feature != null && original.id.equals(feature.navigationId());
        int optionsY = fieldY(5) + pitch;
        int gap = 4;
        int optionW = (contentW - 2 * gap - fieldH) / 2;
        int bw = Math.min((contentW - 2 * gap) / 3, Math.max(62, (contentW - 2 * gap - 132) / 2));
        int navOffset = bw + gap;
        visible = addRenderableWidget(ButtonWidget.semantic(left + edge, fieldY(4) + pitch, optionW, fieldH,
                Component.literal("Visible"), "Shows this waypoint on maps and in-world.",
                () -> { draft.visible = !draft.visible; refreshNavigation(); })
                .theming(Button.Theming.GHOST).trailingSlot(UiDensity.TOGGLE_W + 6));
        showFolder = addRenderableWidget(ButtonWidget.semantic(left + edge + optionW + gap, fieldY(4) + pitch,
                contentW - optionW - gap, fieldH, Component.literal("Show folder on all maps"),
                "When saved, show this folder across worlds. Press again to undo.", () -> {
                    revealOnSave = revealOnSave == null ? folderName() : null;
                    refreshNavigation();
                }));
        int markerX = left + edge;
        marker = addRenderableWidget(ButtonWidget.semantic(markerX, optionsY, optionW, fieldH,
                Component.literal("Edit label"), "Customize the floating label and map symbol.", () ->
                        NativeUi.setScreen(minecraft, new WaypointLabelScreen(this, draft, fields[0].getValue())))
                .trailingSlot(14));
        addRenderableWidget(ButtonWidget.semantic(markerX + optionW + gap, optionsY, fieldH, fieldH,
                Component.literal("Cycle shapes"), "Return to basic shapes and cycle through them.", () -> {
                    if (draft.icon != null && !draft.icon.isEmpty()) draft.icon = "";
                    else {
                        var all = AuroraConfig.WaypointMarker.values();
                        draft.marker = all[(draft.marker.ordinal() + 1) % all.length];
                    }
                }).iconOnly(IconCatalog.glyph("sync")));
        int styleX = markerX + optionW + fieldH + 2 * gap;
        style = addRenderableWidget(ButtonWidget.semantic(styleX, optionsY, left + edge + contentW - styleX, fieldH,
                Component.literal(styleLabel()), "Cycle this waypoint's display. Default follows Display Style.", () -> {
                    var modes = AuroraConfig.WaypointDisplay.values();
                    int next = draft.display == null ? 0 : draft.display.ordinal() + 1;
                    draft.display = next == modes.length ? null : modes[next];
                    style.setMessage(Component.literal(styleLabel()));
                }));
        addRenderableWidget(ButtonWidget.semantic(left + edge, by, bw, bh,
                Component.literal("Save"), "Save without changing your destination.", () -> save(false))
                .glassStyle(Button.GlassStyle.STAINED).primary(true));
        String navLabel = tracked ? "Save & Stop" : "Save & Navigate";
        navigate = addRenderableWidget(ButtonWidget.semantic(left + edge + navOffset, by,
                contentW - 2 * navOffset, bh, Component.literal(navLabel),
                tracked ? "Save changes and stop navigation." : "Save changes and set this waypoint as your destination.",
                () -> save(true)));
        addRenderableWidget(ButtonWidget.semantic(left + panelWidth - edge - bw, by, bw, bh,
                Component.literal("Cancel"), "Discards this edit.", this::onClose));
        noticeTop = optionsY + fieldH;
        refreshNavigation();
        setInitialFocus(fields[lastTextField]);
    }

    private String folderName() { return fields[GROUP].getValue().trim(); }

    private void refreshNavigation() {
        if (navigate == null) return;
        boolean hidden = AuroraConfig.get().waypointHiddenGroups.contains(folderName());
        NativeGui.visible(showFolder, hidden);
        showFolder.setMessage(Component.literal(revealOnSave == null ? "Show folder across worlds" : "Show on save · Undo"));
        navigate.active = tracked || draft.visible && (!hidden || folderName().equals(revealOnSave));
    }

    private String styleLabel() {
        if (draft.display == null) return "Inherit · " + AuroraConfig.get().waypointDisplay;
        return "Style: " + switch (draft.display) {
            case BEAM -> "Beam";
            case BLOCK -> "Block";
            case BOTH -> "Both";
        };
    }

    private void coordinatesChanged(String input) {
        if (distributingCoordinates) return;
        // Pasting a complete XYZ triple into any axis fills the row in one go.
        String[] parts = WaypointForm.splitCoordinates(input);
        if (parts.length == 3) {
            distributingCoordinates = true;
            try {
                for (int i = X; i <= Z; i++) fields[i].setValue(parts[i - X]);
            } finally {
                distributingCoordinates = false;
            }
        }
        refreshFieldError();
    }

    private String readDraft() {
        for (int axis = X; axis <= Z; axis++) {
            String problem = WaypointForm.axisError(axis - X, fields[axis].getValue());
            if (problem != null) return problem;
        }
        String coords = fields[X].getValue() + " " + fields[Y].getValue() + " " + fields[Z].getValue();
        return new WaypointForm(fields[0].getValue(), coords, fields[DIMENSION].getValue(),
                fields[GROUP].getValue(), fields[DESCRIPTION].getValue(), fields[COLOR].getValue()).applyTo(draft);
    }

    private void refreshFieldError() {
        if (!errorFromFields) return;
        String problem = readDraft();
        errorFromFields = problem != null;
        error = problem == null ? "" : problem;
    }

    private void save(boolean toggleNavigation) {
        String problem = readDraft();
        if (problem != null) {
            error = problem;
            errorFromFields = true;
            return;
        }
        if (!java.util.Objects.equals(scope, WaypointFeature.scopeKey()) || scope == null) {
            error = "World changed; reopen the editor in that world.";
            errorFromFields = false;
            return;
        }
        WaypointFeature feature = WaypointFeature.get();
        if (feature == null) return;
        boolean reveal = draft.group.equals(revealOnSave);
        if (toggleNavigation && !original.id.equals(feature.navigationId())
                && (!draft.visible || !reveal && !WaypointQuery.shown(draft, AuroraConfig.get().waypointHiddenGroups))) {
            error = "Show the waypoint and its folder to navigate.";
            errorFromFields = false;
            return;
        }
        if (!creating && !WaypointStore.edit(AuroraConfig.get(), scope, original, draft, toggleNavigation)) {
            error = "This waypoint no longer exists.";
            errorFromFields = false;
            return;
        }
        if (reveal) AuroraConfig.get().waypointHiddenGroups.remove(draft.group);
        if (creating) feature.addWaypoint(draft, toggleNavigation);
        else feature.touch();
        onClose();
    }
    @Override public boolean keyPressed(KeyEvent event) {
        if (getFocused() instanceof EditBox && (event.key() == InputConstants.KEY_RETURN
                || event.key() == InputConstants.KEY_NUMPADENTER)) {
            save(false);
            return true;
        }
        return super.keyPressed(event);
    }
    @Override public void extractRenderState(GuiGraphicsExtractor g, int mx, int my, float delta) {
        int radius = MaterialSurface.WINDOW_RADIUS;
        com.aurora.client.ui.component.GlassSurface.window(g, left, top, panelWidth, frameHeight, radius, MaterialSurface.frameInset(radius), width, height);
        int edge = UiDensity.TITLE_X;
        int headerTop = frameHeight < 290 ? 8 : UiDensity.HEADER_TOP;
        // A validation error replaces the heading in the semantic error color, so
        // it reads as feedback rather than as a renamed dialog.
        String heading = error.isEmpty() ? title.getString() : error;
        if (error.isEmpty()) {
            String fitted = AuroraFontRenderer.ellipsizeRole(font, heading, panelWidth - 2 * edge - 16,
                    AuroraFontRenderer.Role.TITLE);
            AuroraFontRenderer.drawCentered(g, font, AuroraFontRenderer.role(fitted, AuroraFontRenderer.Role.TITLE),
                    left + panelWidth / 2, AuroraFontRenderer.roleTextY(font, top + headerTop, UiDensity.TOOL, AuroraFontRenderer.Role.TITLE),
                    ThemeManager.color(ThemeToken.ON_SURFACE));
        } else {
            AuroraFontRenderer.drawCentered(g, font, AuroraFontRenderer.ellipsize(font, heading, panelWidth - 2 * edge - 16, 1),
                    left + panelWidth / 2, AuroraFontRenderer.textY(font, top + headerTop, UiDensity.TOOL),
                    ThemeManager.color(ThemeToken.STATUS_ERROR));
        }
        g.text(font, AuroraFontRenderer.role("Appearance", AuroraFontRenderer.Role.HEADING),
                left + edge, fieldY(5) - captionH, MaterialSurface.inspectorInk(), false);
        for (int i = 0; i < labels.length; i++) g.text(font, AuroraFontRenderer.ellipsize(font, labels[i], labelCol - 5, 1),
                left + edge, AuroraFontRenderer.textY(font, fieldY(i), fieldH),
                ThemeManager.color(ThemeToken.ON_BACKGROUND_SECONDARY), false);
        for (int axis = X; axis <= Z; axis++)
            g.text(font, AXES[axis - X], fields[axis].getX() - 12,
                    AuroraFontRenderer.textY(font, fieldY(1), fieldH), MaterialSurface.color(ThemeToken.ON_BACKGROUND_SECONDARY), false);
        if (!navigate.active || revealOnSave != null) {
            String hint = !draft.visible && !tracked ? "Turn on Visible to navigate."
                    : revealOnSave != null ? "Saving will show this folder across worlds."
                    : "Folder hidden. Show it or choose another folder to navigate.";
            AuroraFontRenderer.drawCentered(g, font, AuroraFontRenderer.caption(
                    AuroraFontRenderer.ellipsizeCaption(font, hint, panelWidth - 2 * edge)),
                    left + panelWidth / 2, AuroraFontRenderer.captionTextY(font, noticeTop, navigate.getY() - noticeTop),
                    MaterialSurface.color(ThemeToken.ON_SURFACE));
        }
        super.extractRenderState(g, mx, my, delta);
        com.aurora.client.worldmap.MapMarkers.waypoint(g, marker.getX() + marker.getWidth() - 12,
                marker.getY() + marker.getHeight() * .5f, draft, false);
        int sx = visible.getX() + visible.getWidth() - UiDensity.TOGGLE_W - 6;
        float sy = visible.getY() + (visible.getHeight() - UiDensity.TOGGLE_H) / 2f;
        visibilitySwitch.renderShapes(g, sx, sy, UiDensity.TOGGLE_W, UiDensity.TOGGLE_H);
        visibilitySwitch.renderOverlay(g, sx, sy, UiDensity.TOGGLE_W, UiDensity.TOGGLE_H, mx, my);
    }
    @Override public void onClose() { com.aurora.client.adapter.NativeUi.setScreen(minecraft, parent); }
    @Override public boolean isPauseScreen() { return false; }
}
