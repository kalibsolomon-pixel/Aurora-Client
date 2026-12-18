package com.aurora.client.screen;

import com.aurora.client.adapter.NativeGui;

import com.aurora.client.config.AuroraConfig;
import com.aurora.client.config.profile.ProfileManager;
import com.aurora.client.config.profile.ProfileNameValidator;
import com.aurora.client.theme.ThemeManager;
import com.aurora.client.theme.ThemeToken;
import com.aurora.client.ui.component.Button;
import com.aurora.client.ui.component.ButtonWidget;
import com.aurora.client.ui.component.GlassSurface;
import com.aurora.client.ui.component.MaterialSurface;
import com.aurora.client.ui.component.ThemedScreen;
import com.aurora.client.ui.component.WindowPose;
import com.aurora.client.ui.util.AuroraFontRenderer;
import com.aurora.client.ui.util.FieldMessage;
import com.aurora.client.ui.util.MaterialIconRenderer;
import com.aurora.client.ui.util.UiDensity;
import com.aurora.client.ui.util.WindowMotion;
import com.aurora.client.util.AuroraKey;
import com.mojang.blaze3d.platform.InputConstants;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.Component;

/**
 * One profile's options (Profiles refresh, 2026-11-12): its icon (through
 * {@link IconPickerScreen}), name, hotkey, Duplicate and Delete. Opened from
 * the settings glyph on a profile card; a centered dialog on the shared
 * window frame, like {@link ColorPickerScreen}.
 *
 * <p>Delete is destructive and asks once more before it acts (press again
 * within 3 s, design language §8.7); it is hidden
 * for the {@code default} profile and the active profile, which the manager
 * refuses to delete.
 */
public class ProfileOptionsScreen extends NativeGui.ScreenBase implements ThemedScreen {
    /** The window owns the one backdrop capture; its buttons use cached faces. */
    @Override public boolean parentGlassOnly() { return true; }

    private static final int ROW_H = UiDensity.HEADER_BUTTON_H;
    private static final int LABEL_W = 68;
    private static final int ICON_WELL_FULL = 48;
    private static final int ICON_WELL_COMPACT = 36;
    private int iconWell = ICON_WELL_FULL;
    private int doneX;

    private final Screen parent;
    private String name;
    /** Refusal message under the Name field (null = the field is valid); design language §11.12. */
    private String nameError;
    private boolean renamePending;

    private int panelX, panelY, panelW, panelH;
    private int colX, colW, iconRowY, nameRowY, hotkeyRowY, serversRowY;

    private EditBox nameField;
    private EditBox serversField;
    private ButtonWidget bindCurrentServerBtn;
    private String liveServerIp;
    private ButtonWidget hotkeyBtn;
    private ButtonWidget deleteBtn;
    private boolean listening;
    private final com.aurora.client.util.KeyCombo.Capture capture = new com.aurora.client.util.KeyCombo.Capture();
    /**
     * Delete's press-again confirmation (design language §8.7): press 1 arms
     * (label "Confirm delete"), press 2 within 3 s deletes, and the timeout,
     * Escape or any other click disarms. Replaces the former ad-hoc
     * {@code deleteArmed} flag, which never disarmed on its own.
     */
    private final com.aurora.client.ui.interaction.ArmedAction deleteConfirm = new com.aurora.client.ui.interaction.ArmedAction();
    /** The label state {@link #syncDeleteButton} last applied (change detection only). */
    private boolean deleteBtnArmed;
    private final WindowMotion windowMotion = new WindowMotion();
    private boolean firstInit = true;

    public ProfileOptionsScreen(Screen parent, String name) {
        super(Component.literal("Profile options"));
        this.parent = parent;
        this.name = name;
    }

    @Override
    protected void init() {
        var frame = UiDensity.window(this.width, this.height);
        panelX = frame.x(); panelY = frame.y(); panelW = frame.width(); panelH = frame.height();
        colW = Math.min(panelW - 2 * UiDensity.TITLE_X, 340);
        colX = panelX + (panelW - colW) / 2;
        boolean compact = panelH < 260;
        iconWell = compact ? ICON_WELL_COMPACT : ICON_WELL_FULL;
        int topGap = compact ? 6 : 10;
        int iconGap = compact ? 8 : 12;
        int rowGap = compact ? 8 : 10;
        int actionsGap = compact ? 18 : 22;
        iconRowY = panelY + UiDensity.HEADER + topGap;
        nameRowY = iconRowY + iconWell + iconGap;
        hotkeyRowY = nameRowY + ROW_H + rowGap;
        serversRowY = hotkeyRowY + ROW_H + rowGap;
        int actionsY = serversRowY + ROW_H + actionsGap;
        int fieldX = colX + LABEL_W, fieldW = colW - LABEL_W;

        int bh = UiDensity.HEADER_BUTTON_H, bw = UiDensity.HEADER_BUTTON_W;
        doneX = panelX + panelW - UiDensity.FRAME_EDGE - bw;
        this.addRenderableWidget(ButtonWidget.semantic(doneX, panelY + UiDensity.headerTop(bh), bw, bh,
                Component.literal("Done"), "Saves the name and returns.", this::done)
                .glassStyle(Button.GlassStyle.STAINED).primary(true));

        this.addRenderableWidget(ButtonWidget.semantic(colX + iconWell + 14, iconRowY + Math.max(0, (iconWell - ROW_H) / 2 - 4),
                colW - iconWell - 14, ROW_H, Component.literal("Change icon"),
                "Opens the icon browser.", this::openIconPicker).glassBackground(true));

        String editedName = nameField == null ? name : nameField.getValue();
        nameField = new EditBox(this.font, fieldX, nameRowY, fieldW, ROW_H, Component.literal("Name"));
        nameField.setMaxLength(Math.max(ProfileNameValidator.MAX_NAME_LENGTH, editedName.length()));
        nameField.setValue(editedName);
        // Live recompute (design language §11.12): the message appears the
        // moment the typed name becomes refusable and clears when it is valid
        // again — the same field-to-message contract the hex fields follow.
        nameField.setResponder(value -> nameError = ProfileNameValidator.problem(
                value.trim(), ProfileManager.getInstance().listProfileNames(), name));
        this.addRenderableWidget(nameField);

        hotkeyBtn = this.addRenderableWidget(ButtonWidget.semantic(fieldX, hotkeyRowY, fieldW, ROW_H,
                Component.literal(hotkeyLabel()),
                "Sets the key that switches to this profile in game. Hold Ctrl, Shift or Alt first for a combination. Esc or Backspace clears it.",
                () -> {
                    listening = !listening;
                    capture.reset();
                    hotkeyBtn.setMessage(Component.literal(hotkeyLabel()));
                }).glassBackground(true));

        var currentServer = this.minecraft != null ? this.minecraft.getCurrentServer() : null;
        boolean hasLiveServer = currentServer != null && currentServer.ip != null && !currentServer.ip.isBlank();
        liveServerIp = hasLiveServer ? currentServer.ip : null;
        int currentBtnW = hasLiveServer
                ? Math.min(Math.max(94, this.font.width("Bind current server") + 22), Math.max(94, fieldW / 2))
                : 0;
        int serversFieldW = hasLiveServer ? fieldW - currentBtnW - 6 : fieldW;
        String existingServers = serversField == null
                ? com.aurora.client.config.profile.ServerPatternMatcher.formatPatterns(ProfileManager.getInstance().servers(name))
                : serversField.getValue();
        serversField = new EditBox(this.font, fieldX, serversRowY, serversFieldW, ROW_H, Component.literal("Servers"));
        serversField.setMaxLength(Math.max(256, existingServers.length()));
        serversField.setHint(Component.literal("e.g. *.hypixel.net, minemen.club"));
        serversField.setValue(existingServers);
        this.addRenderableWidget(serversField);
        bindCurrentServerBtn = null;
        if (hasLiveServer) {
            final String liveIp = currentServer.ip;
            bindCurrentServerBtn = this.addRenderableWidget(ButtonWidget.semantic(fieldX + serversFieldW + 6, serversRowY, currentBtnW, ROW_H,
                    Component.literal("Bind current server"),
                    "Adds the currently connected server address (" + liveIp + ") to this profile's auto-switch list.",
                    () -> {
                        var list = new java.util.ArrayList<>(
                                com.aurora.client.config.profile.ServerPatternMatcher.parsePatterns(serversField.getValue()));
                        String norm = com.aurora.client.config.profile.ServerPatternMatcher.normalizeServerAddress(liveIp);
                        if (!norm.isEmpty() && !list.contains(norm)) list.add(norm);
                        String updated = com.aurora.client.config.profile.ServerPatternMatcher.formatPatterns(list);
                        serversField.setMaxLength(Math.max(256, updated.length()));
                        serversField.setValue(updated);
                        commitServers();
                    }).glassBackground(true));
        }

        boolean deletable = !"default".equals(name)
                && !name.equals(ProfileManager.getInstance().currentProfile());
        int half = (colW - 6) / 2;
        this.addRenderableWidget(ButtonWidget.semantic(colX, actionsY, deletable ? half : colW, ROW_H,
                Component.literal("Duplicate"),
                "Creates a copy of this profile, including all of its settings.",
                this::duplicate).glassBackground(true));
        deleteBtn = null;
        if (deletable) {
            deleteBtn = this.addRenderableWidget(ButtonWidget.semantic(colX + colW - half, actionsY, half, ROW_H,
                    Component.literal(deleteConfirm.isArmed() ? "Confirm delete" : "Delete"),
                    "Deletes this profile and its file. Press again to confirm.",
                    this::delete).destructive(true));
            deleteBtnArmed = deleteConfirm.isArmed();
        }

        if (firstInit) {
            firstInit = false;
            windowMotion.beginOpen(System.nanoTime());
        }
    }

    private String hotkeyLabel() {
        if (listening) return ProfileManagerScreen.captureLabel(capture.pending());
        return ProfileManagerScreen.hotkeyName(ProfileManager.getInstance().hotkey(name));
    }

    private void openIconPicker() {
        commitRenameAsync(false, false, () -> {
            String profile = name;
            com.aurora.client.adapter.NativeUi.setScreen(this.minecraft, new IconPickerScreen(this,
                    "Icon for " + profile, ProfileManager.getInstance().icon(profile),
                    icon -> ProfileManager.getInstance().setIcon(profile, icon)));
        });
    }

    private void duplicate() {
        commitRenameAsync(false, false, () -> {
            String copy = ProfileManager.getInstance().duplicate(name);
            if (copy != null) close("Duplicated → " + copy);
            else nameError = "Could not duplicate profile";
        });
    }

    private void delete() {
        if (deleteConfirm.press()) {
            if (ProfileManager.getInstance().delete(name)) {
                close("Deleted " + name);
            }
        }
        syncDeleteButton();
    }

    /**
     * Re-labels Delete from the confirmation state — called on press, on the
     * disarming clicks below, and once per frame, so the 3 s timeout restores
     * "Delete" with no timer (the state the old flag never left on its own).
     */
    private void syncDeleteButton() {
        if (deleteBtn == null) return;
        boolean armed = deleteConfirm.isArmed();
        if (armed == deleteBtnArmed) return;
        deleteBtnArmed = armed;
        deleteBtn.setMessage(Component.literal(armed ? "Confirm delete" : "Delete"));
    }

    /**
     * Applies an edited name asynchronously. A refused name never silently reverts:
     * the message under the field says why and the user's text stays for editing
     * (design language §11.12). Validation is {@link ProfileNameValidator} — the
     * manager's own rules, not a copy.
     */
    private void commitRenameAsync(boolean closeOnSuccess, boolean closeEvenIfInvalid, Runnable afterSuccess) {
        if (renamePending) return;
        if (nameField == null) {
            if (afterSuccess != null) afterSuccess.run();
            if (closeOnSuccess) close(null);
            return;
        }
        String value = nameField.getValue().trim();
        if (value.equals(name)) {
            nameField.setValue(name);
            nameError = null;
            if (afterSuccess != null) afterSuccess.run();
            if (closeOnSuccess) close(null);
            else nameField.setFocused(false);
            return;
        }
        String problem = ProfileNameValidator.problem(value,
                ProfileManager.getInstance().listProfileNames(), name);
        if (problem != null) {
            if (closeEvenIfInvalid) {
                nameField.setValue(name);
                nameError = null;
                close(null);
            } else {
                nameError = problem;
            }
            return;
        }
        String before = name;
        renamePending = true;
        nameError = null;
        if (closeEvenIfInvalid) {
            // Escape unwinds immediately while letting the valid rename complete asynchronously.
            ProfileManager.getInstance().renameAsync(before, value).thenAccept(ok -> {
                renamePending = false;
                if (Boolean.TRUE.equals(ok)) {
                    name = value;
                    if (parent instanceof ProfileManagerScreen profiles) profiles.notice("Renamed → " + value);
                } else if (parent instanceof ProfileManagerScreen profiles) {
                    profiles.notice("Could not rename to " + value);
                }
            });
            close(null);
            return;
        }
        ProfileManager.getInstance().renameAsync(before, value).thenAccept(ok -> {
            renamePending = false;
            if (Boolean.TRUE.equals(ok)) {
                name = value;
                nameError = null;
                if (afterSuccess != null) afterSuccess.run();
                if (closeOnSuccess) {
                    close("Renamed → " + value);
                } else if (nameField != null) {
                    nameField.setFocused(false);
                }
            } else {
                nameError = "Could not rename";
            }
        });
    }

    /** Returns to the Profiles grid, with a toast there when there is news. */
    private void close(String notice) {
        if (notice != null && parent instanceof ProfileManagerScreen profiles) profiles.notice(notice);
        windowMotion.beginClose(System.nanoTime(), AuroraConfig.get().reducedMotion, () ->
                com.aurora.client.adapter.NativeUi.setScreen(this.minecraft, parent));
    }

    /**
     * Done: apply and return. A refused name keeps the screen open with the
     * user's text and the message under the field (design language §11.12) —
     * fix it or Escape to discard.
     */
    private void commitServers() {
        if (serversField == null) return;
        var parsed = com.aurora.client.config.profile.ServerPatternMatcher.parsePatterns(serversField.getValue());
        ProfileManager manager = ProfileManager.getInstance();
        if (!parsed.equals(manager.servers(name))) manager.setServers(name, parsed);
    }

    private void done() {
        if (renamePending) return;
        if (nameField != null) {
            String candidate = nameField.getValue().trim();
            if (!candidate.equals(name)) {
                String problem = ProfileNameValidator.problem(candidate,
                        ProfileManager.getInstance().listProfileNames(), name);
                if (problem != null) {
                    nameError = problem;
                    return;
                }
            }
        }
        // Persist server bindings onto the existing profile BEFORE renaming so
        // the rename writes a single up-to-date snapshot to the new filename.
        commitServers();
        commitRenameAsync(true, false, null);
    }

    /**
     * Escape/close: a valid name is applied asynchronously; a refused one
     * reverts to the old name (an invalid value is never committed) and the
     * screen still closes — Escape keeps its unwinding meaning.
     */
    @Override
    public void onClose() {
        commitServers();
        if (renamePending) {
            close(null);
            return;
        }
        commitRenameAsync(true, true, null);
    }

    @Override
    public boolean keyPressed(KeyEvent event) {
        int key = event.key();
        if (listening) {
            boolean clear = key == InputConstants.KEY_ESCAPE || key == InputConstants.KEY_BACKSPACE;
            finishCapture(capture.press(clear ? AuroraKey.UNBOUND
                    : com.aurora.client.adapter.NativeKeyboard.toStored(key), clear));
            return true;
        }
        if (nameField != null && nameField.isFocused()
                && (key == InputConstants.KEY_RETURN || key == InputConstants.KEY_NUMPADENTER)) {
            // A refused name keeps focus, the typed text and the message; a
            // valid one commits asynchronously and releases the field on completion.
            commitRenameAsync(false, false, null);
            return true;
        }
        if (serversField != null && serversField.isFocused()
                && (key == InputConstants.KEY_RETURN || key == InputConstants.KEY_NUMPADENTER)) {
            commitServers();
            serversField.setFocused(false);
            return true;
        }
        // Escape unwinds one layer at a time (design language §8.7): an armed
        // Delete disarms and consumes the press; the next Escape closes. The
        // hotkey capture above keeps priority — its Escape clears the binding.
        if (deleteConfirm.isArmed() && key == InputConstants.KEY_ESCAPE) {
            deleteConfirm.disarm();
            syncDeleteButton();
            return true;
        }
        return super.keyPressed(event);
    }

    @Override
    public boolean keyReleased(KeyEvent event) {
        // A modifier released before a second key binds the modifier itself.
        if (listening) {
            finishCapture(capture.release(com.aurora.client.adapter.NativeKeyboard.toStored(event.key())));
            return true;
        }
        return super.keyReleased(event);
    }

    /** Applies a finished capture, or refreshes the "Ctrl + …" label while it waits (null). */
    private void finishCapture(Integer done) {
        if (done != null) {
            listening = false;
            ProfileManager.getInstance().setHotkey(name, done);
        }
        hotkeyBtn.setMessage(Component.literal(hotkeyLabel()));
    }

    @Override
    public boolean mouseClicked(MouseButtonEvent event, boolean doubleClick) {
        // Waiting for a key: a click cancels instead (the Keybind setting's rule),
        // unless it lands on the hotkey button, whose own press toggles it off.
        if (listening && !hotkeyBtn.isMouseOver(event.x(), event.y())) {
            listening = false;
            capture.reset();
            hotkeyBtn.setMessage(Component.literal(hotkeyLabel()));
            return true;
        }
        if (deleteConfirm.isArmed() && (deleteBtn == null || !deleteBtn.isMouseOver(event.x(), event.y()))) {
            deleteConfirm.disarm();
            syncDeleteButton();
        }
        boolean leavingName = nameField != null && nameField.isFocused()
                && !nameField.isMouseOver(event.x(), event.y());
        if (serversField != null && !serversField.isMouseOver(event.x(), event.y()) && serversField.isFocused()) {
            commitServers();
        }
        // Done, Duplicate and Change icon each attach their own action to a
        // successful rename. Starting it on blur first would swallow that click.
        boolean handled = super.mouseClicked(event, doubleClick);
        if (leavingName && !handled) commitRenameAsync(false, false, null);
        return handled;
    }

    @Override
    public void extractBackground(GuiGraphicsExtractor g, int mouseX, int mouseY, float delta) {
        if (GlassSurface.liveWorldBackdrop()) return;
        GlassSurface.renderMenuPanorama(this, g, delta);
    }

    @Override
    public void extractRenderState(GuiGraphicsExtractor ctx, int mouseX, int mouseY, float delta) {
        syncDeleteButton(); // the confirm timeout restores the label with no timer
        float radius = MaterialSurface.WINDOW_RADIUS;
        float winP = windowMotion.progress(System.nanoTime(), AuroraConfig.get().reducedMotion);
        GlassSurface.beginGlassPass();
        boolean glassPosed = WindowPose.push(ctx, panelX + panelW / 2f, panelY + panelH / 2f, winP);
        try {
            GlassSurface.container(ctx, panelX, panelY, panelW, panelH, radius);
        } finally {
            if (glassPosed) ctx.pose().popMatrix();
        }
        GlassSurface.overlayDim(ctx, this.width, this.height);
        boolean winPosed = WindowPose.push(ctx, panelX + panelW / 2f, panelY + panelH / 2f, winP);
        try {
        MaterialSurface.parent(ctx, panelX, panelY, panelW, panelH, radius, MaterialSurface.frameInset(radius), winP);

        int onBackground = MaterialSurface.color(ThemeToken.ON_BACKGROUND);
        int secondary = ThemeManager.color(ThemeToken.ON_BACKGROUND_SECONDARY);
        int titleX = panelX + UiDensity.TITLE_X;
        String fittedTitle = AuroraFontRenderer.ellipsizeRole(this.font, name, Math.max(0, doneX - titleX - 8), AuroraFontRenderer.Role.TITLE);
        ctx.text(this.font, AuroraFontRenderer.role(fittedTitle, AuroraFontRenderer.Role.TITLE),
                titleX, AuroraFontRenderer.roleTextY(this.font, panelY + UiDensity.HEADER_TOP, UiDensity.TOOL, AuroraFontRenderer.Role.TITLE), onBackground, false);

        // The icon in a well, its name under the Change icon button.
        float small = 5;
        MaterialSurface.selection(ctx, colX, iconRowY, iconWell, iconWell, small, false, 0);
        String icon = ProfileManager.getInstance().icon(name);
        MaterialIconRenderer.drawIcon(ctx, this.font, ProfileManagerScreen.profileGlyph(icon),
                colX + iconWell / 2f, iconRowY + iconWell / 2f, iconWell >= ICON_WELL_FULL ? 28f : 22f, ThemeManager.color(ThemeToken.ACCENT));
        String iconName = IconCatalog.glyph(icon).isEmpty() ? "Default" : icon.replace('_', ' ');
        int changeBtnY = iconRowY + Math.max(0, (iconWell - ROW_H) / 2 - 4);
        ctx.text(this.font, AuroraFontRenderer.caption(AuroraFontRenderer.ellipsizeCaption(this.font, iconName, colW - iconWell - 14)),
                colX + iconWell + 14, AuroraFontRenderer.captionY(this.font, changeBtnY + ROW_H + 4, -1), secondary, false);

        ctx.text(this.font, "Name", colX, AuroraFontRenderer.textY(this.font, nameRowY, ROW_H), secondary, false);
        ctx.text(this.font, "Hotkey", colX, AuroraFontRenderer.textY(this.font, hotkeyRowY, ROW_H), secondary, false);
        ctx.text(this.font, "Servers", colX, AuroraFontRenderer.textY(this.font, serversRowY, ROW_H), secondary, false);
        String hintText = AuroraFontRenderer.ellipsizeCaption(this.font,
                "Auto-switches on join, restores on disconnect (* wildcards)", colW - LABEL_W);
        ctx.text(this.font, AuroraFontRenderer.caption(hintText), colX + LABEL_W,
                AuroraFontRenderer.captionY(this.font, serversRowY + ROW_H + 3, -1),
                ThemeManager.color(ThemeToken.ON_BACKGROUND_MUTED), false);

        super.extractRenderState(ctx, mouseX, mouseY, delta);

        // The refusal message sits in the gap under the Name field (the 10 px
        // band between the rows), fitted to the field's own column.
        if (nameError != null) {
            FieldMessage.draw(ctx, this.font, nameError, colX + LABEL_W, nameRowY + ROW_H, colW - LABEL_W);
        }

        if (!listening && hotkeyBtn != null) {
            int hk = ProfileManager.getInstance().hotkey(name);
            var conflicts = hk >= 0
                    ? com.aurora.client.util.KeybindConflictLookup.conflictsForProfile(name, hk)
                    : java.util.List.<String>of();
            if (!conflicts.isEmpty()) {
                int warnCol = MaterialSurface.color(ThemeToken.STATUS_WARNING);
                if (!hotkeyBtn.isFocused()) {
                    com.aurora.client.ui.util.RenderUtil.drawRoundedOutlineAA(ctx,
                            hotkeyBtn.getX(), hotkeyBtn.getY(), hotkeyBtn.getWidth(), hotkeyBtn.getHeight(),
                            MaterialSurface.FIELD_RADIUS, 1f, ThemeManager.withAlpha(warnCol, 0xCC));
                }
                String summary = com.aurora.client.util.KeybindConflicts.summary(conflicts);
                int msgX = colX + LABEL_W, msgY = hotkeyRowY + ROW_H + 2, msgW = colW - LABEL_W;
                String fitted = AuroraFontRenderer.ellipsize(this.font, summary, msgW, 0);
                ctx.text(this.font, fitted, msgX, msgY, warnCol, false);
                com.aurora.client.screen.setting.FeatureSetting.hoverTooltip(hotkeyBtn,
                        com.aurora.client.util.KeybindConflicts.tooltip(conflicts),
                        msgX, hotkeyRowY, msgW, ROW_H + 2 + this.font.lineHeight, mouseX, mouseY);
            }
        }
        if (bindCurrentServerBtn != null && liveServerIp != null) {
            String bindTip = "Add " + liveServerIp + " to this profile's auto-switch servers";
            if (bindCurrentServerBtn.isHovered()) {
                com.aurora.client.ui.component.TooltipPresenter.offer(bindCurrentServerBtn, bindTip,
                        bindCurrentServerBtn.getX(), bindCurrentServerBtn.getY(),
                        bindCurrentServerBtn.getWidth(), bindCurrentServerBtn.getHeight());
            } else if (bindCurrentServerBtn.isFocused()) {
                com.aurora.client.ui.component.TooltipPresenter.offerFocused(bindCurrentServerBtn, bindTip,
                        bindCurrentServerBtn.getX(), bindCurrentServerBtn.getY(),
                        bindCurrentServerBtn.getWidth(), bindCurrentServerBtn.getHeight());
            }
        }
        com.aurora.client.screen.setting.FeatureSetting.drawPendingTooltip(ctx, panelX, panelY, panelW, panelH);
        } finally {
            if (winPosed) ctx.pose().popMatrix();
        }
    }

    @Override
    public void removed() {
        super.removed();
    }
}
