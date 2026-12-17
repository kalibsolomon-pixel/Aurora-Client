package dev.phenomena.gui.components;

import com.aurora.client.ui.component.ButtonWidget;
import com.aurora.client.ui.util.AuroraFontRenderer;
import dev.phenomena.gui.pixel.Pixel;
import dev.phenomena.gui.theme.Theme;
import java.util.function.*;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.Component;

/** Upstream page API with Aurora's canonical button painter and vanilla accessibility. */
public class KButton extends ButtonWidget {
  public enum Style { NORMAL, PRIMARY, SUBTLE, TAB, CHIP, DANGER }
  public final String id;
  private final Style style;
  private Supplier<String> label;
  private BooleanSupplier selected = () -> false;
  private boolean content, chevron;
  private String shown = "";
  private String navigationIcon;

  public KButton navigation(String name) {
    navigationIcon = com.aurora.client.screen.IconCatalog.glyph(name);
    return this;
  }
  /** Trailing width a dropdown keeps for its chevron; the label centres in the rest of the face. */
  public static final int CHEVRON_SLOT = 12;
  private static final String EXPAND = com.aurora.client.screen.IconCatalog.glyph("expand_more");
  /** Thickness of a selected tab's underline, Aurora's sub-tab rule. */
  public static final int TAB_PADDING = 4;
  private static final float TAB_RULE = 1.5f;

  public KButton(String id, Style style, Supplier<String> label, Runnable action) {
    super(0, 0, 60, 16, Component.literal(label.get()), action, style == Style.PRIMARY);
    this.id = id; this.style = style; this.label = label;
    destructive(style == Style.DANGER);
  }
  public KButton(String label, Runnable action) { this(label, Style.NORMAL, () -> label, action); }
  public KButton(String label, Style style, Runnable action) { this(label, style, () -> label, action); }
  public KButton selected(BooleanSupplier supplier) { selected = supplier; return this; }
  public KButton tooltip(String text) { tooltip(Component.literal(text)); return this; }
  public KButton enabled(boolean enabled) { active = enabled; return this; }
  public KButton content() { content = true; return this; }
  /** Marks a dropdown: an expand chevron at the trailing end, as Aurora's own dropdowns draw it. */
  public KButton chevron() { chevron = true; trailingSlot(CHEVRON_SLOT); return this; }
  public boolean isContent() { return content; }
  public void setLabel(Supplier<String> supplier) { label = supplier; }
  public KButton size(int w, int h) { setWidth(w); setHeight(h); return this; }
  public boolean isSelected() { return selected.getAsBoolean(); }
  @Override public boolean mouseClicked(MouseButtonEvent event, boolean doubleClick) {
    return (!content || Viewport.contains(event.x(), event.y())) && super.mouseClicked(event, doubleClick);
  }
  @Override public boolean isMouseOver(double x, double y) {
    return (!content || Viewport.contains(x, y)) && super.isMouseOver(x, y);
  }
  @Override protected void extractContents(GuiGraphicsExtractor g, int mx, int my, float delta) {
    if (!content || Viewport.contains(mx, my)) offerTooltip(mx, my);
    String text = label.get();
    if (!text.equals(shown)) { shown = text; setMessage(Component.literal(text)); }
    if (style != Style.TAB && style != Style.CHIP && style != Style.SUBTLE) {
      super.extractContents(g, mx, my, delta);
      if (chevron) {
        var font = Minecraft.getInstance().font;
        int ink = com.aurora.client.ui.component.MaterialSurface.color(active
            ? com.aurora.client.theme.ThemeToken.MATERIAL_TEXT
            : com.aurora.client.theme.ThemeToken.ON_BACKGROUND_MUTED);
        com.aurora.client.ui.util.MaterialIconRenderer.drawIcon(g, font, EXPAND,
            getX() + width - 4 - CHEVRON_SLOT / 2f,
            com.aurora.client.ui.util.TextAlignment.iconCenter(getY(), height), 9, ink);
      }
      return;
    }
    boolean selected = isSelected();
    boolean focus = keyboardFocus(this);
    if (navigationIcon != null) {
      var font = Minecraft.getInstance().font;
      int ink = selected || focus ? Theme.accent() : isHovered() ? Theme.TEXT() : Theme.MUTED();
      if (selected || focus) com.aurora.client.ui.component.MaterialSurface.cached(g,
          getX(), getY(), width, height, 6, selected
              ? com.aurora.client.ui.component.MaterialSurface.inspectorSelection() : 0,
          focus ? Theme.accent() : com.aurora.client.ui.component.MaterialSurface.inspectorSelectionBorder(), 0, false);
      if (selected) Pixel.rounded(g, getX() + 3, getY() + 5, 2, height - 10, 1, Theme.accent());
      com.aurora.client.ui.util.MaterialIconRenderer.drawIcon(g, font, navigationIcon,
          getX() + 13, getY() + height / 2f, 11, ink);
      g.text(font, fit(font, text, width - 30), getX() + 24, AuroraFontRenderer.textY(font, getY(), height), ink, false);
      return;
    }
    if (isHovered() && !selected)
      Pixel.rounded(g, getX(), getY(), width, height, Theme.radiusSmall(), Theme.SURFACE_2());
    if (focus) focusRing(g, getX(), getY(), width, height);
    var font = Minecraft.getInstance().font;
    Component fitted = Component.literal(fit(font, text, width - (style == Style.TAB ? TAB_PADDING : 8)));
    int ink = active ? selected ? Theme.accent() : isHovered() ? Theme.TEXT() : Theme.MUTED() : Theme.DIM();
    int textX = getX() + (width - font.width(fitted)) / 2;
    g.text(font, fitted, textX, AuroraFontRenderer.textY(font, getY(), height), ink, false);
    // A selected tab or section keeps the body weight (a heavier label shifted every label as the
    // selection moved) and takes primary text plus a neutral underline, as Aurora's Settings
    // sub-tabs do (DESIGN_LANGUAGE section 11.11). Done owns the window's accent.
    if (selected && style != Style.SUBTLE)
      Pixel.rounded(g, textX, getY() + height - TAB_RULE, font.width(fitted), TAB_RULE, TAB_RULE / 2f, ink);
  }
  public static boolean keyboardFocus(net.minecraft.client.gui.components.AbstractWidget widget) {
    return widget.isFocused() && Minecraft.getInstance().getLastInputType().isKeyboard();
  }
  public static void focusRing(GuiGraphicsExtractor g, float x, float y, float w, float h) {
    Pixel.outline(g, x - 2, y - 2, w + 4, h + 4, Theme.radiusSmall() + 2, 1, Theme.accent());
  }
  public static int onAccent(int ignored) {
    return com.aurora.client.theme.ThemeManager.color(com.aurora.client.theme.ThemeToken.ON_ACTION);
  }
  /** Ellipsized to {@code width}; the shared ellipsize memo (text, width, styleKey) does the caching. */
  public static String fit(net.minecraft.client.gui.Font font, String text, int width) {
    return AuroraFontRenderer.ellipsize(font, text, width, 0);
  }
}
