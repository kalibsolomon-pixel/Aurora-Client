package com.aurora.client.memory;

import com.aurora.client.adapter.NativeUi;
import com.aurora.client.theme.ThemeManager;
import com.aurora.client.theme.ThemeToken;
import com.aurora.client.ui.component.Button;
import com.aurora.client.ui.component.ButtonWidget;
import com.aurora.client.ui.component.GlassSurface;
import com.aurora.client.ui.component.MaterialSurface;
import com.aurora.client.ui.component.ThemedScreen;
import com.aurora.client.ui.util.AuroraFontRenderer;
import com.aurora.client.ui.util.RenderUtil;
import com.aurora.client.ui.util.UiDensity;
import com.aurora.client.util.AuroraTheme;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

/**
 * Themed consent screen for downloading Aurora's managed LGPL FFmpeg build
 * (ADR 0012). Names the source, download size, license and destination folder
 * before any network request starts. On macOS, where BtbN publishes no build,
 * shows the Homebrew command instead and downloads nothing.
 */
public final class MemoryFfmpegScreen extends Screen implements ThemedScreen {
    private static final int LABEL_COL_W = 54;
    private static final int ROW_STEP = 13;

    private final Screen parent;
    private final Runnable onReady;
    private final MemoryFfmpegPlan.Platform platform;
    private final MemoryFfmpegPlan.Found existingInstall;
    private final String destinationPath;

    private int x, y, w, h;
    private boolean lastDownloading;

    public MemoryFfmpegScreen(Screen parent, Runnable onReady) {
        super(Component.literal(titleFor(MemoryFfmpeg.platform())));
        this.parent = parent;
        this.onReady = onReady;
        this.platform = MemoryFfmpeg.platform();
        this.existingInstall = MemoryFfmpeg.find();
        this.destinationPath = MemoryFfmpeg.managedDirectory().toAbsolutePath().normalize().toString();
    }

    private static String titleFor(MemoryFfmpegPlan.Platform platform) {
        if (MemoryFfmpegDownload.isActive()) return "Downloading FFmpeg";
        return platform.supportsDownload() ? "Download FFmpeg?" : "FFmpeg Required";
    }

    @Override public boolean parentGlassOnly() { return true; }

    @Override public boolean isPauseScreen() { return false; }

    /**
     * Accepts the consent prompt and begins the off-thread LGPL FFmpeg
     * download. Used by the Download button and acceptance probe.
     */
    public boolean acceptDownload() {
        if (!platform.supportsDownload() || MemoryFfmpegDownload.isActive()) {
            return false;
        }
        boolean started = MemoryFfmpegDownload.start(minecraft, () -> {
            if (minecraft != null && NativeUi.screen(minecraft) == this) {
                NativeUi.setScreen(minecraft, parent);
            }
            if (onReady != null) {
                onReady.run();
            }
        });
        if (started) {
            lastDownloading = true;
            rebuildWidgets();
        }
        return started;
    }

    @Override
    protected void init() {
        var frame = UiDensity.window(width, height);
        w = frame.width(); h = frame.height(); x = frame.x(); y = frame.y();
        int bh = UiDensity.HEADER_BUTTON_H;
        int bottom = y + h - UiDensity.FRAME_EDGE - bh;
        int right = x + w - UiDensity.FRAME_EDGE;
        boolean downloading = MemoryFfmpegDownload.isActive();
        lastDownloading = downloading;

        if (downloading) {
            int cancelW = Math.max(108, font.width("Cancel Download") + 24);
            int hideW = Math.max(56, font.width("Hide") + 22);
            addRenderableWidget(ButtonWidget.semantic(right - cancelW, bottom, cancelW, bh,
                    Component.literal("Cancel Download"),
                    "Stops the FFmpeg download and deletes partial files.",
                    () -> {
                        MemoryFfmpegDownload.cancel();
                        rebuildWidgets();
                    }));
            addRenderableWidget(ButtonWidget.semantic(right - cancelW - 6 - hideW, bottom, hideW, bh,
                    Component.literal("Hide"),
                    "Closes this window while FFmpeg finishes downloading in the background.",
                    this::onClose));
        } else if (platform.supportsDownload()) {
            int dlW = Math.max(84, font.width("Download") + 24);
            int cancelW = Math.max(64, font.width("Cancel") + 22);
            addRenderableWidget(ButtonWidget.semantic(right - dlW, bottom, dlW, bh,
                    Component.literal("Download"),
                    "Downloads the LGPL FFmpeg build from BtbN FFmpeg-Builds into aurora/ffmpeg.",
                    this::acceptDownload)
                    .glassStyle(Button.GlassStyle.STAINED).primary(true));
            addRenderableWidget(ButtonWidget.semantic(right - dlW - 6 - cancelW, bottom, cancelW, bh,
                    Component.literal("Cancel"),
                    "Close without downloading FFmpeg.",
                    this::onClose));
        } else {
            int closeW = Math.max(64, font.width("Close") + 22);
            addRenderableWidget(ButtonWidget.semantic(right - closeW, bottom, closeW, bh,
                    Component.literal("Close"),
                    "Return without downloading FFmpeg.",
                    this::onClose)
                    .glassStyle(Button.GlassStyle.STAINED).primary(true));
        }
    }

    @Override
    public void tick() {
        super.tick();
        boolean downloading = MemoryFfmpegDownload.isActive();
        if (downloading != lastDownloading) {
            lastDownloading = downloading;
            rebuildWidgets();
        }
    }

    @Override
    public void extractRenderState(GuiGraphicsExtractor g, int mx, int my, float delta) {
        int radius = AuroraTheme.RADIUS;
        int edge = UiDensity.TITLE_X;
        int innerW = Math.max(1, w - 2 * edge);
        GlassSurface.window(g, x, y, w, h, radius, MaterialSurface.frameInset(radius), width, height);

        String heading = MemoryFfmpegDownload.isActive()
                ? "Downloading FFmpeg"
                : (platform.supportsDownload() ? "Download FFmpeg?" : "FFmpeg Required");
        g.text(font, AuroraFontRenderer.role(heading, AuroraFontRenderer.Role.TITLE), x + edge,
                AuroraFontRenderer.roleTextY(font, y + UiDensity.HEADER_TOP, UiDensity.TOOL, AuroraFontRenderer.Role.TITLE),
                ThemeManager.color(ThemeToken.ON_SURFACE), false);

        int primary = ThemeManager.color(ThemeToken.ON_SURFACE);
        int secondary = ThemeManager.color(ThemeToken.ON_BACKGROUND_SECONDARY);
        int muted = ThemeManager.color(ThemeToken.ON_BACKGROUND_MUTED);
        int lineY = y + UiDensity.HEADER + 8;
        int footerLimit = y + h - UiDensity.FRAME_EDGE - UiDensity.HEADER_BUTTON_H - 8;

        if (platform.supportsDownload()) {
            String intro = existingInstall != null && existingInstall.source() != MemoryFfmpegPlan.Source.MANAGED
                    ? "FFmpeg is already available (" + existingInstall.source().label
                            + "). You can still download Aurora's managed copy into your game folder."
                    : "MP4, WebM and GIF exports need FFmpeg. Aurora can download a standalone build into your game folder, or you can export PNG frames without it.";
            lineY = drawWrapped(g, intro, x + edge, lineY, innerW, footerLimit, secondary);
            lineY += 6;

            int valueX = x + edge + LABEL_COL_W;
            int valueW = Math.max(24, innerW - LABEL_COL_W);
            lineY = drawMetaRow(g, "Source", MemoryFfmpegPlan.SOURCE_NAME, x + edge, valueX, lineY, valueW, footerLimit, muted, primary, false);
            lineY = drawMetaRow(g, "Archive", platform.assetName, x + edge, valueX, lineY, valueW, footerLimit, muted, secondary, false);
            lineY = drawMetaRow(g, "Size", platform.approxSizeLabel, x + edge, valueX, lineY, valueW, footerLimit, muted, primary, false);
            lineY = drawMetaRow(g, "License", MemoryFfmpegPlan.LICENSE_DETAIL, x + edge, valueX, lineY, valueW, footerLimit, muted, secondary, false);
            lineY = drawMetaRow(g, "Folder", destinationPath, x + edge, valueX, lineY, valueW, footerLimit, muted, secondary, true);

            MemoryFfmpegDownload.Progress dl = MemoryFfmpegDownload.progress();
            if (dl.phase().active() || dl.phase() == MemoryFfmpegDownload.Phase.FAILED
                    || dl.phase() == MemoryFfmpegDownload.Phase.CANCELLED) {
                int statusY = Math.min(lineY + 6, footerLimit - 20);
                String status = dl.detail() != null && !dl.detail().isEmpty() ? dl.detail() : "";
                if (!status.isEmpty() && statusY + 9 <= footerLimit) {
                    int statusColor = dl.phase() == MemoryFfmpegDownload.Phase.FAILED
                            ? ThemeManager.color(ThemeToken.SEMANTIC_ERROR) : secondary;
                    g.text(font, AuroraFontRenderer.ellipsize(font, status, innerW, 1),
                            x + edge, statusY, statusColor, false);
                }
                if (dl.phase().active() && statusY + 18 <= footerLimit) {
                    int barY = statusY + 12;
                    int barH = 5;
                    int barR = Math.round(AuroraTheme.RADIUS_SMALL);
                    RenderUtil.drawRoundedRectAA(g, x + edge, barY, innerW, barH, barR,
                            ThemeManager.color(ThemeToken.SURFACE_INSET));
                    int pct = dl.percent();
                    int fillW = pct >= 0
                            ? Math.max(barH, (int) Math.round(innerW * (pct / 100.0)))
                            : Math.max(barH, innerW / 4);
                    fillW = Math.min(innerW, fillW);
                    if (pct > 0 || dl.phase() != MemoryFfmpegDownload.Phase.CHECKING) {
                        RenderUtil.drawRoundedRectAA(g, x + edge, barY, fillW, barH, barR,
                                ThemeManager.color(ThemeToken.ACCENT));
                    }
                }
            }
        } else if (platform.isMacOs()) {
            String intro = "MP4, WebM and GIF exports need FFmpeg. BtbN does not publish macOS builds, so install FFmpeg with Homebrew instead:";
            lineY = drawWrapped(g, intro, x + edge, lineY, innerW, footerLimit, secondary);
            lineY += 8;

            int boxH = 22;
            if (lineY + boxH <= footerLimit) {
                int boxR = Math.round(AuroraTheme.RADIUS_SMALL);
                RenderUtil.drawRoundedRectAA(g, x + edge, lineY, innerW, boxH, boxR,
                        ThemeManager.color(ThemeToken.SURFACE_INSET));
                RenderUtil.drawRoundedOutlineAA(g, x + edge, lineY, innerW, boxH, boxR, 1f,
                        ThemeManager.color(ThemeToken.MATERIAL_BORDER));
                g.text(font, MemoryFfmpegPlan.MACOS_INSTALL_COMMAND, x + edge + 8, lineY + 7, primary, false);
                lineY += boxH + 10;
            }

            String after = "Once installed, Aurora finds FFmpeg automatically in /opt/homebrew/bin or /usr/local/bin. PNG frames work without FFmpeg.";
            drawWrapped(g, after, x + edge, lineY, innerW, footerLimit, secondary);
        } else {
            String intro = "MP4, WebM and GIF exports need FFmpeg. Aurora has no automatic download for this platform. "
                    + "Install FFmpeg and add it to your PATH, or export PNG frames without it.";
            drawWrapped(g, intro, x + edge, lineY, innerW, footerLimit, secondary);
        }

        super.extractRenderState(g, mx, my, delta);
    }

    private int drawWrapped(GuiGraphicsExtractor g, String text, int left, int top,
                            int maxW, int bottomLimit, int color) {
        int lineY = top;
        for (var line : font.split(Component.literal(text), Math.max(1, maxW))) {
            if (lineY + 9 > bottomLimit) break;
            g.text(font, line, left, lineY, color, false);
            lineY += 11;
        }
        return lineY;
    }

    private int drawMetaRow(GuiGraphicsExtractor g, String label, String value, int labelX, int valueX,
                            int top, int valueW, int bottomLimit, int labelColor, int valueColor, boolean keepTail) {
        if (top + 9 > bottomLimit) return top;
        g.text(font, label, labelX, top, labelColor, false);
        String raw = value == null ? "" : value;
        String fitted = keepTail ? fitPathTail(raw, valueW) : AuroraFontRenderer.ellipsize(font, raw, valueW, 1);
        g.text(font, fitted, valueX, top, valueColor, false);
        return top + ROW_STEP;
    }

    /** Preserves the trailing {@code aurora/ffmpeg} segments when a deeply nested game path overflows. */
    private String fitPathTail(String path, int maxW) {
        if (font.width(path) <= maxW) return path;
        String ellipsis = "…";
        int ellipsisW = font.width(ellipsis);
        if (ellipsisW >= maxW) return "";
        int i = path.length();
        while (i > 0) {
            int prev = path.offsetByCodePoints(i, -1);
            if (ellipsisW + font.width(path.substring(prev)) > maxW) break;
            i = prev;
        }
        // Prefer starting right at a path separator when one fits nearby.
        int sep = Math.max(path.indexOf('/', i), path.indexOf('\\', i));
        if (sep >= i && sep < path.length() - 1) i = sep;
        return ellipsis + path.substring(i);
    }

    @Override
    public void onClose() {
        NativeUi.setScreen(minecraft, parent);
    }
}
