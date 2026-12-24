package dev.phenomena.gui.screens;

import com.aurora.client.adapter.NativeGui;

import com.aurora.client.ui.component.MaterialSurface;
import com.aurora.client.ui.util.AuroraFontRenderer;
import com.aurora.client.ui.util.MaterialIconRenderer;
import com.aurora.client.ui.util.SplitLayout;
import com.aurora.client.ui.util.UiDensity;
import com.aurora.client.screen.IconCatalog;
import com.aurora.client.ui.util.MenuScaleContext;
import com.mojang.blaze3d.platform.InputConstants;
import com.aurora.client.config.AuroraConfig;
import com.aurora.client.memory.MemoryThumbnails;
import com.aurora.client.memory.MemoryViewer;
import com.aurora.client.ui.util.OverlayLayout;
import com.aurora.client.util.SmoothScroll;
import dev.phenomena.PhenomenaClient;
import dev.phenomena.gui.Notices;
import dev.phenomena.gui.components.*;
import dev.phenomena.gui.pixel.Pixel;
import dev.phenomena.gui.theme.Theme;
import dev.phenomena.gui.ui.Layout;
import dev.phenomena.gui.ui.Layout.Rect;
import dev.phenomena.gui.ui.UiState;
import dev.phenomena.gui.ui.UiState.Tab;
import java.util.*;
import java.util.function.*;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.components.events.GuiEventListener;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.Component;


/**
 * The Phenomena dashboard: header, persistent primary tabs, a contextual heading with optional
 * section chips, and one clipped scroll area. Navigation state lives in {@link UiState} so tabs,
 * sections, filters and scroll positions survive switching and reopening. Combat tracking never
 * depends on this screen being open.
 */
public final class PhenomenaScreen extends NativeGui.ScreenBase implements com.aurora.client.ui.component.ThemedScreen, MemoryViewer.ReviewSource {
  private final Screen parent;
  final CaptureStatus capture = new CaptureStatus();
  private boolean namesHidden;
  private String opponentLabel;
  private boolean numbered;

  private boolean privacyChanged() {
    var cfg = AuroraConfig.get();
    return namesHidden != com.aurora.client.util.StreamerMode.hideOtherNames()
        || (namesHidden && (!Objects.equals(opponentLabel, cfg.streamerOpponentLabel)
            || numbered != cfg.streamerOpponentNumbered));
  }
  final dev.phenomena.gui.MemoryLink replay = new dev.phenomena.gui.MemoryLink();
  private int builtReplay;
  @Override public boolean parentGlassOnly() { return true; }
  @Override public boolean splitInspector() { return true; }
  @Override public boolean compactText() { return true; }
  /** One primary tab. */
  public interface Page {
    String title();

    /** Right-aligned context text beside the title, or null. */
    default String context() {
      return null;
    }

    /** Section chips under the title, or an empty list. */
    default List<String> sections() {
      return List.of();
    }

    default int section() {
      return 0;
    }

    default void section(int index) {}

    /** Fixed controls aligned right on the title row (dropdowns, actions). */
    default List<AbstractWidget> toolbar(PhenomenaScreen s) {
      return List.of();
    }

    void build(Content c);

    /**
     * State the built page depends on beyond the recording history (feature on/off, a manual
     * session); the screen rebuilds when it changes. Null when the page has none.
     */
    default Object liveKey() {
      return null;
    }
  }

  public final UiState state = UiState.SESSION;
  private final Map<Tab, Page> pages = new EnumMap<>(Tab.class);
  private final List<Content.Item> items = new ArrayList<>();
  private final List<KButton> tabButtons = new ArrayList<>();
  /** Body holds the widgets, viewport is the scroll track, restClip hides partial rows and charts before scrolling. */
  private Rect frame, body, viewport, restClip;
  private int divider, contentLeft, sectionInset, toolsLeft, headerEnd;
  private boolean scopeInHeader;
  private static final String MORE = IconCatalog.glyph("expand_more");
  private static final String PULSE = IconCatalog.glyph("monitor_heart");
  private static final String[] ICONS = {"dashboard", "straighten", "my_location", "vertical_align_top", "history", "settings"};
  private int contentHeight, scroll, tabsY, titleY, footerRule;
  private final SmoothScroll focusScroll = new SmoothScroll(20).boundedMotion();
  private Popup popup;
  private Popup.Dropdown closingDropdown;
  private boolean draggingBar;
  /** Pointer offset from the thumb's top edge while dragging, so the thumb never jumps. */
  private double barGrab;
  private long builtVersion = -1;
  private Object builtKey;
  private float indicatorX = -1;
  private Consumer<KeyEvent> keyCapture;

  public static PhenomenaScreen destination(Screen parent, String target) {
    return new PhenomenaScreen(parent).showSetting(target);
  }

  public PhenomenaScreen() { this(null); }
  public PhenomenaScreen(Screen parent) {
    super(Component.literal("Pulsar"));
    this.parent = parent;
    PhenomenaClient.ensureReady();
    capture.refresh();
    pages.put(Tab.OVERVIEW, new OverviewPage(this));
    pages.put(Tab.REACH, new ReachPage(this));
    pages.put(Tab.AIM, new AimPage(this));
    pages.put(Tab.JUMP, new JumpPage(this));
    pages.put(Tab.HISTORY, new HistoryPage(this));
    pages.put(Tab.SETTINGS, new SettingsPage(this));
  }

  public PhenomenaScreen(Screen parent, String fightId, java.nio.file.Path file) {
    this(parent);
    replay.prefer(fightId, file);
  }

  @Override
  public MemoryViewer.Destination returnTo(java.nio.file.Path file) {
    // UiState.SESSION holds the current page, filters and selection. Never reuse the in-world parent.
    var previous = parent instanceof com.aurora.client.memory.MemoryLibraryScreen library
        ? library.returnTo(file) : null;
    var fight = replay.selectedId();
    return new MemoryViewer.Destination("Pulsar", () -> new PhenomenaScreen(
        previous == null ? new TitleScreen() : previous.screen().get(), fight, file));
  }

  void locateClip() {
    var entry = replay.otherVersion();
    if (entry == null) return;
    // A fight opened from Memories returns to that library instead of nesting the two screens.
    var library = parent instanceof com.aurora.client.memory.MemoryLibraryScreen existing
        ? existing : new com.aurora.client.memory.MemoryLibraryScreen(this);
    library.locate(entry);
    com.aurora.client.adapter.NativeUi.setScreen(minecraft, library);
  }

  public Page page() {
    return pages.get(state.tab);
  }

  // ---- layout --------------------------------------------------------------

  @Override
  protected void init() {
    capture.refresh();
    if (privacyChanged()) {
      namesHidden = com.aurora.client.util.StreamerMode.hideOtherNames();
      opponentLabel = AuroraConfig.get().streamerOpponentLabel;
      numbered = AuroraConfig.get().streamerOpponentNumbered;
      ((HistoryPage) pages.get(Tab.HISTORY)).resetLabels();
      replay.refreshLabels();
    }
    state.maskHistory(namesHidden);
    popup = null;
    closingDropdown = null;
    for (var item : items) if (item.block() != null) item.block().close();
    items.clear();
    tabButtons.clear();
    boolean compact = tight();
    var bounds = SplitLayout.resolve(width, height).frame();
    frame = new Rect(bounds.x(), bounds.y(), bounds.width(), bounds.height());
    divider = frame.x() + Math.clamp(frame.w() / 4, 118, 152);
    contentLeft = divider + UiDensity.FRAME_EDGE;
    sectionInset = state.tab == Tab.SETTINGS ? Content.SECTION_PAD : 0;
    tabsY = frame.y() + 48;
    int tabH = Math.clamp((frame.h() - 112) / 6, 24, 29);
    for (var t : Tab.values()) {
      var b = new KButton(t.label, KButton.Style.TAB, () -> t.label, () -> selectTab(t))
          .navigation(ICONS[t.ordinal()]).selected(() -> state.tab == t);
      b.setX(frame.x() + 10);
      b.setY(tabsY + t.ordinal() * tabH + (t.ordinal() >= 4 ? 13 : 0));
      b.size(divider - frame.x() - 20, tabH - 3);
      tabButtons.add(addRenderableWidget(b));
    }
    titleY = tabsY + 5;
    var page = page();

    // The range picker shares the heading when the count and both actions fit.
    var tools = page.toolbar(this);
    int tx = contentLeft + toolbarWidth();
    headerEnd = frame.right() - UiDensity.FRAME_EDGE - UiDensity.HEADER_BUTTON_W - 8;
    if (page instanceof HistoryPage history) {
      var record = history.recordButton();
      int available = headerEnd - contentLeft - font.width(AuroraFontRenderer.role(Tab.HISTORY.label, AuroraFontRenderer.Role.TITLE)) - 6;
      int buttonW = Math.min(available, record.preferredWidth(font) + 6);
      history.headerRecording(buttonW >= 78);
      if (buttonW >= 78) {
        int h = UiDensity.HEADER_BUTTON_H;
        headerEnd -= buttonW;
        record.setX(headerEnd);
        record.setY(frame.y() + UiDensity.headerTop(h));
        addRenderableWidget(record.size(buttonW, h));
      }
    }
    scopeInHeader = tools.size() == 1 && tools.getFirst() instanceof KButton b && b.id.equals("scope")
        && headerEnd - contentLeft - tools.getFirst().getWidth() >=
            font.width(AuroraFontRenderer.role(state.tab.label, AuroraFontRenderer.Role.TITLE)) + 76;
    if (scopeInHeader) tx = headerEnd;
    int toolH = scopeInHeader ? UiDensity.HEADER_BUTTON_H : compact ? 16 : UiDensity.FIELD_H;
    int toolY = scopeInHeader ? frame.y() + UiDensity.headerTop(toolH) : titleY + 4 - toolH / 2;
    for (int i = tools.size() - 1; i >= 0; i--) {
      var w = tools.get(i);
      tx -= w.getWidth();
      w.setX(tx);
      w.setY(toolY);
      w.setHeight(toolH);
      addRenderableWidget(w);
      tx -= 4;
    }

    toolsLeft = tx;
    int y = toolY + toolH + 7;
    // With no title of its own (it would repeat the tab), no context and no toolbar, the title row
    // holds nothing: the page starts under the tabs instead of below an empty band.
    if (scopeInHeader || (tools.isEmpty() && page.context() == null && page.title().equals(state.tab.label)))
      y = tabsY + 3;
    var sections = page.sections();
    if (!sections.isEmpty()) {
      var rects =
          Layout.wrap(
              sections, s -> font.width(s), contentLeft, y, toolbarWidth(), 19, 8, 3);
      for (int i = 0; i < sections.size(); i++) {
        int idx = i;
        var r = rects.get(i);
        var chip =
            new KButton(
                    "section:" + sections.get(i),
                    KButton.Style.CHIP,
                    () -> sections.get(idx),
                    () -> {
                      page.section(idx);
                      rebuild();
                    })
                .selected(() -> page.section() == idx);
        chip.setX(r.x());
        chip.setY(r.y());
        chip.size(r.w(), r.h());
        addRenderableWidget(chip);
      }
      y += Layout.rowsHeight(rects, y) + (compact ? 5 : 7);
    }
    // The status line keeps the frame room under it (one text line above FRAME_EDGE).
    int footerH = (compact ? 15 : 19) + com.aurora.client.ui.util.UiDensity.FRAME_EDGE;
    viewport = new Rect(contentLeft + sectionInset, y,
        frame.right() - contentLeft - UiDensity.scrollRightInset() - 2 * sectionInset,
        Math.max(20, frame.bottom() - footerH - y - 4));
    footerRule = viewport.bottom() + 2;
    if (state.tab != Tab.HISTORY || state.detail)
      viewport = new Rect(viewport.x(), viewport.y(), viewport.w(), viewport.h() - 10);
    Viewport.set(viewport);
    var content = new Content(this, viewport.w(), viewport.h(), compact);
    if (PhenomenaClient.history.isEmpty() || (state.tab != Tab.HISTORY && state.tab != Tab.OVERVIEW))
      replay.select(null);
    page.build(content);
    builtReplay = replay.version();
    content.finishSections();
    contentHeight = content.height();
    // Keep the full scroll range even when the resting viewport stops at a row boundary.
    body = viewport;
    restClip = content.restBottom > 0 && content.restBottom < body.h() && contentHeight > body.h()
        ? new Rect(body.x(), body.y(), body.w(), content.restBottom) : body;
    if (content.fixedHeight > 0) {
      int fixed = content.fixedHeight;
      viewport = new Rect(body.x(), body.y() + fixed, body.w(), body.h() - fixed - content.fixedBottom);
      contentHeight -= fixed;
    }
    for (var item : content.items) {
      items.add(item);
      if (item.widget() != null) addWidget(item.widget());
    }
    boolean loadingHistory = state.tab == Tab.HISTORY && (state.detail
        ? state.selectedFight != null && (replay.looking() || dev.phenomena.gui.DataCache.loading(state.selectedFight))
        : (replay.looking() || replay.checkingHistory())
            && (!state.historyQuery.isBlank() || state.replayFilter != com.aurora.client.pulsar.PulsarMemory.ReplayFilter.ALL));
    scroll = state.clampScroll(contentHeight, viewport.h(), loadingHistory);
    focusScroll.set(scroll);
    placeWidgets();

    var close =
        new KButton("Done", KButton.Style.PRIMARY, this::onClose).tooltip("Escape · Dashboard key " + keyName());
    // The header action every Aurora window uses (was 48x16).
    int doneW = com.aurora.client.ui.util.UiDensity.HEADER_BUTTON_W, doneH = com.aurora.client.ui.util.UiDensity.HEADER_BUTTON_H;
    close.size(doneW, doneH);
    close.setX(frame.right() - com.aurora.client.ui.util.UiDensity.FRAME_EDGE - doneW);
    close.setY(frame.y() + com.aurora.client.ui.util.UiDensity.headerTop(doneH));
    addRenderableWidget(close);
    builtVersion = PhenomenaClient.historyVersion;
    builtKey = page.liveKey();
  }

  private Rect visibleBody() { return scroll == 0 ? restClip : body; }

  private void placeWidgets() {
    Viewport.set(visibleBody());
    for (var item : items) {
      if (item.widget() == null) continue;
      item.widget().setX(viewport.x() + item.x() + item.insetX());
      // When only rows scroll, every control (including the list's own bounds) stays fixed.
      item.widget().setY(body.y() + item.y() + item.insetY() - pageScroll());
      if (item.widget() instanceof FightList list) list.scrollRows(scroll - pageScroll());
    }
  }

  private int pageScroll() {
    return body.y() == viewport.y() ? scroll : 0;
  }

  /** Rebuild the current page, keeping scroll and restoring keyboard focus by widget id. */
  public void rebuild() {
    String focusId = idOf(getFocused());
    rebuildWidgets();
    if (focusId != null)
      for (var child : children())
        if (focusId.equals(idOf(child))) {
          setFocused(child);
          break;
        }
  }

  private static String idOf(GuiEventListener l) {
    if (l instanceof KButton b) return "b:" + b.id;
    if (l instanceof KSlider s) return "s:" + s.id;
    if (l instanceof FightList) return "list";
    if (l instanceof EditBox) return "search";
    if (l instanceof ReadableBlock b) return "read:" + b.getMessage().getString();
    return null;
  }

  /**
   * Opens on the Settings section holding the setting an Aurora search matched ({@code label} is
   * the matched row's label in Pulsar's feature entry); an unknown label opens Settings' first
   * section. Returns this screen.
   */
  public PhenomenaScreen showSetting(String label) {
    if (label == null) return this;
    state.destination(label);
    return this;
  }

  void combatSettings(boolean targets) {
    state.destination("combat");
    ((SettingsPage) pages.get(Tab.SETTINGS)).focusCombat(targets);
    rebuild();
  }

  void resetWindow() {
    state.resetWindow();
    ((HistoryPage) pages.get(Tab.HISTORY)).resetLabels();
    rebuild();
  }

  public void selectTab(Tab t) {
    if (state.tab == t) return;
    state.select(t);
    rebuild();
  }

  public void setScroll(int value) {
    applyScroll(value);
    focusScroll.set(scroll);
  }

  private void applyScroll(int value) {
    scroll = Math.max(0, Math.min(Math.max(0, contentHeight - viewport.h()), value));
    state.setScroll(scroll);
    placeWidgets();
  }

  /** Reveal a band in the scrolling page after its controls have been rebuilt. */
  void revealContent(int top, int bottom) {
    int y = body.y() - pageScroll();
    if (y + top >= viewport.y() && y + bottom <= visibleBody().bottom()) return;
    reveal(y + top, y + bottom);
  }

  /** Scrolls so an absolute screen-space band becomes visible. */
  public void reveal(int top, int bottom) {
    int max = Math.max(0, contentHeight - viewport.h());
    double target = OverlayLayout.scrollToReveal(focusScroll.target(), max, top + scroll, bottom + scroll,
        viewport.y(), viewport.bottom(), 8);
    if (Theme.reducedMotion() || AuroraConfig.get().reducedMotion) setScroll((int) target);
    else if (target != focusScroll.target()) focusScroll.retarget(target, max);
  }

  @Override
  public void setFocused(GuiEventListener listener) {
    // A click can replace the page before vanilla tries to focus the widget that handled it.
    if ((listener instanceof ReadableBlock || listener instanceof KButton) && !children().contains(listener)) return;
    super.setFocused(listener);
    if (listener instanceof AbstractWidget w && viewport != null)
      for (var item : items)
        if (item.widget() == w) {
          if (w instanceof FightList list) { list.revealSelection(); break; }
          if (body.y() != viewport.y()) break;
          if (w instanceof ReadableBlock readable) { readable.revealFocus(); break; }
          int top = viewport.y() + item.y() - scroll;
          reveal(top, top + item.h());
          break;
        }
  }

  // ---- popups & helpers for pages -----------------------------------------

  public KButton dropdown(
      String id, Supplier<String> label, List<String> options, IntSupplier current, IntConsumer pick) {
    KButton[] self = new KButton[1];
    self[0] =
        new KButton(
            id,
            KButton.Style.NORMAL,
            label,
            () -> {
              var b = self[0];
              popup =
                  new Popup.Dropdown(
                      new Rect(b.getX(), b.getY(), b.getWidth(), b.getHeight()),
                      options,
                      current.getAsInt(),
                      i -> {
                        pick.accept(i);
                        rebuild();
                      },
                      frame);
            });
    self[0].chevron();
    self[0].setWidth(font.width(label.get()) + 20 + KButton.CHEVRON_SLOT);
    return self[0];
  }

  public void confirm(String title, String message, String action, Runnable run) {
    popup = new Popup.Confirm(title, message, action, run);
  }

  public boolean popupOpen() {
    return popup != null;
  }

  private void dismissPopup(Popup dismissed) {
    if (popup == dismissed) popup = null;
    if (dismissed instanceof Popup.Dropdown dropdown) {
      dropdown.dismiss();
      closingDropdown = dropdown;
    }
  }

  /** Routes the next key press to the capture (key rebinding). */
  public void captureKey(Consumer<KeyEvent> capture) {
    keyCapture = capture;
  }

  public boolean capturing() {
    return keyCapture != null;
  }

  /** True for widgets inside the scroll area (used by layout checks). */
  public boolean isContentWidget(GuiEventListener l) {
    for (var item : items) if (item.widget() == l) return true;
    return false;
  }

  int toolbarWidth() {
    return frame.right() - contentLeft - UiDensity.scrollRightInset();
  }

  public int contentWidth() {
    return viewport == null ? 200 : viewport.w();
  }

  // ---- input ---------------------------------------------------------------

  @Override
  public boolean mouseClicked(MouseButtonEvent e, boolean doubleClick) {
    if (popup != null) {
      Popup active = popup;
      if (!active.click(e.x(), e.y())) dismissPopup(active);
      return true;
    }
    var bar = scrollTrack();
    if (bar != null && e.button() == InputConstants.MOUSE_BUTTON_LEFT && e.x() >= bar.x() - 2 && e.x() < bar.right() + 2 && bar.contains(bar.x(), e.y())) {
      draggingBar = true;
      var thumb = Layout.thumb(bar, contentHeight, scroll);
      // On the thumb, keep the grab point; on the track, centre the thumb on the pointer.
      barGrab = thumb != null && e.y() >= thumb.y() && e.y() < thumb.y() + thumb.h()
          ? e.y() - thumb.y()
          : thumb == null ? 0 : thumb.h() / 2.0;
      dragBar(e.y());
      return true;
    }
    return super.mouseClicked(e, doubleClick);
  }

  @Override
  public boolean mouseDragged(MouseButtonEvent e, double dx, double dy) {
    if (popup != null) return true;
    if (draggingBar) {
      dragBar(e.y());
      return true;
    }
    return super.mouseDragged(e, dx, dy);
  }

  @Override
  public boolean mouseReleased(MouseButtonEvent e) {
    if (popup != null) return true;
    draggingBar = false;
    return super.mouseReleased(e);
  }

  private void dragBar(double y) {
    var track = scrollTrack();
    if (track == null) return;
    setScroll(Layout.scrollForThumb(track, contentHeight, (int) Math.round(y - barGrab)));
  }

  private Rect scrollTrack() {
    if (viewport == null || contentHeight <= viewport.h()) return null;
    return new Rect(viewport.right() + sectionInset + UiDensity.SCROLLBAR_GAP, viewport.y(), com.aurora.client.ui.util.UiDensity.SCROLLBAR_W, viewport.h());
  }

  @Override
  public boolean mouseScrolled(double x, double y, double h, double v) {
    if (popup != null) {
      popup.scroll(v);
      return true;
    }
    if (viewport != null && contentHeight > viewport.h()) {
      focusScroll.wheel(v, Layout.wheelStep(viewport.h()), contentHeight - viewport.h());
      return true;
    }
    return super.mouseScrolled(x, y, h, v);
  }

  @Override
  public boolean keyPressed(KeyEvent e) {
    if (popup != null) {
      Popup active = popup;
      if (!active.key(e.key())) dismissPopup(active);
      return true;
    }
    if (keyCapture != null) {
      var capture = keyCapture;
      keyCapture = null;
      capture.accept(e);
      return true;
    }
    if (page() instanceof HistoryPage history && history.searchKey(e)) return true;
    if (getFocused() instanceof FightList list && list.keyPressed(e)) return true;
    boolean typing = getFocused() instanceof EditBox;
    if (!typing) {
      switch (e.key()) {
        case InputConstants.KEY_PAGEDOWN -> {
          setScroll(scroll + viewport.h() - 20);
          return true;
        }
        case InputConstants.KEY_PAGEUP -> {
          setScroll(scroll - viewport.h() + 20);
          return true;
        }
        case InputConstants.KEY_HOME -> {
          setScroll(0);
          return true;
        }
        case InputConstants.KEY_END -> {
          setScroll(contentHeight);
          return true;
        }
        case InputConstants.KEY_1,
            InputConstants.KEY_2,
            InputConstants.KEY_3,
            InputConstants.KEY_4,
            InputConstants.KEY_5,
            InputConstants.KEY_6 -> {
          selectTab(Tab.values()[e.key() - InputConstants.KEY_1]);
          return true;
        }
        default -> {}
      }
      int binding = com.aurora.client.config.AuroraConfig.get().pulsarKey;
      if (binding >= 0 && com.aurora.client.adapter.NativeKeyboard.toStored(e.key()) == com.aurora.client.util.KeyCombo.key(binding)
          && (com.aurora.client.util.AuroraKey.heldModifiers() & com.aurora.client.util.KeyCombo.modifiers(binding)) == com.aurora.client.util.KeyCombo.modifiers(binding)) {
        onClose();
        return true;
      }
    }
    // Arrow keys on a focused tab switch tabs, matching common tab-strip behavior.
    if (getFocused() instanceof KButton b && tabButtons.contains(b)
        && (e.key() == InputConstants.KEY_LEFT || e.key() == InputConstants.KEY_RIGHT
            || e.key() == InputConstants.KEY_UP || e.key() == InputConstants.KEY_DOWN)) {
      int count = Tab.values().length;
      int i = (state.tab.ordinal() + (e.key() == InputConstants.KEY_LEFT || e.key() == InputConstants.KEY_UP ? count - 1 : 1)) % count;
      selectTab(Tab.values()[i]);
      setFocused(tabButtons.get(i));
      return true;
    }
    return super.keyPressed(e);
  }

  @Override public boolean charTyped(net.minecraft.client.input.CharacterEvent event) {
    return popup != null || super.charTyped(event);
  }

  @Override protected void updateNarrationState(net.minecraft.client.gui.narration.NarrationElementOutput output) {
    if (popup != null) output.add(net.minecraft.client.gui.narration.NarratedElementType.TITLE, popup.narration());
    else super.updateNarrationState(output);
  }

  @Override public Component getNarrationMessage() {
    String context = page().context();
    return Component.literal("Pulsar. " + page().title() + ". "
        + (context == null ? "" : context + ". ") + capture.view().footer());
  }

  // ---- lifecycle -------------------------------------------------------------

  @Override
  public void tick() {
    capture.refresh();
    replay.refresh();
    if (popup != null || draggingBar) return;
    boolean searching = page() instanceof HistoryPage history && history.queryChanged();
    if (searching || builtReplay != replay.version() || builtVersion != PhenomenaClient.historyVersion
        || !Objects.equals(builtKey, page().liveKey())) rebuild();
  }

  @Override
  public void onClose() {
    Viewport.set(null);
    com.aurora.client.adapter.NativeUi.setScreen(minecraft, parent);
  }

  @Override
  public void removed() {
    MemoryThumbnails.retireAll();
    PhenomenaClient.saveConfig();
    for (var item : items) if (item.block() != null) item.block().close();
    items.clear();
  }

  @Override
  public boolean isPauseScreen() {
    return false;
  }

  // ---- rendering -------------------------------------------------------------

  @Override
  public void extractBackground(GuiGraphicsExtractor g, int mx, int my, float delta) {
    if (!com.aurora.client.ui.component.GlassSurface.liveWorldBackdrop())
      com.aurora.client.ui.component.GlassSurface.renderMenuPanorama(this, g, delta);
  }

  @Override
  public void extractRenderState(GuiGraphicsExtractor g, int mx, int my, float delta) {
    if (privacyChanged()) rebuild();
    MemoryThumbnails.pumpUploads();
    focusScroll.reducedMotion(Theme.reducedMotion() || AuroraConfig.get().reducedMotion);
    focusScroll.advance(Math.max(0, contentHeight - viewport.h()));
    if (focusScroll.current() != scroll) applyScroll((int) focusScroll.current());
    var visible = visibleBody();
    Viewport.set(visible);
    com.aurora.client.ui.component.GlassSurface.beginGlassPass();
    com.aurora.client.ui.component.GlassSurface.container(g, frame.x(), frame.y(), frame.w(), frame.h(), Theme.radius());
    for (var child : children())
      if (child instanceof com.aurora.client.ui.component.GlassEditBox field) field.aurora$renderGlassPass(g);
    com.aurora.client.ui.component.GlassSurface.overlayDim(g, width, height);
    com.aurora.client.ui.component.MaterialSurface.parent(g, frame.x(), frame.y(), frame.w(), frame.h(), Theme.radius(),
        com.aurora.client.ui.component.MaterialSurface.frameInset(Theme.radius()));
    int mid = frame.y() + 25;
    int left = frame.x() + 16;
    var titleRole = AuroraFontRenderer.Role.TITLE;
    int baseline = AuroraFontRenderer.roleTextY(font, mid - 10, 20, titleRole);
    MaterialIconRenderer.drawIcon(g, font, PULSE, left + 6, mid, 15, Theme.ink());
    g.text(font, AuroraFontRenderer.role("Pulsar", titleRole), left + 19, baseline, Theme.TEXT(), false);
    g.fill(divider - 1, frame.y() + 9, divider, frame.bottom() - 9, Theme.BORDER_SOFT());
    int breakY = tabButtons.get(Tab.HISTORY.ordinal()).getY() - 8;
    g.fill(left, breakY, divider - 16, breakY + 1, Theme.BORDER_SOFT());
    g.text(font, AuroraFontRenderer.role(state.tab.label, titleRole), contentLeft, baseline, Theme.TEXT(), false);
    g.fill(contentLeft, tabsY - 5, frame.right() - UiDensity.FRAME_EDGE, tabsY - 4, Theme.BORDER_SOFT());
    int contextX = contentLeft;
    boolean titled = !page().title().equals(state.tab.label);
    if (titled) {
      var role = com.aurora.client.ui.util.AuroraFontRenderer.Role.HEADING;
      String fitted = com.aurora.client.ui.util.AuroraFontRenderer.ellipsizeRole(
          font, page().title(), Math.max(0, toolsLeft - contextX - 6), role);
      Component title = com.aurora.client.ui.util.AuroraFontRenderer.role(fitted, role);
      g.text(font, title, contextX, titleY, Theme.TEXT(), false);
      contextX += 6 + font.width(title);
    }
    // The context is a caption: on the page title's baseline, or centred on the toolbar row alone.
    String context = page().context();
    if (context != null && (scopeInHeader || state.tab == Tab.HISTORY) && !titled) {
      int start = contextX + font.width(AuroraFontRenderer.role(state.tab.label, titleRole)) + 10;
      int end = scopeInHeader ? toolsLeft : headerEnd;
      int room = end - 8 - start;
      g.text(font, AuroraFontRenderer.caption(AuroraFontRenderer.ellipsizeCaption(font, context, Math.max(0, room))),
          start, AuroraFontRenderer.captionBaseline(font, baseline, titleRole), Theme.MUTED(), false);
    } else if (context != null && toolsLeft - contextX > 40)
      g.text(font, com.aurora.client.ui.util.AuroraFontRenderer.caption(
              com.aurora.client.ui.util.AuroraFontRenderer.ellipsizeCaption(font, context, toolsLeft - contextX - 6)),
          contextX, titled
              ? com.aurora.client.ui.util.AuroraFontRenderer.captionBaseline(font, titleY, com.aurora.client.ui.util.AuroraFontRenderer.Role.HEADING)
              : com.aurora.client.ui.util.AuroraFontRenderer.captionY(font, titleY + 1, 0),
          Theme.DIM(), false);
    super.extractRenderState(g, mx, my, delta);

    MenuScaleContext.enableScissor(g, body.x() - sectionInset, body.y(), body.right() + sectionInset, visible.bottom());
    int top = body.y() - pageScroll();
    for (var item : items) {
      int iy = top + item.y();
      if (iy + item.h() < body.y() || iy >= visible.bottom()) continue;
      if (item.block() != null) item.block().render(g, viewport.x() + item.x(), iy, item.w(), item.h(), mx, my);
      else NativeGui.render(item.widget(), g, mx, my, delta);
    }
    g.disableScissor();
    // Aurora's scroll fades (DESIGN_LANGUAGE section 8): content leaving either edge softens
    // into the window tint instead of being sliced mid-line.
    int surface = com.aurora.client.ui.component.MaterialSurface.color(com.aurora.client.theme.ThemeToken.WINDOW_FILL);
    // A pinned table already has its own header. Leave the first complete row fully legible.
    boolean pinned = viewport.y() != body.y();
    com.aurora.client.util.ScrollFade.drawTop(g, viewport.x() - sectionInset, viewport.w() + 2 * sectionInset, viewport.y(),
        pinned ? 5 : com.aurora.client.util.ScrollFade.FADE_PX, scroll, surface);
    com.aurora.client.util.ScrollFade.drawBottom(g, viewport.x() - sectionInset, viewport.w() + 2 * sectionInset, Math.min(visible.bottom(), viewport.bottom()),
        pinned ? 5 : com.aurora.client.util.ScrollFade.BOTTOM_FADE_PX, Math.max(0, contentHeight - viewport.h()) - scroll, surface);
    var track = scrollTrack();
    if (track != null) {
      if (scroll + viewport.h() < contentHeight && viewport.bottom() < footerRule - 5 && !pinned)
        MaterialIconRenderer.drawIcon(g, font, MORE,
            contentLeft + toolbarWidth() / 2f, footerRule - 5, 10, Theme.MUTED());
      // Aurora's shared scrollbar chrome, so Pulsar's thumb has the same muted weight as every
      // other window's (it was the bright MUTED text tone).
      com.aurora.client.ui.component.ScrollbarChrome.track(g, track.x(), track.y(), track.h(),
          com.aurora.client.theme.ThemeToken.ON_BACKGROUND);
      var thumb = Layout.thumb(track, contentHeight, scroll);
      if (thumb != null) com.aurora.client.ui.component.ScrollbarChrome.draw(g, track.x(),
          new com.aurora.client.ui.component.ScrollbarChrome.Thumb(thumb.y(), thumb.h()), draggingBar,
          com.aurora.client.theme.ThemeToken.ON_BACKGROUND);
    }
    // Hairline at the top of the footer band: the status line is not clipped content.
    // The footer's hairline stays put when the resting viewport ends early.
    int rule = footerRule;
    int stateY = frame.bottom() - UiDensity.FRAME_EDGE - 8;
    var status = capture.view();
    Pixel.rounded(g, left, stateY + 1, 6, 6, 3, status.dot().getAsInt());
    String captureLabel = switch (status.action()) {
      case ENABLE, RETRY -> "Capture off";
      case WAIT -> "Waiting for world";
      case END -> "Recording";
      case START -> PhenomenaClient.config.tracking ? "Capture on" : "Manual only";
    };
    g.text(font, AuroraFontRenderer.caption(captureLabel), left + 10, AuroraFontRenderer.captionY(font, stateY, 1), Theme.MUTED(), false);
    Pixel.fillLogical(g, contentLeft, rule, frame.x() + frame.w() - com.aurora.client.ui.util.UiDensity.FRAME_EDGE, rule + 1, Theme.BORDER());
    if (keyCapture == null && getFocused() instanceof ReadableBlock readable && KButton.keyboardFocus(readable)) {
      // The keyboard readout has its own band: the footer, never over content.
      var lines = TextLayout.lines(font, readable.description(), toolbarWidth(), 2);
      int ly = lines.size() == 1 ? frame.bottom() - com.aurora.client.ui.util.UiDensity.FRAME_EDGE - 8 : rule + 3;
      for (var line : lines) {
        g.text(font, line, contentLeft, ly, Theme.TEXT(), false);
        ly += 10;
      }
    } else {
      String footer = keyCapture != null ? "Press a key. Escape cancels."
          : Notices.recent() ? Notices.display()
          : state.tab == Tab.OVERVIEW && scroll == 0 ? "1–6 switch tabs · Page Up / Down scroll · Esc closes"
          : capture.view().footer();
      // The status line is a caption in the title's column, like the page's own supporting text.
      int footerW = toolbarWidth();
      g.text(font, com.aurora.client.ui.util.AuroraFontRenderer.caption(
              com.aurora.client.ui.util.AuroraFontRenderer.ellipsizeCaption(font, footer, footerW)),
          contentLeft,
          com.aurora.client.ui.util.AuroraFontRenderer.captionY(font, frame.bottom() - com.aurora.client.ui.util.UiDensity.FRAME_EDGE - 8, 1),
          Notices.recent() && Notices.level == Notices.Level.ERROR ? Theme.ERROR() : Theme.MUTED(), false);
    }
    if (closingDropdown != null && closingDropdown.finished()) closingDropdown = null;
    if (popup == null && closingDropdown != null) {
      g.nextStratum();
      closingDropdown.render(g, mx, my, width, height);
    }
    if (popup != null) {
      g.nextStratum();
      popup.render(g, mx, my, width, height);
      com.aurora.client.ui.component.TooltipPresenter.suppressFrame();
    }
    com.aurora.client.ui.component.TooltipPresenter.draw(g, frame.x(), frame.y(), frame.w(), frame.h(),
        Theme.reducedMotion() || AuroraConfig.get().reducedMotion,
        com.aurora.client.ui.component.TooltipPresenter.Backing.WINDOW);
  }

  /** Compact spacing when chosen, or automatically when the scaled window is short. */
  public boolean tight() {
    return Theme.compact() || height < 300;
  }

  public static String keyName() {
    return com.aurora.client.screen.setting.KeybindSetting.keyName(com.aurora.client.config.AuroraConfig.get().pulsarKey);
  }
}
