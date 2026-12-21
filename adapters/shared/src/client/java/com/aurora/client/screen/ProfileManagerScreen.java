package com.aurora.client.screen;

import com.aurora.client.adapter.NativeGui;
import com.aurora.client.config.AuroraConfig;
import com.aurora.client.ui.component.MaterialSurface;
import com.aurora.client.config.profile.ProfileSettings;
import com.aurora.client.config.profile.ProfileManager;
import com.aurora.client.config.profile.ProfileNameValidator;
import com.aurora.client.config.profile.StarterProfile;
import com.aurora.client.screen.setting.FeatureSetting;
import com.aurora.client.screen.setting.KeybindSetting;
import com.aurora.client.theme.ThemeManager;
import com.aurora.client.theme.ThemeToken;
import com.aurora.client.ui.component.Button;
import com.aurora.client.ui.component.ButtonWidget;
import com.aurora.client.ui.component.GlassEditBox;
import com.aurora.client.ui.interaction.MinecraftSemanticFeedback;
import com.aurora.client.ui.interaction.SemanticAction;
import com.aurora.client.ui.interaction.SemanticActionControl;
import com.aurora.client.ui.interaction.SemanticSound;
import com.aurora.client.ui.render.blur.BlurPanelRenderer;
import com.aurora.client.ui.util.AuroraFontRenderer;
import com.aurora.client.ui.util.MaterialIconRenderer;
import com.aurora.client.ui.util.UiDensity;
import com.aurora.client.util.AuroraKey;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.Component;

import com.mojang.blaze3d.platform.InputConstants;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Lists configuration profiles as a card grid: a "New profile" card first,
 * then one card per profile with its icon, name and hotkey.
 *
 * <p>Backed by {@link ProfileManager}, on the shared
 * {@link ManagerListScreen} foundation (audit R3): the frame order, scroll +
 * scrollbar, toast, inline rename lifecycle and toolbar row come from the
 * base. This class owns the header (search, Separate controls, Open folder),
 * the card content and actions, and the inline create editor that opens in
 * the "New profile" card.
 *
 * <p>Profiles refresh (owner request 2026-11-12, after a launcher-style
 * reference): a card click switches to that profile and the active card
 * wears the thin selected edge; the hotkey chip captures the key that
 * switches to it in game; the settings glyph opens {@link ProfileOptionsScreen}
 * (icon, rename, hotkey, Duplicate, Delete). The {@code default} profile and
 * the active profile cannot be deleted (the manager enforces this).
 */
public class ProfileManagerScreen extends ManagerListScreen<String> {

    // ---- Card grid (owner request 2026-10-19: tiles, like the launcher's instances) ----
    //
    // Each card: the settings glyph in the top-right corner, a large icon,
    // the name under it, and the hotkey chip on the bottom line, so every
    // card in a row keeps its parts on the same lines. Columns follow the
    // available width (at least one).
    // 88 (was 84, 2026-11-17): room for a refusal message between the name field and the
    // bottom action line (design language §11.12).
    private static final int CARD_H = 100;
    private static final int CARD_MIN_W = 124;
    private static final int CARD_GAP = 10;
    private static final int INSET = 8;
    private static final int BTN_H = UiDensity.FIELD_H;
    private static final int ICON_Y = 29;
    private static final float ICON_EM = 26f;
    private static final int NAME_Y = 51;
    /** The settings glyph's hit square, inset from the card's top-right corner. */
    private static final int GEAR = 18;
    /** The bottom action line: the hotkey chip, or the create card's Create button. */
    private static final int LOWER_BTN_Y = CARD_H - INSET - BTN_H;
    private static final String GEAR_GLYPH = IconCatalog.glyph("settings");
    private static final String KEYBOARD_GLYPH = IconCatalog.glyph("keyboard");
    private static final String WARNING_GLYPH = IconCatalog.glyph("warning");
    private static final String ADD_GLYPH = IconCatalog.glyph("add");
    private static final String SERVER_GLYPH = IconCatalog.glyph("public");

    /**
     * Pending create: "New profile" turns its card into an editor in place
     * rather than adding a card mid-grid.
     */
    private boolean creatingNew = false;
    private EditBox createField;
    /** Refusal message under the create field (null = the typed name is acceptable); design language §11.12. */
    private String createError;

    /** The profile whose hotkey chip is waiting for a key, or null. */
    private String capturingHotkey;
    /** Modifiers held so far while capturing: Ctrl, Shift or Alt alone waits for a second key. */
    private final com.aurora.client.util.KeyCombo.Capture capture = new com.aurora.client.util.KeyCombo.Capture();

    /**
     * Per-card semantic controls (Phase A rollout), keyed by profile NAME,
     * created on the card's first paint and dropped in
     * {@link #reconcileRowCaches} (removal unregisters the control, clearing
     * focus if it held it): the settings glyph and the hotkey chip.
     */
    private final Map<String, SemanticActionControl> optionsControls = new HashMap<>();
    private final Map<String, SemanticActionControl> hotkeyControls = new HashMap<>();
    /** The create-row's confirm button (recreated per create session). */
    private Button createBtn;

    /**
     * The Create confirm's Phase A semantic control (rollout): long-lived
     * (one per screen), with a DYNAMIC enabled gate — enabled exactly while
     * the create field holds an acceptable (non-empty, unrefused) name.
     * Keyboard routing stays
     * deliberately with the field's Enter (focusable/keyboard-eligible off
     * on the control): making the button a selection target while its own
     * field is being typed into would let a Space keypress commit the form
     * mid-typing — the field already commits on Enter, which is the form's
     * established keyboard path. Pointer activation routes through the
     * control's gate (clicks on the disabled button no longer consume,
     * animate, or fall through into a create attempt).
     */
    private final SemanticActionControl createControl;

    /** Per-card hover ease (canonical 140 ms), keyed and reconciled like the controls. */
    private final Map<String, com.aurora.client.util.HoverAnim> cardHover = new HashMap<>();

    // ---- Header (search, Separate controls, Open folder) ----
    private EditBox searchField;
    private ButtonWidget controlsChip;
    private ButtonWidget packsChip;
    private static final String PACK_HINT = "Apply this profile's installed resource packs in saved order when switching.";
    private final com.aurora.client.ui.component.ToggleSwitch packsSwitch =
            new com.aurora.client.ui.component.ToggleSwitch(() -> ProfileSettings.PACKS.enabled(AuroraConfig.get()), v -> {}).capsule();
    private ButtonWidget folderBtn, sharingBtn;
    private final List<ButtonWidget> starterButtons = new ArrayList<>();
    /** Profile names and server bindings are independent immutable snapshots. */
    private String normalizedQuery = "";
    private List<String> allProfiles = List.of();
    private List<String> reconciledProfiles;
    private Map<String, List<String>> memoBindings;
    private String memoQuery;
    private int memoTolerance = -1;
    private List<String> memoSource;
    private List<String> memoRows;
    /** The hotkey chip under the pointer this frame (its tooltip draws in the tail), or null. */
    private String hoveredChip;
    private int hoveredChipX, hoveredChipY;
    /** Hotkey chip label memo, by stored key. */
    private final Map<Integer, String> keyNames = new HashMap<>();

    /** Card action width — shared by the glass and content passes so they never disagree. */
    private int btnW() { return cellWidth() - INSET * 2; }

    private final SplitMenu.Sidebar sidebar;
    private com.aurora.client.ui.util.SplitLayout split;

    @Override public boolean parentGlassOnly() { return true; }
    @Override public boolean splitInspector() { return true; }
    @Override protected boolean animateWindow() { return sidebar.opensWindow; }
    @Override protected UiDensity.Rect frame() { return split.detail(); }
    @Override protected UiDensity.Rect outerFrame() { return split.frame(); }
    @Override protected void paintNavigation(GuiGraphicsExtractor ctx, int mx, int my, float delta) {
        sidebar.paint(ctx, mx, my, delta);
    }

    public ProfileManagerScreen(Screen parent) {
        this(parent, new SplitMenu(parent).profileSidebar());
    }

    ProfileManagerScreen(Screen parent, SplitMenu.Sidebar sidebar) {
        super(Component.literal("Profiles"), parent);
        ProfileManager.getInstance().refreshIndex(net.minecraft.client.Minecraft.getInstance()::execute);
        this.sidebar = sidebar;
        // Constructed directly (not via SemanticAction.button): this form's
        // keyboard commit belongs to the field's Enter, so the button is
        // focusable=false / keyboard-eligible=false — pointer-activated,
        // narratable, traversal-invisible (see the field javadoc).
        this.createControl = new SemanticActionControl(new SemanticAction(
                Component.literal("Create"),
                () -> Component.literal("Creates a new profile with the entered name."),
                null,
                this::createEnabled,
                this::commitCreate,
                SemanticSound.ACTIVATION,
                false, false),
                MinecraftSemanticFeedback.INSTANCE,
                () -> {
                    if (createBtn != null) createBtn.triggerPressAnimation();
                },
                SemanticActionControl.PointerRouting.MANUAL);
        registerSemanticControl(this.createControl);
    }

    /** The create gate: enabled exactly while the entered name is non-empty and acceptable. */
    private boolean createEnabled() {
        return creatingNew && createField != null && createError == null
                && !createField.getValue().trim().isEmpty();
    }

    // ------------------------------------------------------------------
    //  Header
    // ------------------------------------------------------------------

    @Override
    protected void init() {
        split = com.aurora.client.ui.util.SplitLayout.resolve(width, height);
        super.init();
        sidebar.initProfiles(split, font, this::addWidget);
        String query = searchField != null ? searchField.getValue() : "";
        boolean searchFocused = searchField != null && searchField.isFocused();
        searchField = new EditBox(this.font, 0, 0, 80, UiDensity.HEADER_BUTTON_H, Component.literal("Search profiles"));
        searchField.setMaxLength(ProfileNameValidator.MAX_NAME_LENGTH);
        searchField.setHint(Component.literal("Search profiles"));
        searchField.setResponder(value -> normalizedQuery = com.aurora.client.search.SearchMatcher.normalize(value));
        searchField.setValue(query);
        searchField.setFocused(searchFocused);
        this.addRenderableWidget(searchField);

        controlsChip = this.addRenderableWidget(ButtonWidget.semantic(0, 0, 10, UiDensity.HEADER_BUTTON_H,
                Component.literal(ProfileSettings.CONTROLS.label()),
                "When on, each profile keeps its own Aurora and Minecraft key bindings and switching applies them.",
                this::toggleSeparateControls).glassBackground(true)
                // A settings row, not a push button: the label and the switch on the bare toolbar,
                // the whole span one target with the hover face (council 2026-11-18).
                .theming(Button.Theming.GHOST).trailingSlot(UiDensity.TOGGLE_W + 6));
        packsChip = this.addRenderableWidget(ButtonWidget.semantic(0, 0, 10, UiDensity.HEADER_BUTTON_H,
                Component.literal(ProfileSettings.PACKS.label()), PACK_HINT, () -> {
                    AuroraConfig config = AuroraConfig.get();
                    ProfileSettings.PACKS.toggle(config);
                    AuroraConfig.save();
                    flash(ProfileSettings.PACKS.enabled(config) ? "Profiles keep their own packs" : "All profiles share packs");
                }).glassBackground(true).theming(Button.Theming.GHOST).trailingSlot(UiDensity.TOGGLE_W + 6));
        folderBtn = this.addRenderableWidget(ButtonWidget.semantic(0, 0, 10, UiDensity.HEADER_BUTTON_H,
                Component.literal("Open folder"),
                "Opens the folder the profile files are saved in.",
                () -> com.aurora.client.adapter.NativeUi.openPath(ProfileManager.getInstance().profilesDirectory()))
                .glassBackground(true));
        sharingBtn = this.addRenderableWidget(ButtonWidget.semantic(0, 0, 10, UiDensity.HEADER_BUTTON_H,
                Component.literal("Share"), "Copy the active profile or import a profile from the clipboard.",
                () -> com.aurora.client.adapter.NativeUi.setScreen(this.minecraft, SplitMenu.sharing(this)))
                .glassBackground(true).theming(Button.Theming.GHOST));
        starterButtons.clear();
        for (StarterProfile starter : StarterProfile.values()) {
            String hint = switch (starter) {
                case PVP -> "Solid HUD with FPS, ping, armor and effects. Includes hitboxes, crosshair and saturation.";
                case SMP -> "Vanilla armor and effect slots, saturation, armor alerts, both maps and waypoints.";
                case MINIMAL -> "Coordinates, saturation, hitboxes, world map and death locations.";
            };
            ButtonWidget button = ButtonWidget.semantic(0, 0, 10, UiDensity.HEADER_BUTTON_H,
                    Component.literal("Create " + starter.label()), "Creates a new profile without switching.",
                    () -> createStarter(starter)).glassBackground(true);
            button.tooltip(Component.literal(hint));
            starterButtons.add(this.addRenderableWidget(button));
        }
        headerLayoutWidth = -1;
        layoutHeaderIfNeeded();
    }

    @Override protected String headerTitle() { return "Profiles"; }

    private void layoutHeader() {
        int left = split.frame().x() + 12;
        int width = split.sidebar() - 24;
        int y = split.frame().y() + 67;
        searchField.setX(left);
        searchField.setY(y);
        searchField.setWidth(width);
        controlsChip.setMessage(Component.literal(font.width(ProfileSettings.CONTROLS.label()) + UiDensity.TOGGLE_W + 30 <= width
                ? ProfileSettings.CONTROLS.label() : "Controls"));
        controlsChip.setX(left);
        controlsChip.setY(y + 30);
        controlsChip.setWidth(width);
        packsChip.setMessage(Component.literal(font.width(ProfileSettings.PACKS.label()) + UiDensity.TOGGLE_W + 30 <= width
                ? ProfileSettings.PACKS.label() : "Packs"));
        packsChip.setX(left);
        packsChip.setY(y + 60);
        packsChip.setWidth(width);
        folderBtn.theming(Button.Theming.GHOST);
        folderBtn.setX(left);
        folderBtn.setY(y + 90);
        int half = (width - 4) / 2;
        folderBtn.setMessage(Component.literal("Folder"));
        folderBtn.setWidth(half);
        sharingBtn.setX(left + half + 4);
        sharingBtn.setY(y + 90);
        sharingBtn.setWidth(width - half - 4);
        for (int i = 0; i < starterButtons.size(); i++) {
            ButtonWidget button = starterButtons.get(i);
            button.setX(left);
            button.setY(y + 126 + i * (UiDensity.HEADER_BUTTON_H + 6));
            button.setWidth(width);
        }
    }

    private void createStarter(StarterProfile starter) {
        String name;
        try {
            name = ProfileManager.getInstance().createStarter(starter);
        } catch (IllegalStateException failed) {
            flash("Could not create " + starter.label());
            return;
        }
        searchField.setValue("");
        double limit = maxScroll();
        var card = contentLayout().byId(rowLayoutId(name));
        if (card != null) scroll.set(Math.clamp(card.y(0) - listClipTop(), 0, limit));
        flash("Created " + name);
    }

    private void toggleSeparateControls() {
        AuroraConfig config = AuroraConfig.get();
        ProfileSettings.CONTROLS.toggle(config);
        AuroraConfig.save();
        flash(ProfileSettings.CONTROLS.enabled(config) ? "Profiles keep their own controls" : "Controls are shared by every profile");
    }

    /**
     * The settings switch inside Separate controls: the same shaded control as every on/off row
     * (not previewMode, whose flat mock read as a different component). The chip owns the click;
     * the switch only paints.
     */
    private final com.aurora.client.ui.component.ToggleSwitch controlsSwitch =
            new com.aurora.client.ui.component.ToggleSwitch(() -> ProfileSettings.CONTROLS.enabled(AuroraConfig.get()), v -> {}).capsule();

    @Override
    public void extractRenderState(GuiGraphicsExtractor ctx, int mouseX, int mouseY, float delta) {
        super.extractRenderState(ctx, mouseX, mouseY, delta);
        paintSwitch(ctx, controlsChip, controlsSwitch, mouseX, mouseY);
        paintSwitch(ctx, packsChip, packsSwitch, mouseX, mouseY);
    }

    private static void paintSwitch(GuiGraphicsExtractor ctx, ButtonWidget chip,
                                    com.aurora.client.ui.component.ToggleSwitch toggle, int mouseX, int mouseY) {
        if (chip == null || !NativeGui.visible(chip)) return;
        float sx = chip.getX() + chip.getWidth() - 6 - UiDensity.TOGGLE_W;
        float sy = chip.getY() + (chip.getHeight() - UiDensity.TOGGLE_H) / 2f;
        // The whole chip is the switch's target, so hovering anywhere on it washes the switch.
        boolean chipHover = chip.isMouseOver(mouseX, mouseY);
        int hx = chipHover ? Math.round(sx + UiDensity.TOGGLE_W / 2f) : Integer.MIN_VALUE / 2;
        int hy = chipHover ? Math.round(sy + UiDensity.TOGGLE_H / 2f) : Integer.MIN_VALUE / 2;
        toggle.renderShapes(ctx, sx, sy, UiDensity.TOGGLE_W, UiDensity.TOGGLE_H);
        toggle.renderOverlay(ctx, sx, sy, UiDensity.TOGGLE_W, UiDensity.TOGGLE_H, hx, hy);
    }

    private int headerLayoutWidth = -1;
    private int headerLayoutStyleKey = Integer.MIN_VALUE;
    private boolean headerLayoutControls;

    private void layoutHeaderIfNeeded() {
        int styleKey = AuroraFontRenderer.styleKey();
        boolean ownControls = ProfileSettings.CONTROLS.enabled(AuroraConfig.get());
        if (headerLayoutWidth == this.width && headerLayoutStyleKey == styleKey && headerLayoutControls == ownControls) {
            return;
        }
        headerLayoutWidth = this.width;
        headerLayoutStyleKey = styleKey;
        headerLayoutControls = ownControls;
        layoutHeader();
    }

    @Override
    protected void paintHeaderGlassPass(GuiGraphicsExtractor ctx) {
        layoutHeaderIfNeeded();
        // A setting, not an action: a neutral button carrying the settings switch (painted after the
        // widgets, see extractRenderState),
        // so Done stays the header's one accent fill (one primary per header, §11.2a).
        controlsChip.glassStyle(Button.GlassStyle.NEUTRAL).primary(false);
        controlsChip.renderGlassPass(ctx);
        packsChip.glassStyle(Button.GlassStyle.NEUTRAL).primary(false);
        packsChip.renderGlassPass(ctx);
        folderBtn.renderGlassPass(ctx);
        sharingBtn.renderGlassPass(ctx);
        for (ButtonWidget button : starterButtons) button.renderGlassPass(ctx);
        if (searchField instanceof GlassEditBox glassField) glassField.aurora$renderGlassPass(ctx);
    }

    // ------------------------------------------------------------------
    //  Foundation hooks
    // ------------------------------------------------------------------

    @Override protected int listWidth() { return Math.max(CARD_MIN_W, frameListWidth()); }
    @Override protected int columns() { return Math.max(1, (listWidth() + CARD_GAP) / (CARD_MIN_W + CARD_GAP)); }
    @Override protected int columnGap() { return CARD_GAP; }
    @Override protected int rowGap() { return CARD_GAP; }
    @Override protected int rowHeight() { return CARD_H; }
    @Override protected int nameColumnWidth() { return cellWidth() - INSET * 2; }
    @Override protected int editorFieldX(int cellX) { return cellX + INSET; }
    @Override protected int editorFieldYOffset() { return NAME_Y - 4; }

    @Override protected int nameInputLimit() { return ProfileNameValidator.MAX_NAME_LENGTH; }

    @Override protected String rowLayoutId(String name) { return "profile/" + name; }

    @Override protected List<String> currentRows() {
        ProfileManager manager = ProfileManager.getInstance();
        allProfiles = manager.listProfileNames();
        if (normalizedQuery.isEmpty()) return allProfiles;
        int tolerance = com.aurora.client.search.SearchMatcher.configuredTolerance();
        var bindings = manager.serverBindings();
        if (!normalizedQuery.equals(memoQuery) || tolerance != memoTolerance
                || allProfiles != memoSource || bindings != memoBindings) {
            var matcher = com.aurora.client.search.SearchMatcher.query(normalizedQuery, tolerance);
            List<String> rows = new ArrayList<>();
            for (String name : allProfiles) {
                boolean hit = com.aurora.client.search.SearchMatcher.matches(matcher, name);
                if (!hit) {
                    for (String srv : bindings.getOrDefault(name, List.of())) {
                        if (com.aurora.client.search.SearchMatcher.matches(matcher, srv)) {
                            hit = true;
                            break;
                        }
                    }
                }
                if (hit) rows.add(name);
            }
            memoQuery = normalizedQuery;
            memoTolerance = tolerance;
            memoSource = allProfiles;
            memoBindings = bindings;
            memoRows = rows;
        }
        return memoRows;
    }

    @Override protected Component emptyMessage() {
        // With no search the "New profile" card is the empty state.
        return normalizedQuery.isEmpty() ? Component.empty()
                : Component.literal(com.aurora.client.ui.util.ListStateText.noResultsTitle("profiles", searchField.getValue()));
    }

    @Override protected com.aurora.client.ui.component.ListStateView.Spec emptyStateSpec() {
        return normalizedQuery.isEmpty() ? null
                : com.aurora.client.ui.component.ListStateView.noResults("profiles", searchField.getValue());
    }

    /** The "New profile" card; hidden while a search filters the grid, unless it is being edited. */
    @Override protected int leadingRowCount() {
        return creatingNew || normalizedQuery.isEmpty() ? 1 : 0;
    }

    @Override protected ButtonWidget createToolbarActionBtn() {
        return null; // the header's left side is the search field (see init)
    }

    @Override
    protected void reconcileRowCaches(List<String> profiles) {
        // Row-widget cache hygiene: drop controls for profiles that no longer
        // exist. Reconciled against a SET: retainAll(List) costs O(rows²) per
        // map (a List.contains scan per key) and ran every frame — with a
        // large profile list that alone dominated the frame (~5 ms at 2000
        // rows). (fixed in 0a0caaa; the rule is now standing — AGENTS.md §10)
        // The reconcile covers every profile, not only the filtered ones, so
        // a search does not drop and rebuild the hidden cards' controls.
        if (reconciledProfiles == allProfiles) return;
        reconciledProfiles = allProfiles;
        Set<String> live = new HashSet<>(allProfiles);
        boolean membershipChanged = cardHover.keySet().retainAll(live);
        // The card controls drop with their profile — removeWidget takes the
        // control out of the vanilla child/narratable lists and clears screen
        // focus if the removed control held it, so a deleted profile can
        // never leave a stale focusable region behind (the Waypoint-Copy
        // lifecycle rule).
        membershipChanged |= reconcileSemanticControls(optionsControls, live);
        membershipChanged |= reconcileSemanticControls(hotkeyControls, live);
        if (capturingHotkey != null && !live.contains(capturingHotkey)) stopCapture();
        if (membershipChanged) nameFitCache.clear();
    }

    /** Unregisters and drops the card controls whose profile is no longer live. */
    private boolean reconcileSemanticControls(Map<String, SemanticActionControl> controls,
                                              Set<String> live) {
        boolean removed = false;
        for (var it = controls.entrySet().iterator(); it.hasNext(); ) {
            var entry = it.next();
            if (!live.contains(entry.getKey())) {
                unregisterSemanticControl(entry.getValue());
                it.remove();
                removed = true;
            }
        }
        return removed;
    }

    @Override
    protected void onBeginRowGlassPass() {
        hoveredChip = null;
    }

    // ------------------------------------------------------------------
    //  Card passes
    // ------------------------------------------------------------------

    @Override
    protected void paintLeadingRowGlassPass(GuiGraphicsExtractor ctx, int x, int y, int w, int leadIndex) {
        createControl.setAvailable(creatingNew && y + CARD_H > listClipTop() && y < listClipBottom());
        if (!creatingNew) return;
        Button cb = createBtn();
        int bx = x + INSET, by = y + LOWER_BTN_Y;
        cb.layout(bx, by, btnW(), BTN_H);
        createControl.setBounds(bx, by, btnW(), BTN_H);
        boolean enabled = createEnabled();
        cb.disabled(!enabled);
        cb.focused(createControl.isFocused() && enabled);
        cb.renderGlassPass(ctx, bx, by, btnW(), BTN_H);
    }

    @Override
    protected void paintLeadingRow(GuiGraphicsExtractor ctx, int x, int y, int w, int leadIndex,
                                   int mouseX, int mouseY) {
        renderCreateRow(ctx, x, y, w, mouseX, mouseY);
    }

    @Override
    protected void paintRowGlassPass(GuiGraphicsExtractor ctx, int x, int y, int w, String name) {
        // Profile cards share the inspector's single glass frame and paint after the dim.
    }

    @Override
    protected void paintRow(GuiGraphicsExtractor ctx, int x, int y, int w, String name, int index,
                            int mouseX, int mouseY) {
        renderRow(ctx, x, y, w, name, index, ProfileManager.getInstance().currentProfile(), mouseX, mouseY);
    }

    private boolean inBand(int y) {
        return y + CARD_H > listClipTop() && y < listClipBottom();
    }

    @Override
    protected void prepareRowFocus(String name, int x, int y, int width) {
        locateRowFocus(optionsControl(name), x + width - GEAR - 3, y + 3, GEAR, GEAR);
        locateRowFocus(hotkeyControl(name), x + INSET, y + LOWER_BTN_Y, btnW(), BTN_H);
    }

    private boolean pointerIn(int mouseX, int mouseY, int x, int y, int w, int h) {
        return mouseX >= x && mouseX < x + w && mouseY >= y && mouseY < y + h
                && mouseY >= listClipTop() && mouseY < listClipBottom();
    }

    private void renderRow(GuiGraphicsExtractor ctx, int x, int y, int w,
                            String name, int index, String active,
                            int mouseX, int mouseY) {
        ProfileManager manager = ProfileManager.getInstance();
        boolean isActive = name.equals(active);
        float radius = 5;
        boolean pointerIn = pointerIn(mouseX, mouseY, x, y, w, CARD_H);
        float hover = cardHover.computeIfAbsent(name, k -> com.aurora.client.util.HoverAnim.symmetric(140L))
                .update(pointerIn && !isActive);
        profileCard(ctx, x, y, w, isActive, hover > 0);

        // Server auto-switch badge (top-left) when this profile binds one or more servers.
        List<String> boundServers = manager.servers(name);
        if (!boundServers.isEmpty()) {
            int badgeX = x + 3, badgeY = y + 3;
            MaterialIconRenderer.drawIcon(ctx, this.font, SERVER_GLYPH, badgeX + GEAR / 2f, badgeY + GEAR / 2f, 11f,
                    ThemeManager.color(isActive ? ThemeToken.ACCENT : ThemeToken.ON_BACKGROUND_SECONDARY));
            if (pointerIn(mouseX, mouseY, badgeX, badgeY, GEAR, GEAR)) {
                com.aurora.client.ui.component.TooltipPresenter.offer(
                        "servers:" + name,
                        "Auto-switches for: " + com.aurora.client.config.profile.ServerPatternMatcher.formatPatterns(boundServers),
                        badgeX, badgeY, GEAR, GEAR);
            }
        }

        // Settings glyph — opens the profile's options.
        int gearX = x + w - GEAR - 3, gearY = y + 3;
        SemanticActionControl options = optionsControl(name);
        options.setBounds(gearX, gearY, GEAR, GEAR);
        options.setAvailable(inBand(y));
        options.updatePointer(mouseX, mouseY);
        boolean gearHot = pointerIn(mouseX, mouseY, gearX, gearY, GEAR, GEAR) || options.isFocused();
        if (pointerIn(mouseX, mouseY, gearX, gearY, GEAR, GEAR)) {
            com.aurora.client.ui.component.TooltipPresenter.offer(options, options.action().accessibleName().getString(), gearX, gearY, GEAR, GEAR);
        } else if (options.isFocused()) {
            com.aurora.client.ui.component.TooltipPresenter.offerFocused(options, options.action().accessibleName().getString(), gearX, gearY, GEAR, GEAR);
        }
        // A hover face behind the gear and a 12 em glyph (was 10): it reads as the card's one
        // settings control rather than a corner ornament (council 2026-11-18).
        if (gearHot) com.aurora.client.ui.util.RenderUtil.drawRoundedRectAA(ctx, gearX, gearY, GEAR, GEAR, radius,
                ThemeManager.withAlpha(ThemeManager.color(ThemeToken.ON_BACKGROUND), 0x1F));
        MaterialIconRenderer.drawIcon(ctx, this.font, GEAR_GLYPH, gearX + GEAR / 2f, gearY + GEAR / 2f, 12f,
                ThemeManager.color(gearHot ? ThemeToken.ON_BACKGROUND : ThemeToken.ON_BACKGROUND_SECONDARY));
        if (options.isFocused()) {
            com.aurora.client.ui.util.RenderUtil.drawRoundedOutlineAA(ctx, gearX, gearY, GEAR, GEAR, radius, 1f,
                    ThemeManager.color(ThemeToken.ACCENT));
        }

        // The profile's icon.
        MaterialIconRenderer.drawIcon(ctx, this.font, profileGlyph(manager.icon(name)), x + w / 2f, y + ICON_Y, ICON_EM,
                isActive ? MaterialSurface.inspectorInk() : ThemeManager.color(ThemeToken.ON_BACKGROUND));

        // Name (or the inline editor over it).
        if (!editing(name)) {
            AuroraFontRenderer.drawCentered(ctx, this.font, fitName(name), x + w / 2, y + NAME_Y,
                    ThemeManager.color(ThemeToken.ON_BACKGROUND));
        }

        // Hotkey chip: a keyboard glyph and the key, accent edge while waiting for a key.
        int chipX = x + INSET, chipY = y + LOWER_BTN_Y, chipW = btnW();
        SemanticActionControl hotkey = hotkeyControl(name);
        hotkey.setBounds(chipX, chipY, chipW, BTN_H);
        hotkey.setAvailable(inBand(y));
        hotkey.updatePointer(mouseX, mouseY);
        boolean capturing = name.equals(capturingHotkey);
        boolean chipHot = pointerIn(mouseX, mouseY, chipX, chipY, chipW, BTN_H);
        MaterialSurface.cached(ctx, chipX, chipY, chipW, BTN_H, radius,
                MaterialSurface.color(ThemeToken.MATERIAL_SUNKEN),
                capturing || hotkey.isFocused() || chipHot ? MaterialSurface.inspectorInk()
                        : MaterialSurface.color(ThemeToken.MATERIAL_BORDER_STRONG), 0, false);
        int binding = manager.hotkey(name);
        List<String> conflicts = !capturing && binding >= 0
                ? com.aurora.client.util.KeybindConflictLookup.conflictsForProfile(name, binding)
                : List.of();
        boolean hasConflict = !conflicts.isEmpty();
        if (hasConflict && !hotkey.isFocused()) {
            com.aurora.client.ui.util.RenderUtil.drawRoundedOutlineAA(ctx, chipX, chipY, chipW, BTN_H, radius, 1f,
                    ThemeManager.withAlpha(ThemeManager.color(ThemeToken.STATUS_WARNING), 0xCC));
        }
        String label = capturing ? captureLabel(capture.pending()) : binding >= 0 ? keyName(binding) : "Set hotkey";
        // An unbound hotkey is an invitation, not a disabled field: primary text, "Set hotkey".
        int textCol = ThemeManager.color(ThemeToken.ON_BACKGROUND);
        String fitted = AuroraFontRenderer.ellipsize(this.font, label, chipW - 20, 0);
        int contentW = 14 + this.font.width(fitted);
        int cx = chipX + (chipW - contentW) / 2;
        MaterialIconRenderer.drawIcon(ctx, this.font, hasConflict ? WARNING_GLYPH : KEYBOARD_GLYPH,
                cx + 5f, chipY + BTN_H / 2f, 10f,
                hasConflict ? ThemeManager.color(ThemeToken.STATUS_WARNING) : textCol);
        ctx.text(this.font, fitted, cx + 14, AuroraFontRenderer.textY(this.font, chipY, BTN_H), textCol, false);
        if (chipHot) {
            hoveredChip = name;
            hoveredChipX = chipX;
            hoveredChipY = chipY;
        }
    }

    private String keyName(int binding) {
        return keyNames.computeIfAbsent(binding, ProfileManagerScreen::hotkeyName);
    }

    /** "Ctrl + P": the modifiers, then the key's display name; "None" when unbound. */
    static String hotkeyName(int binding) {
        return binding >= 0 ? KeybindSetting.keyName(binding) : "None";
    }

    /** The chip while capturing: "Press a key…", or "Ctrl + …" once a modifier is held. */
    static String captureLabel(int pendingModifiers) {
        return com.aurora.client.util.KeyCombo.captureLabel(pendingModifiers, "Press a key…");
    }

    private void stopCapture() {
        capturingHotkey = null;
        capture.reset();
    }

    /** Applies a finished capture (-1 clears) and says so. */
    private void commitCapture(String name, int binding) {
        stopCapture();
        if (ProfileManager.getInstance().setHotkey(name, binding)) {
            if (binding >= 0) {
                String warn = com.aurora.client.util.KeybindConflicts.summary(
                        com.aurora.client.util.KeybindConflictLookup.conflictsForProfile(name, binding));
                flash(warn != null
                        ? keyName(binding) + " switches to " + name + " (" + warn + ")"
                        : keyName(binding) + " switches to " + name);
            } else {
                flash("Cleared the hotkey for " + name);
            }
        }
    }

    /** A profile's icon glyph: its Material Symbols name, or the person glyph when unset or unknown. */
    static String profileGlyph(String icon) {
        String glyph = IconCatalog.glyph(icon);
        return glyph.isEmpty() ? IconCatalog.glyph("person") : glyph;
    }

    /** The settings glyph's semantic control (Phase A): opens the profile's options. */
    private SemanticActionControl optionsControl(String name) {
        return optionsControls.computeIfAbsent(name, k -> {
            SemanticActionControl control = new SemanticActionControl(SemanticAction.button(
                    Component.literal("Options for " + k),
                    () -> Component.literal("Change this profile's icon, name or hotkey, duplicate it or delete it."),
                    () -> Component.empty(),
                    () -> true,
                    () -> openOptions(k)),
                    MinecraftSemanticFeedback.INSTANCE,
                    null,
                    SemanticActionControl.PointerRouting.MANUAL);
            registerSemanticControl(control);
            return control;
        });
    }

    /** The hotkey chip's semantic control (Phase A): starts or cancels capture. */
    private SemanticActionControl hotkeyControl(String name) {
        return hotkeyControls.computeIfAbsent(name, k -> {
            SemanticActionControl control = new SemanticActionControl(SemanticAction.button(
                    Component.literal("Hotkey for " + k),
                    () -> Component.literal("Sets the key that switches to this profile in game."),
                    () -> {
                        int hk = ProfileManager.getInstance().hotkey(k);
                        String base = hotkeyName(hk);
                        String warn = hk >= 0 ? com.aurora.client.util.KeybindConflicts.tooltip(
                                com.aurora.client.util.KeybindConflictLookup.conflictsForProfile(k, hk)) : null;
                        return Component.literal(warn != null ? base + ". " + warn : base);
                    },
                    () -> true,
                    () -> {
                        commitEditors();
                        boolean again = k.equals(capturingHotkey);
                        stopCapture();
                        if (!again) capturingHotkey = k;
                    }),
                    MinecraftSemanticFeedback.INSTANCE,
                    null,
                    SemanticActionControl.PointerRouting.MANUAL);
            registerSemanticControl(control);
            return control;
        });
    }

    private void openOptions(String name) {
        commitEditors();
        stopCapture();
        if (this.minecraft != null) {
            com.aurora.client.adapter.NativeUi.setScreen(this.minecraft, new ProfileOptionsScreen(this, name));
        }
    }

    /** The create-row's confirm button — neutral raised glass like every other action button here. */
    private Button createBtn() {
        if (createBtn == null) {
            // No-op onPress: the behavior fires exactly once through the
            // createControl's semantic gate (this button only paints).
            createBtn = new Button("Create", () -> {}).glassBackground(true)
                    .priority(BlurPanelRenderer.Priority.DETAIL);
        }
        return createBtn;
    }

    /**
     * Per-frame sync of the create pair: the control's bounds follow the
     * row's live geometry and its availability tracks the clip band; the
     * Button mirrors the dynamic enabled gate (existing disabled treatment —
     * the rollout's one new visual state) and the control's focus.
     */
    private void syncCreateControl(int x, int y, int mouseX, int mouseY) {
        Button cb = createBtn();
        int btnX = x + INSET;
        int btnY = y + LOWER_BTN_Y;
        cb.layout(btnX, btnY, btnW(), BTN_H);
        createControl.setBounds(btnX, btnY, btnW(), BTN_H);
        createControl.setAvailable(y + CARD_H > listClipTop() && y < listClipBottom());
        createControl.updatePointer(mouseX, mouseY);
        boolean enabled = createEnabled();
        cb.disabled(!enabled);
        cb.focused(createControl.isFocused() && enabled);
    }

    /**
     * Positions the inline editor (the create field, else the rename
     * field) over its row for this frame and returns it, or {@code null}
     * when none is open. Shared by the glass pass (which paints the
     * field's surface at that position) and the content pass (which
     * renders it), so the two can never disagree.
     *
     * <p>C-8: like the base's rename contract, the create field's position
     * is written EVERY frame while the create editor is open — even when
     * its leading row has scrolled out of the clip band — so it can never
     * keep stale hit bounds from its last visible frame. Paint and input
     * gate on {@link #editFieldVisible} plus the base's band gates.
     */
    private EditBox layoutEditField() {
        if (creatingNew && createField != null) {
            var box = contentLayout().byId(LEADING_ROW);
            if (box == null) return null;
            createField.setX(editorFieldX((int) box.x()));
            createField.setY((int) box.y(layoutScroll()) + editorFieldYOffset());
            if (createField.getWidth() != nameColumnWidth()) createField.setWidth(nameColumnWidth());
            return createField;
        }
        return layoutRenameField();
    }

    /**
     * Whether this screen's active inline editor (create or rename) shows
     * at least one pixel in the clip band this frame — the C-8 render-truth
     * gate the paint passes and keyboard routing consult.
     */
    private boolean editFieldVisible() {
        if (creatingNew && createField != null) {
            var box = contentLayout().byId(LEADING_ROW);
            return box != null && contentLayout().viewport().intersects(editorFieldX((int) box.x()),
                    (int) box.y(layoutScroll()) + editorFieldYOffset(), nameColumnWidth(), 16);
        }
        return renameEditorVisible();
    }

    private static void profileCard(GuiGraphicsExtractor ctx, int x, int y, int w, boolean active, boolean hot) {
        int ink = MaterialSurface.color(ThemeToken.ON_BACKGROUND);
        MaterialSurface.cached(ctx, x, y, w, CARD_H, 7,
                active ? MaterialSurface.inspectorSelection() : ThemeManager.withAlpha(ink, 0x10),
                active ? MaterialSurface.inspectorInk() : ThemeManager.withAlpha(ink, hot ? 0x70 : 0x24), 0, false);
    }

    private void renderCreateRow(GuiGraphicsExtractor ctx, int x, int y, int w,
                                  int mouseX, int mouseY) {
        boolean hot = !creatingNew && pointerIn(mouseX, mouseY, x, y, w, CARD_H);
        profileCard(ctx, x, y, w, false, hot || creatingNew);

        // Center the plus and label as a group at rest. While editing, align
        // the plus and name field with the other profile cards.
        int ink = ThemeManager.color(hot || creatingNew ? ThemeToken.ON_BACKGROUND : ThemeToken.ON_BACKGROUND_SECONDARY);
        int lift = creatingNew ? 0 : createCardCentreOffset(this.font.lineHeight);
        com.aurora.client.ui.util.RenderUtil.drawRoundedOutlineAA(ctx, x + w / 2f - 11, y + lift + ICON_Y - 11, 22, 22,
                ICON_EM / 2f, 1.2f, ink);
        MaterialIconRenderer.drawIcon(ctx, this.font, ADD_GLYPH, x + w / 2f, y + lift + ICON_Y, 16f, ink);
        if (!creatingNew) {
            AuroraFontRenderer.drawCentered(ctx, this.font, fitName("New profile"), x + w / 2, y + lift + NAME_Y, ink);
            return;
        }

        // "Create" confirm button on the card's bottom line — surface
        // painted in the glass pass; this draws the label.
        syncCreateControl(x, y, mouseX, mouseY);
        Button cb = createBtn();
        cb.render(ctx, x + INSET, y + LOWER_BTN_Y, btnW(), BTN_H, mouseX, mouseY);
    }

    /**
     * How far the resting "New profile" group (the 22px circle at
     * {@link #ICON_Y} and the label at {@link #NAME_Y}) moves down to sit in
     * the card's vertical centre.
     */
    static int createCardCentreOffset(int lineHeight) {
        int top = ICON_Y - 11, bottom = NAME_Y + lineHeight;
        return (CARD_H - (bottom - top)) / 2 - top;
    }

    // ------------------------------------------------------------------
    //  Input
    // ------------------------------------------------------------------

    @Override
    public boolean mouseClicked(MouseButtonEvent _ev, boolean _doubleClicked) {
        // Waiting for a hotkey: the next press cancels the capture and is
        // consumed (the Keybind setting's rule).
        if (capturingHotkey != null) {
            stopCapture();
            return true;
        }
        if (searchField != null && _ev.button() == InputConstants.MOUSE_BUTTON_LEFT) {
            boolean inSearch = searchField.isMouseOver(_ev.x(), _ev.y());
            searchField.setFocused(inSearch);
            if (inSearch) {
                commitEditors();
                searchField.mouseClicked(_ev, _doubleClicked);
                return true;
            }
        }
        return super.mouseClicked(_ev, _doubleClicked);
    }

    @Override
    protected boolean editorClickFirst(MouseButtonEvent _ev, boolean _doubleClicked) {
        EditBox field = layoutEditField();
        return field != null && field.mouseClicked(_ev, _doubleClicked);
    }

    @Override
    protected boolean rowAreaClickFirst(double mouseX, double mouseY) {
        // The "New profile" card, at its LIVE geometry (leading row 0 at the
        // current scroll) and only inside the clip band.
        var box = contentLayout().byId(LEADING_ROW);
        if (box == null) return false;
        int cardX = (int) box.x(), cardY = (int) box.y(layoutScroll());
        if (!creatingNew) {
            if (contentLayout().contains(box, mouseX, mouseY, layoutScroll())) {
                beginCreate();
                return true;
            }
            return false;
        }
        // "Create" confirm button in the create card — routed through its
        // semantic control. C-8: the hit test uses the create row's LIVE
        // geometry (leading row 0 at the current scroll), never the
        // control's possibly-stale bounds — the render walk only re-syncs
        // them while the row is visible — and availability is the control's
        // own clip-band gate, so a create row scrolled out of the band can
        // neither create nor fall through onto anything. Clicks within the
        // button's rect are CONSUMED even when the gate rejects them (empty
        // name, scrolled-away row): an unconsumed click would fall through
        // onto whatever lies under it. A rejected click is inert — no
        // animation, no sound, no create, no fall-through.
        int btnX = cardX + INSET;
        int btnY = cardY + LOWER_BTN_Y;
        boolean inButton = mouseX >= btnX && mouseX < btnX + btnW()
                && mouseY >= btnY && mouseY < btnY + BTN_H;
        if (!inButton) return false;
        if (createControl.isAvailable()) {
            createControl.activateFromPointer(mouseX, mouseY, com.mojang.blaze3d.platform.InputConstants.MOUSE_BUTTON_LEFT);
        }
        return true;
    }

    @Override
    protected boolean rowClicked(double mouseX, double mouseY, com.aurora.client.ui.layout.ScreenLayout.Box box, String name) {
        // The card's controls see the click first, through their semantic
        // controls (enabled gate + exactly-once activation + sound + focus).
        SemanticActionControl options = optionsControls.get(name);
        if (options != null && options.activateFromPointer(mouseX, mouseY, InputConstants.MOUSE_BUTTON_LEFT)) {
            return true; // the options screen opened; nothing here to focus
        }
        SemanticActionControl hotkey = hotkeyControls.get(name);
        if (hotkey != null && hotkey.activateFromPointer(mouseX, mouseY, InputConstants.MOUSE_BUTTON_LEFT)) {
            this.setFocused(hotkey);
            return true;
        }

        // The name line renames; everywhere else on the card switches.
        int nameLeft = editorFieldX((int) box.x());
        int nameTop = (int) box.y(layoutScroll()) + editorFieldYOffset();
        if (mouseX >= nameLeft && mouseX < nameLeft + nameColumnWidth()
                && mouseY >= nameTop && mouseY < nameTop + 16) {
            startEditing(name, name);
            return true;
        }

        // Clicking the current card also supersedes a switch that is still loading.
        // (The base's band + X-extent test is what gives the body click its
        // horizontal bound.)
        var profiles = ProfileManager.getInstance();
        commitEditors();
        profiles.switchAsync(name, net.minecraft.client.Minecraft.getInstance()::execute)
                .thenAccept(applied -> {
                    if (applied && com.aurora.client.config.ConfigRecoveryNotices.isEmpty()) flash("Switched to " + name);
                });
        return true;
    }

    @Override
    public boolean keyPressed(net.minecraft.client.input.KeyEvent _kev) {
        int key = _kev.key();
        // Hotkey capture owns the keyboard: Esc or Backspace clears it; Ctrl,
        // Shift or Alt held waits for a second key (owner request 2026-11-12).
        if (capturingHotkey != null) {
            boolean clear = key == InputConstants.KEY_ESCAPE || key == InputConstants.KEY_BACKSPACE;
            Integer done = capture.press(clear ? AuroraKey.UNBOUND
                    : com.aurora.client.adapter.NativeKeyboard.toStored(key), clear);
            if (done != null) commitCapture(capturingHotkey, done);
            return true;
        }
        if (key == InputConstants.KEY_K && _kev.hasControlDownWithQuirk()) {
            com.aurora.client.adapter.NativeUi.setScreen(this.minecraft, SplitMenu.globalSearch(this));
            return true;
        }
        // C-8: the create editor follows the base rename contract — a field
        // scrolled out of the clip band is SUSPENDED (no keys routed), not
        // cancelled; scrolling back restores typing with focus and value.
        if (createField != null && createField.isFocused() && editFieldVisible()) {
            if (key == InputConstants.KEY_RETURN || key == InputConstants.KEY_NUMPADENTER) {
                commitCreate();
                return true;
            }
            if (key == InputConstants.KEY_ESCAPE) {
                cancelCreate();
                return true;
            }
            if (createField.keyPressed(_kev)) return true;
        }
        if (key == InputConstants.KEY_F && _kev.hasControlDown() && searchField != null) {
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
        if (searchField != null && searchField.isFocused()) {
            if (key == InputConstants.KEY_ESCAPE) {
                searchField.setFocused(false);
                return true;
            }
            if (key != InputConstants.KEY_ESCAPE && searchField.keyPressed(_kev)) {
                scroll.set(0);
                return true;
            }
        }
        // The base handles the rename field's ENTER/ESCAPE/forwarding.
        return super.keyPressed(_kev);
    }

    @Override
    public boolean keyReleased(net.minecraft.client.input.KeyEvent _kev) {
        // A modifier released before a second key binds the modifier itself.
        if (capturingHotkey != null) {
            Integer done = capture.release(com.aurora.client.adapter.NativeKeyboard.toStored(_kev.key()));
            if (done != null) commitCapture(capturingHotkey, done);
            return true;
        }
        return super.keyReleased(_kev);
    }

    @Override
    public boolean charTyped(net.minecraft.client.input.CharacterEvent _ev) {
        if (createField != null && createField.isFocused() && editFieldVisible()
                && createField.charTyped(_ev)) return true;
        if (searchField != null && searchField.isFocused() && searchField.charTyped(_ev)) {
            scroll.set(0);
            return true;
        }
        return super.charTyped(_ev);
    }

    // ------------------------------------------------------------------
    //  Editor lifecycle (create editor + rename apply)
    // ------------------------------------------------------------------

    private void beginCreate() {
        commitEditors();
        creatingNew = true;
        maxScroll();
        if (searchField != null) searchField.setFocused(false);
        createField = new EditBox(this.font, 0, 0, nameColumnWidth(), 16, Component.literal("Name"));
        createField.setMaxLength(ProfileNameValidator.MAX_NAME_LENGTH);
        createField.setHint(Component.literal("Name…")); // the field's own placeholder, above its fill
        // Live recompute (design language §11.12): the message appears while
        // the typed name is refusable ("Name already used"), clears when it is
        // acceptable, and the Create gate follows the same state.
        createField.setResponder(value -> {
            String v = value.trim();
            createError = v.isEmpty() ? null
                    : ProfileNameValidator.problem(v, ProfileManager.getInstance().listProfileNames(), null);
        });
        createField.setFocused(true);
        scroll.set(0);
    }

    /**
     * Applies the create editor. A refused name never cancels it: the field
     * stays open with the user's text and the message under it (design
     * language §11.12). Empty still cancels — the editor's cancel idiom.
     */
    private void commitCreate() {
        if (createField == null) return;
        String v = createField.getValue().trim();
        if (v.isEmpty()) { cancelCreate(); return; }
        String problem = ProfileNameValidator.problem(v, ProfileManager.getInstance().listProfileNames(), null);
        if (problem != null) {
            createError = problem;
            return;
        }
        cancelCreate();
        if (ProfileManager.getInstance().create(v)) flash("Created " + v);
        else flash("Could not create " + v);
    }

    private void cancelCreate() {
        creatingNew = false;
        createField = null;
        createError = null;
        createBtn = null;
    }

    /** Inline renames validate in the base ({@link ManagerListScreen#renameProblem}). */
    @Override
    protected String renameProblem(String oldName, String candidate) {
        return ProfileNameValidator.problem(candidate, ProfileManager.getInstance().listProfileNames(), oldName);
    }

    @Override
    protected void applyRename(String oldName, String newValue) {
        // Renaming to the same name is a no-op (no manager call, no toast).
        if (newValue.equals(oldName)) return;
        ProfileManager.getInstance().renameAsync(oldName, newValue).thenAccept(ok -> {
            if (Boolean.TRUE.equals(ok)) {
                flash("Renamed → " + newValue);
            } else {
                // Unreachable through the field's own validation (renameProblem);
                // kept for an I/O refusal, which the field could not predict.
                flash("Could not rename to " + newValue);
            }
        });
    }

    @Override
    protected void commitEditors() {
        if (creatingNew) commitCreate();
        commitEdit();
    }

    /** Toast from the options screen once it returns here (same package). */
    void notice(String text) {
        flash(text);
    }

    // ------------------------------------------------------------------
    //  Frame tails (screen-owned order)
    // ------------------------------------------------------------------

    @Override
    protected void paintEditorGlassPass(GuiGraphicsExtractor ctx, List<String> rows, int listX) {
        // Position ALWAYS (fresh bounds every frame — a hidden editor must
        // never keep a stale rect its last visible frame could leave in the
        // band), then paint only when a pixel is visible. The base scissors
        // this call to the list clip (C-8).
        EditBox field = layoutEditField();
        if (field == null || !editFieldVisible()) return;
        if (field instanceof GlassEditBox glassField) glassField.aurora$renderGlassPass(ctx);
    }

    @Override
    protected void paintTail(GuiGraphicsExtractor ctx, int mouseX, int mouseY, float delta,
                             List<String> rows, int listX) {
        // Inline editors render on top so the caret draws above row fills,
        // and UNDER THE LIST CLIP (C-8 — renderEditorClipped): a partially
        // visible editor paints only its visible pixels, a fully hidden one
        // nothing (bounds still refreshed above via the glass-pass layout).
        // Their surface was painted in the glass pass; this is content only.
        EditBox editor = layoutEditField();
        if (editor != null && editFieldVisible()) {
            renderEditorClipped(ctx, editor, listX, mouseX, mouseY, delta);
            // The refusal message under whichever inline editor is open —
            // the create field or the rename field (design language §11.12).
            renderFieldMessage(ctx, editor, creatingNew ? createError : editorError, listX);
        }

        if (packsChip != null) {
            FeatureSetting.hoverTooltip(packsChip, PACK_HINT, packsChip.getX(), packsChip.getY(),
                    packsChip.getWidth(), packsChip.getHeight(), mouseX, mouseY);
        }
        if (controlsChip != null) {
            FeatureSetting.hoverTooltip(controlsChip, ProfileSettings.CONTROLS.enabled(AuroraConfig.get())
                            ? "On: each profile keeps its own key bindings, Aurora's and Minecraft's, and switching applies them."
                            : "Off: key bindings stay the same whichever profile is active.",
                    controlsChip.getX(), controlsChip.getY(), controlsChip.getWidth(), controlsChip.getHeight(),
                    mouseX, mouseY);
        }

        // One tooltip key for every chip: a frame with no chip under the
        // pointer passes an empty rect, which resets the dwell.
        boolean capturing = hoveredChip != null && hoveredChip.equals(capturingHotkey);
        String chipTip;
        if (capturing) {
            chipTip = "Press the key that switches to this profile in game. Hold Ctrl, Shift or Alt first for a combination. Esc or Backspace clears it.";
        } else {
            String conflictTip = null;
            if (hoveredChip != null) {
                int hk = ProfileManager.getInstance().hotkey(hoveredChip);
                if (hk >= 0) {
                    conflictTip = com.aurora.client.util.KeybindConflicts.tooltip(
                            com.aurora.client.util.KeybindConflictLookup.conflictsForProfile(hoveredChip, hk));
                }
            }
            chipTip = conflictTip != null
                    ? conflictTip + " — Click to change."
                    : "Click to set the key that switches to this profile in game.";
        }
        FeatureSetting.hoverTooltip(hoveredChip, chipTip,
                hoveredChip == null ? -1000 : hoveredChipX, hoveredChipY, btnW(), BTN_H, mouseX, mouseY);

        // Toast (above the editor here — this screen's historical order;
        // the Waypoint screen draws it the other way around).
        renderToast(ctx);
    }
}
