package com.aurora.client.screen;

import com.aurora.client.config.AuroraConfig;
import com.aurora.client.config.AuroraConfig.Waypoint;
import com.aurora.client.feature.impl.WaypointFeature;
import com.aurora.client.theme.ThemeManager;
import com.aurora.client.theme.ThemeToken;
import com.aurora.client.ui.component.Button;
import com.aurora.client.ui.component.ButtonWidget;
import com.aurora.client.ui.component.MaterialSurface;
import com.aurora.client.ui.component.ThemedScreen;
import com.aurora.client.util.HexText;
import com.aurora.client.worldmap.WaypointForm;
import com.aurora.client.util.AuroraTheme;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.components.events.GuiEventListener;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.network.chat.Component;
import com.mojang.blaze3d.platform.InputConstants;

/** One transactional editor for manager and world map. Cancel never mutates a waypoint. */
public final class WaypointEditScreen extends Screen implements ThemedScreen {
    /** The window owns the one backdrop capture; child buttons/rows use cached faces
     *  (a per-button blur tinted each control by whatever sat behind it). */
    @Override public boolean parentGlassOnly() { return true; }
    private final Screen parent;
    private final Waypoint original;
    private final Waypoint draft;
    private final boolean creating;
    private final String scope;
    private final EditBox[] fields = new EditBox[6];
    private int lastTextField;
    private final String[] labels = {"Name", "X / Y / Z", "Dimension", "Group", "Description", "Color (ARGB)"};
    private String error = "";
    /** Whether {@link #error} names a field problem (cleared live) rather than a save-time condition. */
    private boolean errorFromFields;
    private int left, top, panelWidth;
    private ButtonWidget visible, marker;

    public WaypointEditScreen(Screen parent, Waypoint waypoint, boolean creating) {
        super(Component.literal(creating ? "New waypoint" : "Edit waypoint"));
        this.parent = parent; this.original = waypoint; this.creating = creating;
        this.draft = new com.google.gson.Gson().fromJson(new com.google.gson.Gson().toJson(waypoint), Waypoint.class);
        scope = WaypointFeature.scopeKey();
    }

    /** Field rows: label column, field height and pitch inside the uniform window. */
    private static final int LABEL_W = 112, FIELD_H = com.aurora.client.ui.util.UiDensity.FIELD_H, PITCH = 22, CAPTION = 14;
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
        var frame = com.aurora.client.ui.util.UiDensity.window(width, height);
        panelWidth = frame.width(); left = frame.x(); top = frame.y(); frameHeight = frame.height();
        int edge = com.aurora.client.ui.util.UiDensity.TITLE_X;
        boolean tightY = frameHeight < 290;
        int bh = tightY ? 18 : com.aurora.client.ui.util.UiDensity.HEADER_BUTTON_H;
        int bottomPad = tightY ? 8 : com.aurora.client.ui.util.UiDensity.FRAME_EDGE;
        int by = top + frameHeight - bottomPad - bh;
        fieldH = tightY ? 15 : FIELD_H;
        pitch = tightY ? 17 : PITCH;
        captionH = tightY ? 10 : CAPTION;
        groupGap = tightY ? 4 : 8;
        fieldsTopY = top + (tightY ? 34 : com.aurora.client.ui.util.UiDensity.HEADER + com.aurora.client.ui.util.UiDensity.HEADER_BODY_GAP);
        int labelCol = Math.min(LABEL_W, Math.max(76, (panelWidth - 2 * edge) / 3));

        String[] values = {draft.name, draft.x + " " + draft.y + " " + draft.z,
                draft.dimension, draft.group, draft.description, String.format("%08X", draft.color)};
        for (int i = 0; i < fields.length; i++) {
            // Move the existing editor to preserve unfinished input, selection and undo.
            if (fields[i] != null) {
                fields[i].setX(left + edge + labelCol);
                fields[i].setY(fieldY(i));
                fields[i].setWidth(panelWidth - 2 * edge - labelCol);
                fields[i].setHeight(fieldH);
                addRenderableWidget(fields[i]);
                continue;
            }
            String text = values[i] == null ? "" : values[i];
            fields[i] = new EditBox(font, left + edge + labelCol, fieldY(i), panelWidth - 2 * edge - labelCol, fieldH, Component.literal(labels[i]));
            fields[i].setMaxLength(Math.max(text.length(), i == 4 ? 256 : WaypointForm.NAME_LIMIT));
            fields[i].setValue(text);
            if (i == 1 || i == 2) {
                // The checked fields re-validate live, so a field error leaves
                // the moment the form becomes valid again (§11.12).
                fields[i].setResponder(value -> refreshFieldError());
            } else if (i == 5) {
                fields[i].setResponder(value -> {
                    Integer argb = HexText.parseArgb(value);
                    if (argb != null) draft.color = argb;
                    refreshFieldError();
                });
            }
            addRenderableWidget(fields[i]);
        }
        int contentW = panelWidth - 2 * edge;
        WaypointFeature feature = WaypointFeature.get();
        boolean tracked = feature != null && original.id.equals(feature.navigationId());
        // The full-size controls can fit even when a second row would overlap Save.
        int optionsY = fieldY(5) + pitch + (tightY ? 3 : 8);
        boolean inline = optionsY + 2 * bh + 12 > by;
        int gap = inline ? 4 : 6;
        int optionW = inline ? (contentW - 2 * gap) / 3 : (contentW - gap) / 2;
        int markerW = inline ? optionW : contentW - optionW - gap;
        int navOffset = inline ? 2 * (optionW + gap) : 0;
        int navY = inline ? optionsY : optionsY + bh + gap;
        visible = addRenderableWidget(ButtonWidget.semantic(left + edge, optionsY, optionW, bh,
                Component.literal(visibilityLabel()), "Shows this waypoint on maps and in-world.",
                () -> { draft.visible = !draft.visible; visible.setMessage(Component.literal(visibilityLabel())); }));
        marker = addRenderableWidget(ButtonWidget.semantic(left + edge + optionW + gap, optionsY, markerW, bh,
                Component.literal(markerLabel()), "Cycles the waypoint marker style.", () -> {
                    var all = AuroraConfig.WaypointMarker.values();
                    draft.marker = all[(draft.marker.ordinal() + 1) % all.length];
                    marker.setMessage(Component.literal(markerLabel()));
                }));
        String navLabel = tracked ? (inline ? "Stop nav" : "Stop navigation")
                : (inline ? "Navigate" : "Navigate to waypoint");
        ButtonWidget navigate = addRenderableWidget(ButtonWidget.semantic(left + edge + navOffset, navY,
                contentW - navOffset, bh, Component.literal(navLabel),
                "Selects this waypoint for direction and distance indicators in every view.", () -> {
                    if (java.util.Objects.equals(scope, WaypointFeature.scopeKey()) && feature != null) {
                        feature.navigateTo(tracked ? null : original);
                        onClose();
                    }
                }));
        navigate.active = !creating;
        // Actions anchored to the window's bottom edge; the primary action is rightmost.
        int bw = 72;
        addRenderableWidget(ButtonWidget.semantic(left + panelWidth - com.aurora.client.ui.util.UiDensity.FRAME_EDGE - bw - 6 - bw, by, bw, bh,
                Component.literal("Cancel"), "Discards this edit.", this::onClose));
        addRenderableWidget(ButtonWidget.semantic(left + panelWidth - com.aurora.client.ui.util.UiDensity.FRAME_EDGE - bw, by, bw, bh,
                Component.literal("Save"), "Saves this waypoint in the current world.", this::save)
                .glassStyle(Button.GlassStyle.STAINED).primary(true));
        setInitialFocus(fields[lastTextField]);
    }

    private String visibilityLabel() { return draft.visible ? "Shown on maps" : "Hidden from maps"; }
    private String markerLabel() {
        String name = draft.marker.name();
        return "Marker: " + name.charAt(0) + name.substring(1).toLowerCase(java.util.Locale.ROOT);
    }

    private String readDraft() {
        return new WaypointForm(fields[0].getValue(), fields[1].getValue(), fields[2].getValue(),
                fields[3].getValue(), fields[4].getValue(), fields[5].getValue()).applyTo(draft);
    }

    private void refreshFieldError() {
        if (!errorFromFields) return;
        String problem = readDraft();
        errorFromFields = problem != null;
        error = problem == null ? "" : problem;
    }

    private void save() {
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
        if (creating) {
            feature.addWaypoint(draft);
            // Keep a newly created marker visible under the bounded nearest-marker budget.
            feature.navigateTo(draft);
        }
        else if (feature.currentWorldWaypoints().contains(original)) {
            original.name = draft.name; original.x = draft.x; original.y = draft.y; original.z = draft.z;
            original.dimension = draft.dimension; original.group = draft.group; original.description = draft.description;
            original.color = draft.color; original.visible = draft.visible; original.marker = draft.marker;
            feature.touch();
        }
        onClose();
    }
    @Override public boolean keyPressed(KeyEvent event) {
        if (getFocused() instanceof EditBox && (event.key() == InputConstants.KEY_RETURN
                || event.key() == InputConstants.KEY_NUMPADENTER)) {
            save();
            return true;
        }
        return super.keyPressed(event);
    }
    @Override public void extractRenderState(GuiGraphicsExtractor g, int mx, int my, float delta) {
        int radius = AuroraTheme.RADIUS;
        com.aurora.client.ui.component.GlassSurface.window(g, left, top, panelWidth, frameHeight, radius, com.aurora.client.ui.component.MaterialSurface.frameInset(radius), width, height);
        int edge = com.aurora.client.ui.util.UiDensity.TITLE_X;
        int headerTop = frameHeight < 290 ? 8 : com.aurora.client.ui.util.UiDensity.HEADER_TOP;
        int headerMid = top + headerTop + com.aurora.client.ui.util.UiDensity.TOOL / 2;
        com.aurora.client.worldmap.MapMarkers.waypoint(g, left + edge + 4, headerMid, draft, false);
        // A validation error replaces the heading in the semantic error color, so
        // it reads as feedback rather than as a renamed dialog.
        String heading = error.isEmpty() ? title.getString() : error;
        if (error.isEmpty()) {
            String fitted = com.aurora.client.ui.util.AuroraFontRenderer.ellipsizeRole(font, heading, panelWidth - 2 * edge - 16,
                    com.aurora.client.ui.util.AuroraFontRenderer.Role.TITLE);
            g.text(font, com.aurora.client.ui.util.AuroraFontRenderer.role(fitted, com.aurora.client.ui.util.AuroraFontRenderer.Role.TITLE),
                    left + edge + 16, com.aurora.client.ui.util.AuroraFontRenderer.roleTextY(font, top + headerTop, com.aurora.client.ui.util.UiDensity.TOOL, com.aurora.client.ui.util.AuroraFontRenderer.Role.TITLE),
                    ThemeManager.color(ThemeToken.ON_SURFACE), false);
        } else {
            g.text(font, com.aurora.client.ui.util.AuroraFontRenderer.ellipsize(font, heading, panelWidth - 2 * edge - 16, 1),
                    left + edge + 16, com.aurora.client.ui.util.AuroraFontRenderer.textY(font, top + headerTop, com.aurora.client.ui.util.UiDensity.TOOL),
                    ThemeManager.color(ThemeToken.STATUS_ERROR), false);
        }
        for (int group = 0; group < 2; group++)
            g.text(font, com.aurora.client.ui.util.AuroraFontRenderer.role(GROUPS[group], com.aurora.client.ui.util.AuroraFontRenderer.Role.HEADING),
                    left + edge, fieldY(group * 3) - captionH,
                    MaterialSurface.color(ThemeToken.ON_BACKGROUND), false);
        for (int i = 0; i < fields.length; i++) g.text(font, labels[i], left + edge, com.aurora.client.ui.util.AuroraFontRenderer.textY(font, fieldY(i), fieldH),
                ThemeManager.color(ThemeToken.ON_BACKGROUND_SECONDARY), false);
        super.extractRenderState(g, mx, my, delta);
    }
    @Override public void onClose() { com.aurora.client.adapter.NativeUi.setScreen(minecraft, parent); }
    @Override public boolean isPauseScreen() { return false; }
}
