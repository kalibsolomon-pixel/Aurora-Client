package com.aurora.client.screen;

import com.aurora.client.adapter.NativeUi;
import com.aurora.client.config.AuroraConfig;
import com.aurora.client.config.TitleBackdrop;
import net.minecraft.resources.Identifier;
import com.aurora.client.theme.ThemeManager;
import com.aurora.client.theme.ThemeToken;
import com.aurora.client.ui.component.ButtonWidget;
import com.aurora.client.ui.component.IconButton;
import com.aurora.client.ui.component.MaterialSurface;
import com.aurora.client.ui.component.ThemedScreen;
import com.aurora.client.ui.util.AuroraBrand;
import com.aurora.client.ui.util.AuroraFontRenderer;
import com.aurora.client.ui.util.MaterialIconRenderer;
import com.aurora.client.ui.util.MenuAtmosphere;
import com.aurora.client.ui.util.MenuComposition;
import com.aurora.client.ui.util.RenderUtil;
import com.aurora.client.ui.util.UiDensity;
import com.aurora.client.util.AuroraAnim;
import com.aurora.client.util.ModInfo;
import com.mojang.blaze3d.platform.InputConstants;
import com.mojang.realmsclient.RealmsMainScreen;
import net.minecraft.SharedConstants;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.AbstractButton;
import net.minecraft.client.gui.components.PlayerFaceExtractor;
import net.minecraft.client.gui.components.PlayerSkinWidget;
import com.aurora.client.ui.component.TooltipPresenter;
import net.minecraft.client.gui.narration.NarrationElementOutput;
import net.minecraft.client.gui.screens.CreditsAndAttributionScreen;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.multiplayer.JoinMultiplayerScreen;
import net.minecraft.client.gui.screens.worldselection.SelectWorldScreen;
import net.minecraft.client.input.InputWithModifiers;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.client.model.geom.EntityModelSet;
import net.minecraft.client.renderer.Panorama;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.FontDescription;
import net.minecraft.network.chat.Style;
import net.minecraft.resources.Identifier;
import net.minecraft.util.FormattedCharSequence;
import net.minecraft.world.entity.player.PlayerSkin;

import java.util.List;
import java.util.function.Supplier;

/**
 * Aurora's main menu (redesigned after OneClient's, owner 2026-11-12): the
 * mark and wordmark over Singleplayer, Multiplayer and Realms, with Settings
 * (Minecraft's options) and Mods (Mod Menu) side by side; the player model and
 * account card on the right; Aurora, Fullscreen and Quit at the top right;
 * an animated gradient behind it all ({@link MenuAtmosphere}).
 *
 * <p>Geometry is {@link MenuComposition}'s. Nothing here talks to the network:
 * the skin comes through Minecraft's own skin lookup for the signed-in
 * profile. The account card is In-Game Account Switcher's entry point when
 * IAS is installed ({@link AuroraAccountSwitcherApi}); IAS does the signing in
 * and Aurora never sees an account. Without IAS the card only shows the
 * current account.
 */
public class AuroraTitleScreen extends Screen implements ThemedScreen {
    private static final Style WORDMARK = Style.EMPTY.withFont(
            new FontDescription.Resource(Identifier.fromNamespaceAndPath("aurora", "wordmark")));
    private static final Style WORDMARK_SDF = Style.EMPTY.withFont(
            new FontDescription.Resource(Identifier.fromNamespaceAndPath("aurora", "wordmark_sdf")));
    private static final String WORDMARK_TEXT = "AURORA";
    private static final int WORDMARK_TRACKING = 3;
    private static final Component SWITCHER_NOTE = Component.translatable("aurora.title.account_switcher_missing");
    private static final Component COPYRIGHT = Component.translatable("title.credits");
    private static final int DROPDOWN_MIN_WIDTH = 170, DROPDOWN_ROW = 22, DROPDOWN_PAD = 6;

    private MenuComposition.Layout composition;
    private final MenuAtmosphere atmosphere = new MenuAtmosphere();
    private final Panorama panorama = new Panorama();
    private TitleScenes scenes;
    private Supplier<PlayerSkin> skin;
    private AccountCard account;
    private boolean accountOpen;
    /** In-Game Account Switcher is installed: the card opens its account list instead of the dropdown. */
    private boolean switcher;
    /** Reload-screen mods can open or resize the menu before ModelManager finishes baking EntityModelSet. */
    private boolean waitingForResources;
    private EntityModelSet failedModels;
    // Text fitted once per layout and text style (overflow rule; no per-frame measuring).
    private FormattedCharSequence[] wordmarkGlyphs;
    private int[] wordmarkAdvances;
    private int wordmarkWidth;
    private List<FormattedCharSequence> noteLines = List.of();
    private String versionText = "", copyrightText = "";
    private int fittedKey = Integer.MIN_VALUE;
    private final FittedText cardName = new FittedText(), dropdownName = new FittedText();

    public AuroraTitleScreen() {
        super(Component.translatable("aurora.title"));
    }

    @Override
    protected void init() {
        EntityModelSet models = this.minecraft.getEntityModels();
        boolean modelsReady = this.minecraft.isGameLoadFinished()
                && models != null && models != EntityModelSet.EMPTY && models != failedModels;
        waitingForResources = !modelsReady;
        boolean memory = com.aurora.client.config.AuroraConfig.get().memoryEnabled;
        composition = MenuComposition.layout(this.width, this.height, memory ? 4 : 3);
        accountOpen = false;
        accountMotion.reset();
        fittedKey = Integer.MIN_VALUE;
        boolean online = this.minecraft.allowsMultiplayer();
        Component offline = online ? null : Component.translatable("title.multiplayer.disabled");

        addCard(0, Component.translatable("aurora.button.singleplayer"), "person",
                "Browse and play singleplayer worlds.",
                () -> NativeUi.setScreen(this.minecraft, new SelectWorldScreen(this)));
        ButtonWidget multiplayer = addCard(1, Component.translatable("aurora.button.multiplayer"), "group",
                "Browse multiplayer servers.",
                () -> NativeUi.setScreen(this.minecraft, new JoinMultiplayerScreen(this)));
        ButtonWidget realms = addCard(2, Component.translatable("menu.online"), "language",
                "Open Minecraft Realms.",
                () -> NativeUi.setScreen(this.minecraft, new RealmsMainScreen(this)));
        for (ButtonWidget gated : new ButtonWidget[]{multiplayer, realms}) {
            gated.active = online;
            gated.tooltip(offline);
        }
        ButtonWidget settings = addCard(3, Component.translatable("aurora.button.settings"), "settings",
                "Open Minecraft's options.",
                () -> NativeUi.setScreen(this.minecraft, NativeUi.optionsScreen(this.minecraft, this)));
        if (AuroraModMenuApi.available()) {
            addCard(4, Component.translatable("aurora.button.mods"), "extension",
                    "Open Mod Menu's list of installed mods.",
                    () -> {
                        Screen list = AuroraModMenuApi.open(this);
                        if (list != null) NativeUi.setScreen(this.minecraft, list);
                    });
        } else {
            // Without Mod Menu there is no Mods card at all (2026-11-14): a permanently disabled
            // card read as broken. Settings spans the pair's row.
            var pair = composition.card(4);
            settings.setWidth(pair.x() + pair.width() - settings.getX());
        }

        var aurora = composition.icon(0);
        addRenderableWidget(IconButton.brand(aurora.x(), aurora.y(), aurora.width(), Component.translatable("aurora.button.aurora_settings"),
                () -> NativeUi.setScreen(this.minecraft, AuroraScreen.create())));
        int slot = 1;
        if (memory) {
            var library = composition.icon(slot++);
            addRenderableWidget(IconButton.glyph(library.x(), library.y(), library.width(), Component.literal("Memories"),
                    () -> com.aurora.client.screen.IconCatalog.glyph("video_library"),
                    () -> NativeUi.setScreen(this.minecraft, new com.aurora.client.memory.MemoryLibraryScreen(this))));
        }
        var fullscreen = composition.icon(slot++);
        addRenderableWidget(IconButton.glyph(fullscreen.x(), fullscreen.y(), fullscreen.width(),
                Component.translatable("options.fullscreen"),
                () -> com.aurora.client.screen.IconCatalog.glyph(
                        this.minecraft.options.fullscreen().get() ? "fullscreen_exit" : "fullscreen"),
                this::toggleFullscreen));
        var quit = composition.icon(slot);
        addRenderableWidget(IconButton.glyph(quit.x(), quit.y(), quit.width(), Component.translatable("menu.quit"),
                () -> com.aurora.client.screen.IconCatalog.glyph("power_settings_new"), () -> this.minecraft.stop()));

        // Without blocking on the session server (ADR 0009): until the profile
        // arrives the model shows the session's default skin, then rebuilds.
        Supplier<PlayerSkin> realSkin = this.minecraft.getSkinManager().createLookup(com.aurora.client.util.ProfileWait.gameProfile(this.minecraft,
                () -> { if (NativeUi.screen(this.minecraft) == this) rebuildWidgets(); }), false);
        skin = () -> com.aurora.client.util.StreamerMode.hideOwnSkin()
                ? net.minecraft.client.resources.DefaultPlayerSkin.getDefaultSkin()
                : realSkin.get();
        var model = composition.model();
        if (model.width() > 0 && !waitingForResources) {
            try {
                PlayerSkinWidget figure = new PlayerSkinWidget(model.width(), model.height(), models, skin);
                figure.setPosition(model.x(), model.y());
                addRenderableWidget(figure);
                failedModels = null;
            } catch (IllegalArgumentException missingModelLayer) {
                // RRLS can finish game load before ModelManager finishes baking EntityModelSet.
                failedModels = models;
                waitingForResources = true;
            }
        }
        var card = composition.account();
        switcher = AuroraAccountSwitcherApi.available();
        account = card.width() > 0 ? addRenderableWidget(new AccountCard(card, composition.compact())) : null;

        Font font = this.font;
        int lineY = this.height - MenuComposition.MARGIN - font.lineHeight + 1;
        int half = Math.max(0, (this.width - 3 * MenuComposition.MARGIN) / 2);
        int copyrightWidth = Math.min(half, font.width(AuroraFontRenderer.caption(COPYRIGHT.getString())));
        addRenderableWidget(new TextLink(this.width - MenuComposition.MARGIN - copyrightWidth, lineY - 1,
                copyrightWidth, font.lineHeight + 2, COPYRIGHT,
                () -> NativeUi.setScreen(this.minecraft, new CreditsAndAttributionScreen(this))));
    }

    @Override
    public void tick() {
        super.tick();
        if (waitingForResources && this.minecraft.isGameLoadFinished()) {
            EntityModelSet models = this.minecraft.getEntityModels();
            if (models != null && models != EntityModelSet.EMPTY && models != failedModels) {
                rebuildWidgets();
            }
        }
    }

    private ButtonWidget addCard(int index, Component label, String icon, String description, Runnable onPress) {
        // Vanilla-backed semantic button: vanilla keeps pointer, keyboard, focus and the click sound.
        var bounds = composition.card(index);
        ButtonWidget btn = ButtonWidget.semantic(bounds.x(), bounds.y(), bounds.width(), bounds.height(), label, description, onPress);
        // Singleplayer remains available even when the account is offline.
        btn.primary(index == 0);
        btn.icon(com.aurora.client.screen.IconCatalog.glyph(icon));
        this.addRenderableWidget(btn);
        return btn;
    }

    private void toggleFullscreen() {
        var option = this.minecraft.options.fullscreen();
        option.set(!option.get()); // the video settings' path: the option's callback resizes the window
        this.minecraft.options.save();
    }

    /** Re-fits the text that depends on the layout and the text options. */
    private void fitText() {
        int key = AuroraFontRenderer.styleKey() * 31 + this.width;
        if (key == fittedKey) return;
        fittedKey = key;
        wordmarkGlyphs = new FormattedCharSequence[WORDMARK_TEXT.length()];
        wordmarkAdvances = new int[WORDMARK_TEXT.length()];
        wordmarkWidth = 0;
        Style wordmarkStyle = AuroraFontRenderer.getActiveStyle() != null
                && com.aurora.client.ui.text.SdfTextSupport.resolveSdfStyle()
                ? WORDMARK_SDF : WORDMARK;
        for (int i = 0; i < WORDMARK_TEXT.length(); i++) {
            // An explicit font: the text options never re-case or re-face the wordmark.
            wordmarkGlyphs[i] = Component.literal(WORDMARK_TEXT.substring(i, i + 1)).withStyle(wordmarkStyle).getVisualOrderText();
            wordmarkAdvances[i] = this.font.width(wordmarkGlyphs[i]);
            wordmarkWidth += wordmarkAdvances[i] + (i > 0 ? WORDMARK_TRACKING : 0);
        }
        int half = Math.max(0, (this.width - 3 * MenuComposition.MARGIN) / 2);
        String version = "Aurora " + ModInfo.version() + "  ·  Minecraft " + SharedConstants.getCurrentVersion().name();
        versionText = AuroraFontRenderer.ellipsizeRole(this.font, version, half, AuroraFontRenderer.Role.CAPTION);
        copyrightText = AuroraFontRenderer.ellipsizeRole(this.font, COPYRIGHT.getString(), half, AuroraFontRenderer.Role.CAPTION);
        noteLines = this.font.split(SWITCHER_NOTE, dropdownWidth() - 2 * DROPDOWN_PAD - 4);
    }

    @Override
    public void extractBackground(GuiGraphicsExtractor ctx, int mouseX, int mouseY, float delta) {
        AuroraConfig cfg = AuroraConfig.get();
        if (cfg.customTitleBackdrop == TitleBackdrop.ROTATION && scenes == null) {
            scenes = new TitleScenes(minecraft.getTextureManager());
        }
        if (cfg.customTitleBackdrop == TitleBackdrop.RESOURCE_PACK
                || (cfg.customTitleBackdrop == TitleBackdrop.ROTATION && scenes.ready())) {
            boolean spin = !cfg.reducedMotion && minecraft.options.screenEffectScale().get() > 0.0;
            NativeUi.titlePanorama(panorama, ctx, width, height, spin);
            // Keep the logo, account and footer readable over bright resource packs.
            ctx.fill(0, 0, width, height, 0x38040919);
            ctx.fillGradient(0, height - 44, width, height, 0x00040919, 0x99040919);
        } else {
            atmosphere.draw(ctx, this.width, this.height);
        }
    }

    @Override
    public void extractRenderState(GuiGraphicsExtractor ctx, int mouseX, int mouseY, float delta) {
        fitText();
        var stack = composition.stack();
        int pad = Math.min(8, Math.min(stack.x() - 2, stack.y() - 2));
        if (pad > 0) {
            MaterialSurface.cached(ctx, stack.x() - pad, stack.y() - pad,
                    stack.width() + pad * 2, stack.height() + pad * 2, MaterialSurface.WINDOW_RADIUS,
                    MaterialSurface.color(ThemeToken.MATERIAL_PANEL), MaterialSurface.color(ThemeToken.MATERIAL_BORDER),
                    0, false);
        }
        var mark = composition.logo();
        if (mark.width() > 0) AuroraBrand.draw(ctx, mark.x(), mark.y(), mark.width());
        var word = composition.wordmark();
        if (word.height() > 0 && wordmarkWidth <= word.width()) {
            int x = word.x() + (word.width() - wordmarkWidth) / 2;
            int color = ThemeManager.color(ThemeToken.MATERIAL_TEXT);
            for (int i = 0; i < wordmarkGlyphs.length; i++) {
                ctx.text(this.font, wordmarkGlyphs[i], x, word.y(), color, false);
                x += wordmarkAdvances[i] + WORDMARK_TRACKING;
            }
        }
        ctx.text(this.font, AuroraFontRenderer.caption(versionText), MenuComposition.MARGIN, this.height - MenuComposition.MARGIN - this.font.lineHeight + 1,
                ThemeManager.color(ThemeToken.MATERIAL_TEXT_SECONDARY), false); // secondary: muted fell below 4.5:1 on the backdrop

        super.extractRenderState(ctx, mouseX, mouseY, delta);

        float accountProgress = accountMotion.progress(System.nanoTime(), com.aurora.client.config.AuroraConfig.get().reducedMotion);
        if (accountProgress > 0 && account != null) {
            ctx.nextStratum(); // above the cards and their labels
            if (accountOpen) TooltipPresenter.suppressFrame();
            drawDropdown(ctx, accountProgress);
        }
        TooltipPresenter.draw(ctx, 0, 0, this.width, this.height,
                com.aurora.client.config.AuroraConfig.get().reducedMotion, TooltipPresenter.Backing.TOOLBAR);
    }

    private int dropdownWidth() {
        var card = composition.account();
        return Math.min(Math.max(card.width(), DROPDOWN_MIN_WIDTH), this.width - 2 * MenuComposition.MARGIN);
    }

    /** The open dropdown's rect: below the card when it fits, otherwise above it. */
    private UiDensity.Rect dropdown() {
        var card = composition.account();
        int w = dropdownWidth();
        int h = 2 * DROPDOWN_PAD + DROPDOWN_ROW + 5 + noteLines.size() * (this.font.lineHeight + 2);
        int x = Math.max(MenuComposition.MARGIN, card.x() + card.width() - w);
        int below = card.y() + card.height() + 4;
        int y = below + h <= this.height - MenuComposition.MARGIN ? below : card.y() - 4 - h;
        return new UiDensity.Rect(x, Math.max(MenuComposition.MARGIN, y), w, h);
    }

    private final com.aurora.client.ui.util.OverlayMotion accountMotion = new com.aurora.client.ui.util.OverlayMotion();

    private void showAccount(boolean open) {
        accountOpen = open;
        accountMotion.setOpen(open, System.nanoTime());
    }

    private void drawDropdown(GuiGraphicsExtractor ctx, float progress) {
        var r = dropdown();
        int pivot = r.y() < account.getY() ? r.y() + r.height() : r.y();
        boolean posed = com.aurora.client.ui.component.OverlayPose.push(ctx, r.x() + r.width(), pivot, progress);
        int radius = MaterialSurface.CARD_RADIUS;
        MaterialSurface.overlayFace(ctx, r.x(), r.y(), r.width(), r.height(), radius, DROPDOWN_PAD, progress);
        int rowY = r.y() + DROPDOWN_PAD;
        int face = 12;
        if (!posed) PlayerFaceExtractor.extractRenderState(ctx, skin.get(), r.x() + DROPDOWN_PAD + 2, rowY + (DROPDOWN_ROW - face) / 2, face);
        int nameX = r.x() + DROPDOWN_PAD + 2 + face + 6;
        int checkX = r.x() + r.width() - DROPDOWN_PAD - 8;
        String name = dropdownName.fit(this.font,
                com.aurora.client.util.StreamerMode.ownDisplayName(this.minecraft.getUser().getName()),
                checkX - 8 - nameX);
        if (progress >= .015f) ctx.text(this.font, name, nameX, rowY + (DROPDOWN_ROW - this.font.lineHeight) / 2 + 1,
                AuroraAnim.scaleAlpha(ThemeManager.color(ThemeToken.MATERIAL_TEXT), progress), false);
        MaterialIconRenderer.drawIcon(ctx, this.font, com.aurora.client.screen.IconCatalog.glyph("check"),
                checkX, rowY + DROPDOWN_ROW / 2f, 11f, AuroraAnim.scaleAlpha(ThemeManager.color(ThemeToken.ACCENT), progress));
        int dividerY = rowY + DROPDOWN_ROW + 2;
        ctx.fill(r.x() + DROPDOWN_PAD, dividerY, r.x() + r.width() - DROPDOWN_PAD, dividerY + 1,
                AuroraAnim.scaleAlpha(MaterialSurface.color(ThemeToken.BORDER), progress));
        int lineY = dividerY + 4;
        int muted = AuroraAnim.scaleAlpha(ThemeManager.color(ThemeToken.MATERIAL_TEXT_MUTED), progress);
        for (FormattedCharSequence line : noteLines) {
            if (progress >= .015f) ctx.text(this.font, line, r.x() + DROPDOWN_PAD + 2, lineY, muted, false);
            lineY += this.font.lineHeight + 2;
        }
        if (posed) ctx.pose().popMatrix();
    }

    @Override
    public boolean mouseClicked(MouseButtonEvent event, boolean doubleClick) {
        if (accountOpen) {
            // The open dropdown takes the click: inside it does nothing, outside it closes.
            if (!dropdown().contains(event.x(), event.y())) showAccount(false);
            return true;
        }
        return super.mouseClicked(event, doubleClick);
    }

    @Override
    public boolean keyPressed(KeyEvent event) {
        if (accountOpen && event.key() == InputConstants.KEY_ESCAPE) {
            showAccount(false);
            return true;
        }
        return super.keyPressed(event);
    }

    public Identifier panoramaTexture(Identifier fallback) {
        return scenes == null ? fallback : scenes.textureOr(fallback);
    }

    @Override
    public void removed() {
        if (scenes != null) {
            scenes.dispose();
            scenes = null;
        }
        super.removed();
        atmosphere.dispose();
    }

    @Override
    public boolean shouldCloseOnEsc() {
        return false;
    }

    /**
     * Report as a non-pause screen so MC's inactivity-FPS limiter (which
     * kicks in on pause screens after a few seconds of no input) does not
     * throttle the animated background down below 30 fps.
     */
    @Override
    public boolean isPauseScreen() {
        return false;
    }

    /** One string ellipsized to a width, re-fitted only when the text, width or text style changes (no per-frame measuring). */
    private static final class FittedText {
        private String text;
        private int width = -1, styleKey;
        private String fitted = "";

        String fit(Font font, String value, int maxWidth) {
            int key = AuroraFontRenderer.styleKey();
            if (!value.equals(text) || maxWidth != width || key != styleKey) {
                text = value;
                width = maxWidth;
                styleKey = key;
                fitted = AuroraFontRenderer.ellipsize(font, value, maxWidth, 0);
            }
            return fitted;
        }
    }

    /** The signed-in account: face, name and a chevron. Opens IAS's account list, or the read-only dropdown without IAS. */
    private final class AccountCard extends AbstractButton {
        private final com.aurora.client.ui.util.TimedTransition hover =
                new com.aurora.client.ui.util.TimedTransition(com.aurora.client.ui.util.Motion.MICRO_MS, com.aurora.client.ui.util.CubicBezier.EASE);
        private final Component switchTooltip = Component.translatable("aurora.title.switch_account");
        private final boolean chip;

        AccountCard(UiDensity.Rect r, boolean chip) {
            super(r.x(), r.y(), r.width(), r.height(),
                    Component.literal(com.aurora.client.util.StreamerMode.ownDisplayName(minecraft.getUser().getName())));
            this.chip = chip;
        }

        @Override
        public void onPress(InputWithModifiers input) {
            Screen accounts = switcher ? AuroraAccountSwitcherApi.open(AuroraTitleScreen.this) : null;
            if (accounts != null) NativeUi.setScreen(minecraft, accounts); // back here re-inits: new name and skin
            else showAccount(!accountOpen);
        }

        @Override
        protected void extractContents(GuiGraphicsExtractor g, int mouseX, int mouseY, float delta) {
            if (switcher && isHovered()) TooltipPresenter.offer(this, switchTooltip.getString(), getX(), getY(), getWidth(), getHeight());
            float x = getX(), y = getY(), w = getWidth(), h = getHeight();
            float r = h / 2f;
            boolean hot = isHovered() || accountOpen;
            // Match the account chip to the neighboring circular actions.
            float hoverT = hover.update(hot ? 1 : 0, System.nanoTime(), com.aurora.client.config.AuroraConfig.get().reducedMotion);
            MaterialSurface.control(g, x, y, w, h, r, false, false, false, hoverT, 0f);
            if (isFocused() && minecraft.getLastInputType().isKeyboard()) RenderUtil.drawRoundedOutlineAA(g, x - 2, y - 2, w + 4, h + 4,
                    MaterialSurface.outsetRadius(r, 2), 1, MaterialSurface.color(ThemeToken.ACCENT));
            int face = chip ? 12 : 16;
            int pad = (getHeight() - face) / 2;
            PlayerFaceExtractor.extractRenderState(g, skin.get(), getX() + pad + 2, getY() + pad, face);
            int chevronX = getX() + getWidth() - pad - 6;
            int nameX = getX() + pad + face + 8;
            int text = ThemeManager.color(ThemeToken.MATERIAL_TEXT);
            String displayName = com.aurora.client.util.StreamerMode.ownDisplayName(minecraft.getUser().getName());
            if (!displayName.equals(getMessage().getString())) setMessage(Component.literal(displayName));
            String name = cardName.fit(font, getMessage().getString(), chevronX - 8 - nameX);
            g.text(font, name, nameX, getY() + (getHeight() - font.lineHeight) / 2 + 1, text, false);
            MaterialIconRenderer.drawIcon(g, font, com.aurora.client.screen.IconCatalog.glyph(switcher ? "switch_account" : accountOpen ? "expand_less" : "expand_more"),
                    chevronX, getY() + getHeight() / 2f, 12f,
                    AuroraAnim.lerpArgb(ThemeManager.color(ThemeToken.MATERIAL_TEXT_SECONDARY), text, hot ? 1 : 0));
        }

        @Override
        protected void updateWidgetNarration(NarrationElementOutput builder) {
            this.defaultButtonNarrationText(builder);
        }
    }

    /** Small clickable footer text (the Mojang copyright line, which opens the credits as vanilla's does). */
    private final class TextLink extends AbstractButton {
        private final Runnable onPress;

        TextLink(int x, int y, int w, int h, Component label, Runnable onPress) {
            super(x, y, w, h, label);
            this.onPress = onPress;
        }

        @Override
        public void onPress(InputWithModifiers input) {
            onPress.run();
        }

        @Override
        protected void extractContents(GuiGraphicsExtractor g, int mouseX, int mouseY, float delta) {
            int color = ThemeManager.color(isHoveredOrFocused() ? ThemeToken.MATERIAL_TEXT : ThemeToken.MATERIAL_TEXT_SECONDARY);
            var caption = AuroraFontRenderer.caption(copyrightText);
            g.text(font, caption, getX() + getWidth() - font.width(caption), getY() + 1, color, false);
        }

        @Override
        protected void updateWidgetNarration(NarrationElementOutput builder) {
            this.defaultButtonNarrationText(builder);
        }
    }
}
