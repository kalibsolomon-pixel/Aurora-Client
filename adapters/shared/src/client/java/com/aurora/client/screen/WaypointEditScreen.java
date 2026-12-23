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
    private ButtonWidget visible, marker, style;
    private final ToggleSwitch visibilitySwitch;
    private int footerRule;

    public WaypointEditScreen(Screen parent, Waypoint waypoint, boolean creating) {
        super(Component.literal(creating ? "New Waypoint" : "Edit Waypoint"));
        this.parent = parent; this.original = waypoint; this.creating = creating;
        this.draft = new com.google.gson.Gson().fromJson(new com.google.gson.Gson().toJson(waypoint), Waypoint.class);
        scope = WaypointFeature.scopeKey();
        visibilitySwitch = new ToggleSwitch(() -> draft.visible, ignored -> {}).capsule();
    }

    /** Field rows: label column, field height and pitch inside the uniform window. */
    private static final int LABEL_W = 112, FIELD_H = UiDensity.FIELD_H, PITCH = 22, CAPTION = 14;
    private static final String[] GROUPS = {"Location", "Details"};
    private int frameHeight;
    private int fieldH = FIELD_H, pitch = PITCH, captionH = CAPTION, groupGap = 8, fieldsTopY;

    private int fieldY(int i) {
        return fieldsTopY + (i / 3) * (captionH + 3 * pitch + groupGap) + captionH + (i % 3) * pitch;
    }

    @Override public void setFocused(GuiEventListener listener) {
        super.setFocused(listener);
        // Vanilla clears focus before rebuilding the screen on resize.
        if (listener instanceof EditBox) {
            for (int i = 0; i < fields.length; i++) if (fields[i] == listener) lastTextField = i;
        }
    }

    @Override protected void init() {
        // Uniform window (compact pass, 2026-10-30): every field is visible at once under
        // two captions, so the former "Show details" switch is gone.
        var frame = UiDensity.window(width, height);
        panelWidth = frame.width(); left = frame.x(); top = frame.y(); frameHeight = frame.height();
        int edge = UiDensity.TITLE_X;
        boolean tightY = frameHeight < 290;
        int bh = tightY ? 18 : UiDensity.HEADER_BUTTON_H;
        int bottomPad = Math.min(edge, Math.max(8, frameHeight - (tightY ? 228 : 278)));
        int by = top + frameHeight - bottomPad - bh;
        fieldH = tightY ? 15 : FIELD_H;
        pitch = tightY ? Math.clamp((frameHeight - 145) / 6, 17, PITCH) : PITCH;
        captionH = tightY ? 10 : CAPTION;
        groupGap = tightY ? 4 : 8;
        fieldsTopY = top + (tightY ? 34 : 8 + UiDensity.HEADER + UiDensity.HEADER_BODY_GAP);
        int labelCol = Math.min(LABEL_W, Math.max(76, (panelWidth - 2 * edge) / 3));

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
            if (i == 0 && draft.blocks != null) end -= 100;
            if (fields[i] == null) {
                String text = values[i] == null ? "" : values[i];
                String label = axis ? AXES[i - X] : labels[row];
                var field = new EditBox(font, start, fieldY(row), end - start, fieldH, Component.literal(label));
                fields[i] = field;
                field.setMaxLength(Math.max(text.length(), i == DESCRIPTION ? 256 : WaypointForm.NAME_LIMIT));
                field.setValue(text);
                if (axis) field.setResponder(this::coordinatesChanged);
                if (i == DIMENSION) field.setResponder(value -> refreshFieldError());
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
        if (draft.blocks != null) {
            addRenderableWidget(ButtonWidget.semantic(fieldX + fieldW - 96, fieldY(0), 96, fieldH,
                    Component.literal("Clear " + (draft.blockCount() - 1) + " extras"),
                    "Keep only the first block. Cancel the edit to undo.", () -> {
                        draft.blocks = null;
                        rebuildWidgets();
                    }));
        }
        int contentW = panelWidth - 2 * edge;
        WaypointFeature feature = WaypointFeature.get();
        boolean tracked = feature != null && original.id.equals(feature.navigationId());
        int optionsY = Math.min(fieldY(5) + pitch + (tightY ? 3 : 8), by - bh - 4);
        int gap = 4;
        int optionW = (contentW - 3 * gap - bh) / 3;
        int bw = Math.min((contentW - 2 * gap) / 3, Math.max(62, (contentW - 2 * gap - 132) / 2));
        int navOffset = bw + gap;
        visible = addRenderableWidget(ButtonWidget.semantic(left + edge, optionsY, optionW, bh,
                Component.literal("Visible"), "Shows this waypoint on maps and in-world.",
                () -> draft.visible = !draft.visible)
                .theming(Button.Theming.GHOST).trailingSlot(UiDensity.TOGGLE_W + 6));
        footerRule = by - optionsY - bh >= 12 ? (optionsY + bh + by) / 2 : 0;
        int markerX = left + edge + optionW + gap;
        marker = addRenderableWidget(ButtonWidget.semantic(markerX, optionsY, optionW, bh,
                Component.literal("Choose icon"), "Search for a waypoint icon.", () ->
                        NativeUi.setScreen(minecraft, new IconPickerScreen(this, "Waypoint Icon", draft.icon,
                                name -> draft.icon = name))).trailingSlot(14));
        addRenderableWidget(ButtonWidget.semantic(markerX + optionW + gap, optionsY, bh, bh,
                Component.literal("Cycle shapes"), "Return to basic shapes and cycle through them.", () -> {
                    if (draft.icon != null && !draft.icon.isEmpty()) draft.icon = "";
                    else {
                        var all = AuroraConfig.WaypointMarker.values();
                        draft.marker = all[(draft.marker.ordinal() + 1) % all.length];
                    }
                }).iconOnly(IconCatalog.glyph("sync")));
        int styleX = markerX + optionW + bh + 2 * gap;
        style = addRenderableWidget(ButtonWidget.semantic(styleX, optionsY, left + edge + contentW - styleX, bh,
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
        addRenderableWidget(ButtonWidget.semantic(left + edge + navOffset, by,
                contentW - 2 * navOffset, bh, Component.literal(navLabel),
                tracked ? "Save changes and stop navigation." : "Save changes and set this waypoint as your destination.",
                () -> save(true)));
        addRenderableWidget(ButtonWidget.semantic(left + panelWidth - edge - bw, by, bw, bh,
                Component.literal("Cancel"), "Discards this edit.", this::onClose));
        setInitialFocus(fields[lastTextField]);
    }

    private String styleLabel() {
        if (draft.display == null) return "Style: Default";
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
        if (toggleNavigation && !original.id.equals(feature.navigationId())
                && !WaypointQuery.shown(draft, AuroraConfig.get().waypointHiddenGroups)) {
            error = "Show the waypoint and its folder to navigate.";
            errorFromFields = false;
            return;
        }
        if (creating) {
            feature.addWaypoint(draft, toggleNavigation);
        } else if (WaypointStore.edit(AuroraConfig.get(), scope, original, draft, toggleNavigation)) {
            feature.touch();
        } else {
            error = "This waypoint no longer exists.";
            errorFromFields = false;
            return;
        }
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
        for (int group = 0; group < 2; group++)
            g.text(font, AuroraFontRenderer.role(GROUPS[group], AuroraFontRenderer.Role.HEADING),
                    left + edge, fieldY(group * 3) - captionH,
                    MaterialSurface.inspectorInk(), false);
        for (int i = 0; i < labels.length; i++) g.text(font, labels[i], left + edge, AuroraFontRenderer.textY(font, fieldY(i), fieldH),
                ThemeManager.color(ThemeToken.ON_BACKGROUND_SECONDARY), false);
        for (int axis = X; axis <= Z; axis++)
            g.text(font, AXES[axis - X], fields[axis].getX() - 12,
                    AuroraFontRenderer.textY(font, fieldY(1), fieldH), MaterialSurface.color(ThemeToken.ON_BACKGROUND_SECONDARY), false);
        if (footerRule > 0) g.fill(left + edge, footerRule, left + panelWidth - edge, footerRule + 1,
                MaterialSurface.color(ThemeToken.MATERIAL_BORDER_STRONG));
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
