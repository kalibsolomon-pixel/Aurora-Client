package com.aurora.client.ui.component;

import com.aurora.client.adapter.NativeUi;
import com.aurora.client.config.AuroraConfig;
import com.aurora.client.diagnostics.DiagnosticsReport;
import com.aurora.client.health.CrashAttribution;
import com.aurora.client.health.CrashQuarantine;
import com.aurora.client.screen.AuroraTitleScreen;
import com.aurora.client.screen.FeatureMetadata;
import com.aurora.client.screen.FeatureRegistry;
import com.aurora.client.screen.IconCatalog;
import com.aurora.client.theme.ThemeManager;
import com.aurora.client.theme.ThemeToken;
import com.aurora.client.ui.util.AuroraFontRenderer;
import com.aurora.client.ui.util.MaterialIconRenderer;
import com.aurora.client.ui.util.RenderUtil;
import com.aurora.client.ui.util.WordWrap;
import com.aurora.client.util.AuroraTheme;
import com.mojang.blaze3d.platform.InputConstants;
import net.fabricmc.fabric.api.client.screen.v1.ScreenEvents;
import net.fabricmc.fabric.api.client.screen.v1.ScreenKeyboardEvents;
import net.fabricmc.fabric.api.client.screen.v1.ScreenMouseEvents;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.Component;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/**
 * Persistent title-screen crash notice card (2026-12-06, Q7 / Q19 / Q21 / Q22).
 *
 * <p>Attaches to both {@link AuroraTitleScreen} and vanilla {@link TitleScreen}
 * via Fabric's {@link ScreenEvents}, so the notice still appears even when
 * {@code custom_title} itself is disabled or crash-quarantined. Stays visible
 * until dismissed via <b>OK</b>, <b>Turn back on</b>, or Escape.
 *
 * <ul>
 *   <li>Pinned to one feature: names the feature, the plain-English exception +
 *       hook reason, states that it was turned off, and offers <b>OK</b>,
 *       <b>Turn back on</b>, and <b>Open crash report</b>.</li>
 *   <li>Ambiguous / shared Aurora code: names no feature, disables nothing,
 *       and offers <b>OK</b>, <b>Open crash report</b>, and
 *       <b>Copy diagnostics</b>.</li>
 * </ul>
 */
public final class CrashNoticeOverlay {
    private static final int PAD = 14;
    private static final int BTN_H = 20;
    private static final int BTN_GAP = 6;
    private static final int MAX_CARD_W = 340;
    private static final int MIN_CARD_W = 200;
    private static final String WARNING_GLYPH = IconCatalog.glyph("warning");

    private static final Toast FEEDBACK_TOAST = new Toast();
    private static long feedbackToastUntilMs;
    private static boolean registered;
    private static int focusedIndex = 0;

    private CrashNoticeOverlay() {}

    private record ActionButton(String label, boolean primary, boolean enabled, Runnable onPress,
                                int x, int y, int w, int h) {
        boolean contains(double mx, double my) {
            return enabled && mx >= x && mx < x + w && my >= y && my < y + h;
        }
    }

    private record CardLayout(int x, int y, int w, int h, String title, List<String> bodyLines,
                              List<ActionButton> buttons) {}

    public static void register() {
        if (registered) return;
        registered = true;

        ScreenEvents.AFTER_INIT.register((client, screen, scaledWidth, scaledHeight) -> {
            if (!(screen instanceof AuroraTitleScreen) && !(screen instanceof TitleScreen)) return;
            focusedIndex = 0;

            com.aurora.client.adapter.NativeGui.afterExtract(screen, (s, graphics, mouseX, mouseY, tickDelta) ->
                    render(client, s, graphics, mouseX, mouseY));

            ScreenMouseEvents.allowMouseClick(screen).register((s, event) ->
                    onMouseClick(client, s, event));

            ScreenKeyboardEvents.allowKeyPress(screen).register((s, event) ->
                    onKeyPress(client, s, event));
        });
    }

    private static void render(Minecraft mc, Screen screen, GuiGraphicsExtractor ctx, int mouseX, int mouseY) {
        CrashQuarantine.SuspectRecord notice = CrashQuarantine.pendingNotice();
        boolean toastActive = System.currentTimeMillis() < feedbackToastUntilMs;
        if (notice == null && !toastActive) return;
        ctx.nextStratum();
        if (notice != null) {
            CardLayout layout = layout(mc, screen, notice);
            // Dimmed scrim over the title screen while the persistent notice is open.
            int scrim = ThemeManager.withAlpha(ThemeManager.color(ThemeToken.OVERLAY_DIM), 148);
            ctx.fill(0, 0, screen.width, screen.height, scrim);

            int radius = Math.round(AuroraTheme.RADIUS_LARGE);
            // The window face tints with WINDOW_FILL, whose alpha is Background Opacity, and with no
            // world loaded there is no glass behind it (rule 5): an opaque panel goes underneath so
            // the menu never shows through the notice (3.11.0 release check, 2026-12-07).
            RenderUtil.drawRoundedRectAA(ctx, layout.x(), layout.y(), layout.w(), layout.h(), radius,
                    ThemeManager.withAlpha(MaterialSurface.color(ThemeToken.MATERIAL_PANEL), 255));
            MaterialSurface.overlayFace(ctx, layout.x(), layout.y(), layout.w(), layout.h(), radius, PAD, 1f);

            Font font = mc.font;
            int contentX = layout.x() + PAD;
            int titleY = layout.y() + PAD;
            MaterialIconRenderer.drawIcon(ctx, font, WARNING_GLYPH,
                    contentX + 6f, titleY + font.lineHeight / 2f, 12f,
                    ThemeManager.color(ThemeToken.STATUS_WARNING));
            ctx.text(font, AuroraFontRenderer.role(layout.title(), AuroraFontRenderer.Role.HEADING),
                    contentX + 16, titleY, MaterialSurface.color(ThemeToken.ON_BACKGROUND), false);

            int linePitch = AuroraFontRenderer.linePitch(font);
            int bodyY = titleY + linePitch + 6;
            int bodyColor = MaterialSurface.color(ThemeToken.ON_BACKGROUND_SECONDARY);
            for (String line : layout.bodyLines()) {
                ctx.text(font, line, contentX, bodyY, bodyColor, false);
                bodyY += linePitch;
            }

            int btnRadius = Math.round(AuroraTheme.RADIUS_SMALL);
            int focusIdx = clampFocus(layout.buttons().size());
            for (int i = 0; i < layout.buttons().size(); i++) {
                ActionButton btn = layout.buttons().get(i);
                boolean hovered = btn.contains(mouseX, mouseY);
                boolean focused = i == focusIdx;
                drawButton(ctx, font, btn, hovered, focused, btnRadius);
            }
        }
        if (toastActive) {
            FEEDBACK_TOAST.render(ctx, mc.font, screen.width, screen.height, Math.round(AuroraTheme.RADIUS_SMALL));
        }
    }

    private static void drawButton(GuiGraphicsExtractor ctx, Font font, ActionButton btn,
                                   boolean hovered, boolean focused, int radius) {
        // The shared opaque control faces (raised, glazed primary), like every other Aurora button.
        MaterialSurface.control(ctx, btn.x(), btn.y(), btn.w(), btn.h(), radius,
                false, !btn.enabled(), btn.primary(), hovered ? 1f : 0f, 0f);
        int fg = !btn.enabled() ? MaterialSurface.color(ThemeToken.ON_BACKGROUND_MUTED)
                : btn.primary() ? ThemeManager.color(ThemeToken.ON_ACTION)
                : ThemeManager.color(ThemeToken.MATERIAL_TEXT);
        // Keyboard focus is the accent ring (glass rule 9), never a tint.
        if (focused) RenderUtil.drawRoundedOutlineAA(ctx, btn.x() - 2, btn.y() - 2, btn.w() + 4, btn.h() + 4,
                MaterialSurface.outsetRadius(radius, 2), 1f, ThemeManager.color(ThemeToken.ACCENT));
        int textY = AuroraFontRenderer.textY(font, btn.y(), btn.h());
        AuroraFontRenderer.drawCentered(ctx, font, Component.literal(btn.label()),
                btn.x() + btn.w() / 2, textY, fg);
    }

    private static boolean onMouseClick(Minecraft mc, Screen screen, MouseButtonEvent event) {
        CrashQuarantine.SuspectRecord notice = CrashQuarantine.pendingNotice();
        if (notice == null) return true;
        if (event.button() == InputConstants.MOUSE_BUTTON_LEFT) {
            CardLayout layout = layout(mc, screen, notice);
            for (int i = 0; i < layout.buttons().size(); i++) {
                ActionButton btn = layout.buttons().get(i);
                if (btn.contains(event.x(), event.y())) {
                    focusedIndex = i;
                    btn.onPress().run();
                    return false;
                }
            }
        }
        // Modal card: consume clicks behind it so title buttons aren't triggered accidentally.
        return false;
    }

    private static boolean onKeyPress(Minecraft mc, Screen screen, KeyEvent event) {
        CrashQuarantine.SuspectRecord notice = CrashQuarantine.pendingNotice();
        if (notice == null) return true;
        int key = event.key();
        CardLayout layout = layout(mc, screen, notice);
        int count = layout.buttons().size();
        if (count == 0) return false;

        if (key == InputConstants.KEY_ESCAPE) {
            CrashQuarantine.dismissNotice();
            return false;
        }
        if (key == InputConstants.KEY_TAB || key == InputConstants.KEY_RIGHT || key == InputConstants.KEY_LEFT) {
            boolean reverse = key == InputConstants.KEY_LEFT || (key == InputConstants.KEY_TAB && event.hasShiftDown());
            int next = clampFocus(count);
            for (int step = 0; step < count; step++) {
                next = (next + (reverse ? count - 1 : 1)) % count;
                if (layout.buttons().get(next).enabled()) break;
            }
            focusedIndex = next;
            return false;
        }
        if (key == InputConstants.KEY_RETURN || key == InputConstants.KEY_NUMPADENTER || key == InputConstants.KEY_SPACE) {
            ActionButton active = layout.buttons().get(clampFocus(count));
            if (active.enabled()) active.onPress().run();
            return false;
        }
        return false;
    }

    private static int clampFocus(int count) {
        if (count <= 0) return 0;
        if (focusedIndex < 0 || focusedIndex >= count) focusedIndex = 0;
        return focusedIndex;
    }

    private static CardLayout layout(Minecraft mc, Screen screen, CrashQuarantine.SuspectRecord notice) {
        Font font = mc.font;
        int cardW = Math.min(MAX_CARD_W, Math.max(MIN_CARD_W, screen.width - 24));
        int innerW = Math.max(64, cardW - 2 * PAD);

        String rawTitle = notice.isPinned()
                ? "Feature turned off after a crash"
                : "Aurora was involved in your last crash";
        String title = AuroraFontRenderer.ellipsizeRole(font, rawTitle, Math.max(16, innerW - 18), AuroraFontRenderer.Role.HEADING);

        String body;
        if (notice.isPinned()) {
            body = CrashAttribution.noticeMessage(notice);
        } else {
            String ex = notice.exceptionName();
            body = (ex != null && !ex.isBlank())
                    ? "Multiple features or shared Aurora code appeared in the stack (" + ex + "), so nothing was turned off."
                    : "Multiple features or shared Aurora code appeared in the stack, so nothing was turned off.";
        }
        List<String> bodyLines = WordWrap.lines(body, innerW, 5, font::width);

        Path reportTarget = resolveCrashReportPath(mc, notice);
        List<ButtonSpec> specs = new ArrayList<>(3);
        specs.add(new ButtonSpec("OK", true, true, CrashQuarantine::dismissNotice));
        if (notice.isPinned()) {
            specs.add(new ButtonSpec("Turn back on", false, true, () -> turnFeatureBackOn(mc, screen, notice)));
            specs.add(new ButtonSpec("Open crash report", false, reportTarget != null,
                    () -> openCrashReport(reportTarget)));
        } else {
            specs.add(new ButtonSpec("Open crash report", false, reportTarget != null,
                    () -> openCrashReport(reportTarget)));
            specs.add(new ButtonSpec("Copy diagnostics", false, true, CrashNoticeOverlay::copyDiagnostics));
        }

        // Flow buttons across rows without overflowing innerW at narrow viewports.
        List<List<ButtonSpec>> rows = new ArrayList<>();
        List<ButtonSpec> currentRow = new ArrayList<>();
        int rowW = 0;
        for (ButtonSpec spec : specs) {
            int bw = Math.min(innerW, Math.max(48, font.width(spec.label()) + 16));
            int needed = currentRow.isEmpty() ? bw : rowW + BTN_GAP + bw;
            if (!currentRow.isEmpty() && needed > innerW) {
                rows.add(currentRow);
                currentRow = new ArrayList<>();
                rowW = 0;
            }
            currentRow.add(spec);
            rowW = currentRow.size() == 1 ? bw : rowW + BTN_GAP + bw;
        }
        if (!currentRow.isEmpty()) rows.add(currentRow);

        int linePitch = AuroraFontRenderer.linePitch(font);
        int textBlockH = linePitch + 6 + bodyLines.size() * linePitch;
        int buttonsH = rows.size() * BTN_H + Math.max(0, rows.size() - 1) * BTN_GAP;
        int cardH = PAD + textBlockH + 12 + buttonsH + PAD;
        int cardX = (screen.width - cardW) / 2;
        int cardY = Math.max(8, (screen.height - cardH) / 2);

        List<ActionButton> positioned = new ArrayList<>(specs.size());
        int btnY = cardY + PAD + textBlockH + 12;
        for (List<ButtonSpec> row : rows) {
            int totalW = 0;
            int[] widths = new int[row.size()];
            for (int i = 0; i < row.size(); i++) {
                widths[i] = Math.min(innerW, Math.max(48, font.width(row.get(i).label()) + 16));
                totalW += widths[i] + (i > 0 ? BTN_GAP : 0);
            }
            int bx = cardX + cardW - PAD - totalW;
            for (int i = 0; i < row.size(); i++) {
                ButtonSpec s = row.get(i);
                positioned.add(new ActionButton(s.label(), s.primary(), s.enabled(), s.onPress(),
                        bx, btnY, widths[i], BTN_H));
                bx += widths[i] + BTN_GAP;
            }
            btnY += BTN_H + BTN_GAP;
        }
        return new CardLayout(cardX, cardY, cardW, cardH, title, bodyLines, positioned);
    }

    private record ButtonSpec(String label, boolean primary, boolean enabled, Runnable onPress) {}

    private static Path resolveCrashReportPath(Minecraft mc, CrashQuarantine.SuspectRecord notice) {
        if (notice.crashReportPath() != null && !notice.crashReportPath().isBlank()) {
            try {
                Path exact = Path.of(notice.crashReportPath());
                if (Files.exists(exact)) return exact;
            } catch (Exception ignored) {}
        }
        if (mc != null && mc.gameDirectory != null) {
            Path dir = mc.gameDirectory.toPath().resolve("crash-reports");
            if (Files.exists(dir)) return dir;
        }
        return null;
    }

    private static void flashToast(String message, long durationMs) {
        FEEDBACK_TOAST.flash(message, durationMs);
        feedbackToastUntilMs = System.currentTimeMillis() + durationMs;
    }

    private static void openCrashReport(Path target) {
        if (target == null) {
            flashToast("Crash report file not found", 2000L);
            return;
        }
        NativeUi.openPath(target);
    }

    private static void copyDiagnostics() {
        if (DiagnosticsReport.copyNow()) {
            flashToast("Aurora diagnostics copied", 2200L);
        } else {
            flashToast("Could not copy diagnostics", 2200L);
        }
    }

    private static FeatureMetadata findFeature(String id) {
        for (FeatureMetadata m : FeatureRegistry.all()) {
            if (id.equals(m.id)) return m;
        }
        return null;
    }

    private static void turnFeatureBackOn(Minecraft mc, Screen currentScreen, CrashQuarantine.SuspectRecord notice) {
        String id = notice.featureId();
        CrashQuarantine.unquarantine(id, AuroraConfig.get());
        FeatureMetadata meta = findFeature(id);
        if (meta != null && !meta.isEnabled()) {
            meta.setEnabled(true);
            AuroraConfig.save();
        }
        String label = notice.featureName() != null && !notice.featureName().isBlank() ? notice.featureName() : id;
        flashToast("Turned " + label + " back on", 2200L);
        if ("custom_title".equals(id) && AuroraConfig.get().customTitleScreen && currentScreen instanceof TitleScreen) {
            NativeUi.setScreen(mc, new AuroraTitleScreen());
        }
    }
}
