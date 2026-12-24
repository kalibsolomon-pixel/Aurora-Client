package com.aurora.client.screen.setting;

import com.aurora.client.ui.util.AuroraFontRenderer;
import com.aurora.client.config.AuroraConfig;
import com.aurora.client.hud.module.KeystrokesModule;
import com.aurora.client.theme.ThemeManager;
import com.aurora.client.theme.ThemeToken;
import com.aurora.client.ui.component.GlassSurface;
import com.aurora.client.ui.component.MaterialSurface;
import com.aurora.client.ui.component.Widget;
import com.aurora.client.ui.interaction.MinecraftSemanticFeedback;
import com.aurora.client.ui.interaction.SemanticAction;
import com.aurora.client.ui.interaction.SemanticActionControl;
import com.aurora.client.ui.util.RenderUtil;
import com.aurora.client.util.AuroraAnim;
import com.aurora.client.util.AuroraTheme;
import com.aurora.client.util.HoverAnim;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.network.chat.Component;
import com.mojang.blaze3d.platform.InputConstants;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import java.util.function.Supplier;

/**
 * Editor for a list of raw SDL scancodes (the Keystrokes overlay's
 * "Extra Keys"). One row per entry with a "−" remove button, plus an
 * "Add Key" pill that enters listen mode — the next key pressed is
 * appended. ESC and BACKSPACE cancel the capture without changing the
 * list (deliberately NOT the single-Keybind clear-to-UNBOUND rule: there
 * is no one value to clear, and cancel is the honest meaning here);
 * duplicates and the {@link KeystrokesModule#MAX_EXTRA_KEYS} cap close
 * the capture as an accepted no-op without mutating or saving.
 *
 * <p><b>Phase B pilot (2026-09-16): canonical multi-value capture
 * states.</b> This is the only production KeyList, so the canonical
 * behavior is unconditional (family-level isolation — there is no second
 * instance to leave legacy). The state model keeps the channels the
 * legacy compound control conflated apart:
 * <ul>
 *   <li>the list values are persistent DATA (rendered literally, also
 *       while disabled);</li>
 *   <li>hover is pointer-only {@link HoverAnim#symmetric(long) symmetric
 *       140 ms} motion on the ADD pill; entry rows are removable chips —
 *       a scanning family whose immediate remove-button hover is kept
 *       deliberately and documented;</li>
 *   <li>focus is the add action's semantic keyboard target (Tab/Enter/
 *       Space/narration) and never means "capturing";</li>
 *   <li>listening is one persistent capture session owned at the ADD
 *       level (capture purpose is always ADD — no rebinding exists, so
 *       no REPLACE semantics are invented), carried by the stained pill
 *       + "> press key <" prompt, visible after the pointer leaves;</li>
 *   <li>disabled is the authoritative gate: no capture, no add, no
 *       remove, no save, no actionable focus; entering disabled while
 *       listening cancels without mutation.</li>
 * </ul>
 *
 * <p>Capture ownership uses the shared exclusive slot on {@link
 * FeatureSetting} — the same single-owner registry the canonical
 * {@link KeybindSetting} claims, so a KeyList and a Keybind can never
 * both own the next input event. The activation event (Enter/Space or
 * pointer) arms capture only after its dispatch returns; a later
 * screen-routed key is the one captured, so Enter can never add itself.
 * While listening, the next pointer press cancels and is consumed by
 * the owning screen before any child can activate (the Keybind two-step
 * rule). Scrolling the row out of the interactive viewport, replacing
 * or closing the screen cancels without mutation or save.
 *
 * <p><b>Phase C-4 rollout ruling (2026-09-20): the sanctioned scanning
 * exception, with the semantic adapter.</b> The "−" chips stay OUT of the
 * icon-action painter migration — their immediate hover tint is the
 * documented Phase-B scanning behavior (hover marks the candidate under
 * the pointer while scanning a list; interpolating it would lag the scan),
 * and making {@code IconAction} configurable enough to reproduce it would
 * weaken the canonical primitive for one specialized surface. That
 * exemption covers the PAINTER only — not accessibility: each chip now
 * carries the semantic channels through the primitive's custom-painter
 * mode (the HudEditor X-badge precedent — the chip keeps its own pixels
 * while {@code IconAction} supplies the control): Tab focus + the
 * Button-family hairline, Enter/Space removal, "Remove key &lt;name&gt;"
 * narration, exactly-once routing, and — new, replacing silence — one
 * activation click per removal. Pointer and keyboard converge on the ONE
 * {@link #removeEntry} path; chips are identity-keyed by their SDL scancode
 * (unique in the list — capture rejects duplicates), never by row index.
 *
 * <p>Glass: the "Add Key" pill matches {@link KeybindSetting}'s pill —
 * RAISED glass with the neutral {@code WINDOW_FILL} tint at rest and
 * the accent-STAINED tint while listening; disabled bypasses glass for
 * the established Enum-style muted fill (complete flat pill on decline).
 */
public class KeyListSetting extends FeatureSetting {
    private static final int ROW_H = 20;
    private static final int ADD_H = com.aurora.client.ui.util.UiDensity.FIELD_H;
    private static final int BTN_SIZE = 16;

    private final Supplier<List<Integer>> getter;
    private final Consumer<List<Integer>> setter;
    private final Runnable saveAction;

    /**
     * Glass-pass bookkeeping (the {@code Button} scheme, §6 convention 6):
     * frame stamp + result for the "Add Key" pill. In the stamped frame
     * {@link #render} paints content only (flat pill on decline);
     * otherwise the surface paints in place — legacy, pixel-identical.
     */
    private long glassPassFrame = -1L;
    private boolean passDrewPill = false;

    private boolean listening = false;
    private String feedback;
    private int lastCount = -1;
    private String countLabel;
    private int lastX, lastY, lastW = 240;
    private final HoverAnim hoverAnim = HoverAnim.symmetric(140L);
    private final com.aurora.client.ui.util.TimedTransition materialHover = new com.aurora.client.ui.util.TimedTransition(
            com.aurora.client.ui.util.Motion.MICRO_MS, com.aurora.client.ui.util.CubicBezier.EASE, 0);
    private SemanticActionControl interactionControl;

    // ---- C-4 rollout: the chips' semantic adapter (painter stays exempt) ----

    /** One remove action per listed key, keyed by the SDL SCANCODE (unique —
     *  capture rejects duplicates; row indexes shift on removal, values
     *  don't). Long-lived; pruned with its entry. */
    private final Map<Integer, com.aurora.client.ui.component.IconAction> chipRemoveActions = new HashMap<>();
    /** Bumped at every list mutation so the host-visible control list can
     *  be rebuilt exactly once per change (never per frame). */
    private int chipsVersion = 0;
    private int cachedChipVersion = -1;
    /**
     * The host-visible control list — chips in visual order, then the add
     * action — rebuilt on mutation only, swapped as a FRESH instance so the
     * detail screen's identity-based dynamic-set diff sees the change.
     */
    private List<SemanticActionControl> chipControlList = new ArrayList<>();

    /** The chip's remove action — long-lived, keyed by the stable key value. */
    private com.aurora.client.ui.component.IconAction chipRemoveAction(int value) {
        return chipRemoveActions.computeIfAbsent(value, v -> new com.aurora.client.ui.component.IconAction(
                com.aurora.client.screen.FeatureIcons.get("_action_close"),
                SemanticAction.button(
                        Component.literal("Remove key " + KeybindSetting.keyName(v)),
                        () -> Component.literal("Removes " + KeybindSetting.keyName(v)
                                + " from " + label + "."),
                        null,
                        () -> !isDisabled(),
                        () -> removeEntry(v)),
                () -> 0xFFFFFFFF,
                () -> 0xFFFFFFFF));
    }

    /** The ONE removal path — the action's behavior and the legacy fallback both land here. */
    private void removeEntry(int value) {
        List<Integer> copy = new ArrayList<>(safeList());
        // By VALUE (boxed — List.remove(int) would treat it as an index);
        // values are unique in the list, so this removes exactly the row.
        if (!copy.contains(value)) return;
        copy.remove(Integer.valueOf(value));
        feedback = null;
        setter.accept(copy);
        saveAction.run(); // exactly one save, only on real mutation
        chipsVersion++;
        chipRemoveActions.remove(value);
    }

    /** The ONE add path (capture); bumps the same mutation version. */
    private void addEntry(int keyCode) {
        List<Integer> copy = new ArrayList<>(safeList());
        if (keyCode < 0) { feedback = "Unknown key"; return; }
        if (copy.contains(keyCode)) { feedback = "Already added"; return; }
        if (copy.size() >= KeystrokesModule.MAX_EXTRA_KEYS) { feedback = "List full"; return; }
        copy.add(keyCode);
        setter.accept(copy);
        saveAction.run();
        chipsVersion++;
    }

    /** User-facing key names, memoized by SDL scancode (no per-frame formatting). */
    private final Map<Integer, String> nameCache = new HashMap<>();

    public KeyListSetting(String label, Supplier<List<Integer>> getter, Consumer<List<Integer>> setter) {
        this(label, getter, setter, AuroraConfig::save);
    }

    /** Package-private save seam for deterministic exactly-once tests. */
    KeyListSetting(String label, Supplier<List<Integer>> getter, Consumer<List<Integer>> setter, Runnable saveAction) {
        super(label);
        this.getter = getter;
        this.setter = setter;
        this.saveAction = saveAction;
    }

    @Override public KeyListSetting description(String desc) { super.description(desc); return this; }

    @Override public int baseHeight() {
        if (inlineAdd()) return INLINE_ROW;
        return ROW_H + safeList().size() * (ROW_H + 2) + ADD_H + 8;
    }

    /** An empty list carries its Add pill in the label row's trailing slot (council 2026-11-18): a
     * full-width bar under a bare label read as a banner and cost the page a row. */
    private boolean inlineAdd() { return safeList().isEmpty() && MaterialSurface.unified(); }
    /** The inline row keeps the page's simple-row pitch. */
    private static final int INLINE_ROW = com.aurora.client.ui.util.UiDensity.SIMPLE_ROW;

    /** The Add pill's x, y and width; render, the glass pass and clicks all read this one rect. */
    private int[] addRect(int x, int y, int width) {
        if (inlineAdd()) {
            int w = com.aurora.client.ui.util.UiDensity.KEY_W;
            return new int[]{x + width - 8 - w, y + (INLINE_ROW - ADD_H) / 2, w};
        }
        return new int[]{x + 14, y + ROW_H + 2 + safeList().size() * (ROW_H + 2) + 4, width - 28};
    }

    @Override public int height() { return baseHeight(); }

    /**
     * Pre-dim surface (the split's surface half): the Add pill's raised
     * glass, neutral at rest / accent-stained while listening. The Y walk
     * mirrors {@link #render}'s item loop (header + one stride per existing
     * entry) — keep the two in lockstep.
     */
    @Override
    public void renderGlassPass(GuiGraphicsExtractor ctx, int x, int y, int width) {
        if (!GlassSurface.passOpen()) return; // legacy frame order — render paints in place
        glassPassFrame = GlassSurface.frame();
        int[] add = addRect(x, y, width);
        int addX = add[0], addY = add[1], addW = add[2];
        float glassR = Math.min(ADD_H / 2f, MaterialSurface.fieldRadius());
        passDrewPill = !isDisabled()
                && GlassSurface.control(ctx, addX, addY, addW, ADD_H, glassR, listening);
    }

    @Override
    public void render(GuiGraphicsExtractor ctx, int x, int y, int width, int mouseX, int mouseY) {
        lastX = x;
        lastY = y;
        lastW = width;

        Font tr = Minecraft.getInstance().font;
        if (tr == null) return;
        boolean disabled = reconcileDisabledState();

        int labelBand = inlineAdd() ? INLINE_ROW : 16;
        if (lastCount != safeList().size()) {
            lastCount = safeList().size();
            countLabel = label + " · " + lastCount + "/" + KeystrokesModule.MAX_EXTRA_KEYS;
        }
        int labelWidth = width - 24 - (inlineAdd() ? com.aurora.client.ui.util.UiDensity.KEY_W : 0);
        renderLabelWithTooltip(ctx, com.aurora.client.ui.util.AuroraFontRenderer.ellipsize(tr,countLabel,Math.max(0,labelWidth),0), x + 12, AuroraFontRenderer.textY(tr, y, labelBand),
                disabled ? AuroraTheme.TEXT_DIM : AuroraTheme.TEXT_PRIMARY, mouseX, mouseY, disabled);

        List<Integer> items = safeList();
        int iy = y + ROW_H + 2;
        int err = ThemeManager.color(ThemeToken.SEMANTIC_ERROR);
        for (int i = 0; i < items.size(); i++) {
            // Mode-aware row tint (translucent ON_BACKGROUND, not white).
            ctx.fill(x + 10, iy, x + width - 10, iy + ROW_H,
                    ThemeManager.withAlpha(ThemeManager.color(ThemeToken.ON_BACKGROUND),
                            disabled ? 0x14 : 0x22));

            int btnX = x + width - BTN_SIZE - 14;
            int btnY = iy + (ROW_H - BTN_SIZE) / 2;
            // Removable-chip family: immediate hover tint (no animator) by
            // design — list scanning, not a state change. The C-4 ruling
            // keeps this painter verbatim; the chip's icon action supplies
            // only the semantic channels (control sync + focus hairline).
            // Disabled removes the affordance's hover emphasis entirely.
            boolean btnHover = !disabled && Widget.inBounds(mouseX, mouseY, btnX, btnY, BTN_SIZE, BTN_SIZE);
            ctx.fill(btnX, btnY, btnX + BTN_SIZE, btnY + BTN_SIZE,
                    ThemeManager.withAlpha(err, btnHover ? 0x66 : 0x33));
            AuroraFontRenderer.drawCentered(ctx, tr, "\u2212", btnX + BTN_SIZE / 2,
                    AuroraFontRenderer.textY(tr, btnY, BTN_SIZE), 0xFFFFFFFF);
            Integer boxed = items.get(i);
            if (boxed != null && !disabled) {
                com.aurora.client.ui.component.IconAction chip = chipRemoveAction(boxed);
                chip.syncChannels(btnX, btnY, BTN_SIZE, BTN_SIZE, mouseX, mouseY);
                chip.paintHairline(ctx, btnX, btnY, BTN_SIZE, BTN_SIZE);
            }

            String display = boxed == null ? "?" : cachedName(boxed);
            int maxW = width - BTN_SIZE - 44;
            display = AuroraFontRenderer.ellipsize(tr, display, maxW, 3);
            ctx.text(tr, display, x + 16, AuroraFontRenderer.textY(tr, iy, ROW_H),
                    disabled ? AuroraTheme.TEXT_DIM : AuroraTheme.TEXT_SECONDARY, false);
            iy += ROW_H + 2;
        }

        // "Add Key" pill (or "> press key <" while listening).
        int[] add = addRect(x, y, width);
        int addX = add[0], addY = add[1], addW = add[2];
        boolean addHover = Widget.inBounds(mouseX, mouseY, addX, addY, addW, ADD_H);
        float hT = hoverAnim.update(addHover && !disabled);
        if (MaterialSurface.unified()) hT = materialHover.update(addHover && !disabled ? 1 : 0,
                System.nanoTime(), com.aurora.client.config.AuroraConfig.get().reducedMotion);

        if (interactionControl != null) {
            interactionControl.setBounds(addX, addY, addW, ADD_H);
            interactionControl.updatePointer(mouseX, mouseY);
        }

        int fillTint   = disabled
                ? ThemeManager.withAlpha(ThemeManager.color(ThemeToken.ON_BACKGROUND), 0x22)
                : AuroraAnim.lerpArgb(AuroraTheme.PANEL_OFF, AuroraTheme.PANEL_OFF_HOVER, hT);
        int borderTint = disabled
                ? ThemeManager.withAlpha(ThemeManager.color(ThemeToken.ON_BACKGROUND), 0x33)
                : AuroraAnim.lerpArgb(AuroraTheme.BORDER_OFF, AuroraTheme.BORDER_ON_HOVER, hT);
        // An action, not a value: primary text at rest (council 2026-11-18: secondary on the raised
        // face read as an inert control).
        int textColor  = disabled ? AuroraTheme.TEXT_DIM : AuroraTheme.TEXT_PRIMARY;

        // Glass: same contract as KeybindSetting's pill — raised glass,
        // neutral tint at rest, accent-stained tint while listening, and
        // the complete flat pill on decline. If the screen ran this row's
        // glass pass this frame the surface is already on screen UNDER the
        // dim and only its result matters here; otherwise (legacy frame
        // order) it is painted in place now through the shared GlassSurface
        // helper (identical calls).
        float glassR = Math.min(ADD_H / 2f, MaterialSurface.fieldRadius());
        boolean glassOk;
        if (glassPassFrame == GlassSurface.frame()) {
            glassOk = passDrewPill;
        } else if (!disabled) {
            glassOk = GlassSurface.control(ctx, addX, addY, addW, ADD_H, glassR, listening);
        } else {
            glassOk = false;
        }
        if (MaterialSurface.unified()) {
            if (listening) MaterialSurface.selection(ctx,addX,addY,addW,ADD_H,MaterialSurface.fieldRadius(),true,0);
            else MaterialSurface.field(ctx,addX,addY,addW,ADD_H,MaterialSurface.fieldRadius(),hT,disabled);
        } else if (!glassOk) {
            RenderUtil.drawSquircle(ctx, addX, addY, addW, ADD_H, MaterialSurface.fieldRadius(),
                    listening ? AuroraTheme.IOS_BLUE_PRESSED : fillTint);
            RenderUtil.drawSquircleOutline(ctx, addX, addY, addW, ADD_H, MaterialSurface.fieldRadius(), 1.0f,
                    listening ? AuroraTheme.IOS_BLUE : borderTint);
        }

        String addText = AuroraFontRenderer.ellipsize(tr, captureLabel(), Math.max(0, addW - 8), 0);
        int addTextW = tr.width(addText);
        int textCol = listening ? MaterialSurface.color(ThemeToken.ON_BACKGROUND) : textColor;
        ctx.text(tr, addText, addX + (addW - addTextW) / 2,
                AuroraFontRenderer.textY(tr, addY, ADD_H), textCol, false);
    }

    @Override
    public boolean mouseClicked(double mouseX, double mouseY, int button, int rowX, int rowY, int rowWidth) {
        if (isDisabled()) return false; // authoritative at action time, not render time
        if (button != com.mojang.blaze3d.platform.InputConstants.MOUSE_BUTTON_LEFT) return false;

        List<Integer> items = safeList();
        int iy = lastY + ROW_H + 2;
        for (int i = 0; i < items.size(); i++) {
            int btnX = lastX + lastW - BTN_SIZE - 14;
            int btnY = iy + (ROW_H - BTN_SIZE) / 2;
            if (Widget.inBounds(mouseX, mouseY, btnX, btnY, BTN_SIZE, BTN_SIZE)) {
                Integer boxed = items.get(i);
                if (boxed != null) {
                    // C-4 rollout: pointer routes through the chip's semantic
                    // action (exactly-once + the one click); the legacy
                    // fallback beside it covers the pre-first-ask window.
                    // Both land in removeEntry — the ONE removal path.
                    com.aurora.client.ui.component.IconAction chip = chipRemoveActions.get(boxed);
                    if (chip != null && chip.clicked(mouseX, mouseY, button)) {
                        return true;
                    }
                    removeEntry(boxed);
                }
                return true;
            }
            iy += ROW_H + 2;
        }

        int[] add = addRect(lastX, lastY, lastW);
        int addX = add[0], addY = add[1], addW = add[2];
        if (Widget.inBounds(mouseX, mouseY, addX, addY, addW, ADD_H)) {
            // A semantic host owns entry (one activation sound). The direct
            // path exists for headless/manual hosts and stays silent.
            if (interactionControl != null && interactionControl.isAvailable()) {
                return interactionControl.activateFromPointer(mouseX, mouseY, button);
            }
            if (listening) cancelListening(); else beginListening();
            return true;
        }

        // A click anywhere else cancels listen mode without committing.
        if (listening) {
            cancelListening();
            return true;
        }
        return false;
    }

    @Override
    public boolean onKeyPress(int keyCode, int modifiers) {
        if (!listening) return false;

        if (reconcileDisabledState()) {
            // The event reached a capture owner whose gate changed since
            // the last frame. Consume-but-inert: the reconcile above tore
            // the session down; no mutation/save and no fallthrough.
            return true;
        }

        // ESC / BACKSPACE cancel without changing the list — the multi-value
        // analogue of the single-Keybind clear rule (there is no one value
        // to clear). Delete and every other keycode are ordinary entries.
        if (keyCode != InputConstants.KEY_ESCAPE && keyCode != InputConstants.KEY_BACKSPACE) {
            addEntry(com.aurora.client.adapter.NativeKeyboard.toStored(keyCode));
            // Duplicate / full-list capture: accepted no-op close. No
            // mutation, therefore no save.
        }
        finishListening();
        return true;
    }

    @Override
    public void onDetailScreenClose() {
        cancelListening();
    }

    @Override
    public void onDetailScreenOpen() {
        feedback = null;
        cancelListening();
    }

    @Override
    public void onInteractionAvailabilityChanged(boolean available) {
        if (!available) cancelListening();
    }

    /** Semantic adapter for the ADD action: focus/Enter/Space/narration + enabled gate. */
    @Override
    public SemanticActionControl interactionControl() {
        if (interactionControl == null) {
            interactionControl = new SemanticActionControl(SemanticAction.button(
                    Component.literal(label + ": Add Key"),
                    () -> {
                        String description = currentDescription();
                        return description != null ? Component.literal(description) : Component.empty();
                    },
                    () -> Component.literal(listening
                            ? "Waiting for key input. Extra keys: " + namesSummary()
                            : (safeList().isEmpty() ? "No extra keys" : "Extra keys: " + namesSummary())),
                    () -> !isDisabled(),
                    this::beginListening),
                    MinecraftSemanticFeedback.INSTANCE,
                    null,
                    SemanticActionControl.PointerRouting.MANUAL);
        }
        return interactionControl;
    }

    /**
     * C-4 rollout: the chips' remove controls (visual order) followed by the
     * add action — Tab order matches the painted layout. Rebuilt only when
     * the list mutated (version) or drifted externally (count check), swapped
     * as a FRESH instance so the host diff registers/unregisters the delta;
     * a removed chip's action is pruned with its entry, so no stale control
     * can keep focus or replay a removal.
     */
    @Override
    public java.util.List<SemanticActionControl> interactionControls() {
        List<Integer> items = safeList();
        if (cachedChipVersion != chipsVersion || chipControlList.size() != items.size() + 1) {
            List<SemanticActionControl> fresh = new ArrayList<>();
            for (Integer value : items) {
                if (value != null) fresh.add(chipRemoveAction(value).interactionControl());
            }
            fresh.add(interactionControl());
            chipControlList = fresh;
            cachedChipVersion = chipsVersion;
            // A list that shrank externally must not keep dead chip actions.
            chipRemoveActions.keySet().retainAll(new java.util.HashSet<>(items));
        }
        return chipControlList;
    }

    String captureLabel() {
        if (listening) return "> press key <";
        int size = safeList().size();
        if (size >= KeystrokesModule.MAX_EXTRA_KEYS) return "List full (12 max)";
        if (feedback != null) return feedback + " · Add Key";
        return size == KeystrokesModule.MAX_EXTRA_KEYS - 1 ? "+ Add Key · Last slot" : "+ Add Key";
    }

    private void beginListening() {
        if (isDisabled() || listening) return;
        // Claims the SHARED exclusive slot — a listening Keybind anywhere
        // is cancelled first; there is never more than one capture owner.
        if (!claimCaptureOwnership()) return;
        feedback = null;
        listening = true;
        requestFocus();
    }

    /** Release clears listening + focus via {@link #onCancelCapture}. */
    private void finishListening() {
        releaseCaptureOwnership();
    }

    private void cancelListening() {
        finishListening();
    }

    @Override
    protected void onCancelCapture() {
        listening = false;
        releaseFocus();
    }

    /** Disabled can change asynchronously with respect to capture events. */
    private boolean reconcileDisabledState() {
        boolean disabled = isDisabled();
        if (disabled && listening) cancelListening();
        return disabled;
    }

    /** Comma-separated user-facing names of the configured entries. */
    private String namesSummary() {
        List<Integer> items = safeList();
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < items.size(); i++) {
            if (i > 0) sb.append(", ");
            sb.append(cachedName(items.get(i)));
        }
        return sb.toString();
    }

    private String cachedName(int scancode) {
        // Memoized — the ellipsized per-frame render path must not format
        // key names through InputConstants every frame.
        return nameCache.computeIfAbsent(scancode, KeybindSetting::keyName);
    }

    private List<Integer> safeList() {
        List<Integer> list = getter.get();
        return list != null ? list : new ArrayList<>();
    }

    // Package-private state probes for focused tests and the runtime harness.
    HoverAnim hoverAnimator() { return hoverAnim; }
    boolean listeningState() { return listening; }
    boolean reconcileForTest() { return reconcileDisabledState(); }
    Map<Integer, String> nameCacheForTest() { return nameCache; }
}
