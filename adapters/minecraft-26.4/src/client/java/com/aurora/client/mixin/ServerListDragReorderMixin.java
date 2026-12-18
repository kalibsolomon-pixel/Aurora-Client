package com.aurora.client.mixin;

import com.aurora.client.AuroraClient;
import com.aurora.client.config.AuroraConfig;
import com.aurora.client.screen.ListDragHook;
import com.aurora.client.ui.component.MaterialSurface;
import com.aurora.client.ui.util.DragReorder;
import com.aurora.client.ui.util.Motion;
import com.aurora.client.util.AuroraShapes;
import com.aurora.client.util.AuroraTheme;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.multiplayer.JoinMultiplayerScreen;
import net.minecraft.client.gui.screens.multiplayer.ServerSelectionList;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.client.multiplayer.ServerList;
import net.minecraft.network.chat.Component;
import com.mojang.blaze3d.platform.InputConstants;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;

/**
 * Click-and-drag reordering for the multiplayer server list (motion rebuilt on
 * {@link DragReorder}, owner 2026-12-07; the resource pack manager shares it).
 *
 * <ul>
 *   <li><b>Lift</b>: the server's real row (icon, name, MOTD, ping) rises on a glazed card with a
 *       soft shadow and follows the pointer 1:1, keeping the grab point.</li>
 *   <li><b>Part</b>: the rows between its slot and the target slide apart on springs to open the
 *       gap it will land in ({@code SelectionListDragOffsetMixin}); there is no insertion line.</li>
 *   <li><b>Drop</b>: the reorder commits at once and the card springs into its slot while the
 *       neighbours settle, with nothing jumping on screen. Esc springs everything home.</li>
 *   <li>Near the list's top or bottom the list scrolls, faster the closer the pointer gets.</li>
 * </ul>
 *
 * <p>A press without travel passes through untouched, so selecting and double-click-to-join keep
 * working. Reduced Motion snaps every spring.
 */
@Mixin(value = JoinMultiplayerScreen.class, priority = 1500)
public abstract class ServerListDragReorderMixin extends Screen {

    @Shadow
    protected ServerSelectionList serverSelectionList;

    @Shadow
    private ServerList servers;

    @Unique private final DragReorder aurora$drag = new DragReorder();
    @Unique private int aurora$armed = -1;
    @Unique private double aurora$pressY;
    @Unique private long aurora$lastNs;

    /** Auto-scroll band at the list's edges (GUI px) and top speed (GUI px/s). */
    @Unique private static final double AURORA_EDGE_BAND = 24.0, AURORA_EDGE_SPEED = 420.0;

    protected ServerListDragReorderMixin(Component title) {
        super(title);
    }

    @Unique
    private boolean aurora$enabled() {
        return AuroraConfig.get().serverListDragReorder && serverSelectionList != null && servers != null;
    }

    @Unique
    private float aurora$pitch() {
        if (servers.size() > 1) return serverSelectionList.getRowTop(1) - serverSelectionList.getRowTop(0);
        return serverSelectionList.getRowBottom(0) - serverSelectionList.getRowTop(0);
    }

    @Unique
    private int aurora$serverIndexAt(double mouseX, double mouseY) {
        if (mouseX < serverSelectionList.getX() || mouseX > serverSelectionList.getRight()) return -1;
        for (int i = 0, n = servers.size(); i < n; i++) {
            if (mouseY >= serverSelectionList.getRowTop(i) && mouseY < serverSelectionList.getRowBottom(i)) return i;
        }
        return -1;
    }

    // ---- Input ----
    @Override
    public boolean mouseClicked(MouseButtonEvent event, boolean doubleClick) {
        boolean result = super.mouseClicked(event, doubleClick);
        if (aurora$enabled() && event.button() == InputConstants.MOUSE_BUTTON_LEFT && !aurora$drag.dragging()) {
            aurora$armed = aurora$serverIndexAt(event.x(), event.y());
            aurora$pressY = event.y();
        }
        return result;
    }

    @Override
    public boolean mouseDragged(MouseButtonEvent event, double deltaX, double deltaY) {
        boolean result = super.mouseDragged(event, deltaX, deltaY);
        if (!aurora$enabled() || event.button() != InputConstants.MOUSE_BUTTON_LEFT || aurora$armed < 0) return result;
        if (!aurora$drag.dragging() && Math.abs(event.y() - aurora$pressY) > Motion.DRAG_THRESHOLD_PX
                && aurora$armed < servers.size()) {
            int count = servers.size();
            float pointer = (float) (aurora$pressY - serverSelectionList.getRowTop(0));
            aurora$drag.begin(count, aurora$armed, 0, count - 1, aurora$pitch(), pointer, System.nanoTime());
            aurora$lastNs = System.nanoTime();
        }
        return result;
    }

    @Override
    public boolean mouseReleased(MouseButtonEvent event) {
        aurora$armed = -1;
        if (aurora$drag.dragging() && event.button() == InputConstants.MOUSE_BUTTON_LEFT) {
            int from = aurora$drag.from();
            int to = aurora$drag.release(System.nanoTime());
            if (to != from) aurora$moveServer(from, to);
            // Swallow the release so vanilla can't misread the drag as a join.
            return true;
        }
        return super.mouseReleased(event);
    }

    @Override
    public boolean keyPressed(KeyEvent event) {
        if (aurora$drag.dragging() && event.key() == InputConstants.KEY_ESCAPE) {
            aurora$armed = -1;
            aurora$drag.cancel(System.nanoTime());
            return true;
        }
        return super.keyPressed(event);
    }

    @Unique
    private void aurora$moveServer(int from, int to) {
        try {
            if (from < to) {
                for (int i = from; i < to; i++) servers.swap(i, i + 1);
            } else {
                for (int i = from; i > to; i--) servers.swap(i, i - 1);
            }
            servers.save();
            serverSelectionList.updateOnlineServers(servers);
            var children = serverSelectionList.children();
            if (to < children.size() && children.get(to) instanceof ServerSelectionList.OnlineServerEntry moved) {
                serverSelectionList.setSelected(moved);
            }
        } catch (Throwable t) {
            aurora$drag.reset();
            AuroraClient.LOGGER.error("Aurora: failed to reorder server list", t);
        }
    }

    // ---- Frame ----
    @Unique
    private void aurora$step(int mouseY) {
        long now = System.nanoTime();
        boolean reduced = AuroraConfig.get().reducedMotion;
        double dt = Math.min(0.1, (now - aurora$lastNs) / 1e9);
        aurora$lastNs = now;
        if (aurora$drag.cardIndex() >= servers.size()) { aurora$drag.reset(); return; }
        if (aurora$drag.dragging()) {
            double top = serverSelectionList.getY(), bottom = serverSelectionList.getBottom();
            double depth = mouseY < top + AURORA_EDGE_BAND ? mouseY - (top + AURORA_EDGE_BAND)
                    : mouseY > bottom - AURORA_EDGE_BAND ? mouseY - (bottom - AURORA_EDGE_BAND) : 0;
            if (depth != 0) serverSelectionList.setScrollAmount(serverSelectionList.scrollAmount()
                    + AURORA_EDGE_SPEED * Math.clamp(depth / AURORA_EDGE_BAND, -1, 1) * dt);
            aurora$drag.drag(mouseY - serverSelectionList.getRowTop(0), now, reduced);
        } else {
            aurora$drag.settle(now, reduced);
        }
    }

    /**
     * Advances the motion, lets vanilla draw the list (rows part through the list hook), then
     * draws the floating card. {@code JoinMultiplayerScreen} declares no render of its own, so an
     * override is the reliable hook rather than an {@code @Inject} into the inherited method.
     */
    @Override
    public void extractRenderState(GuiGraphicsExtractor ctx) {
        int mouseX = ctx.mouseX(), mouseY = ctx.mouseY();
        float delta = ctx.partialTicks();
        boolean active = aurora$enabled() && aurora$drag.active();
        if (active) {
            try {
                aurora$step(mouseY);
                active = aurora$drag.active();
                if (active) ListDragHook.attach(serverSelectionList, aurora$drag,
                        serverSelectionList.getRowTop(0), aurora$pitch(), servers.size());
            } catch (Throwable t) {
                aurora$drag.reset();
                active = false;
            }
        }
        try {
            super.extractRenderState(ctx);
            if (active) aurora$drawCard(ctx, delta);
        } catch (Throwable ignored) {
            // A drag overlay must never crash the screen.
        } finally {
            if (active) ListDragHook.detach(serverSelectionList);
        }
    }

    /** The server's real row on a glazed, lifted card (scale and a deepening shadow). */
    @Unique
    private void aurora$drawCard(GuiGraphicsExtractor ctx, float delta) {
        int index = aurora$drag.cardIndex();
        var children = serverSelectionList.children();
        if (index < 0 || index >= children.size()) return;
        var entry = children.get(index);
        int left = serverSelectionList.getRowLeft() - 2, width = serverSelectionList.getRowWidth() + 4;
        int h = serverSelectionList.getRowBottom(index) - serverSelectionList.getRowTop(index);
        float top = serverSelectionList.getRowTop(0) + aurora$drag.cardY();
        float lift = Math.max(0f, aurora$drag.lift()), scale = aurora$drag.scale();
        int radius = AuroraConfig.get().customTitleScreen ? MaterialSurface.CARD_RADIUS : AuroraTheme.RADIUS_SMALL;

        ctx.enableScissor(serverSelectionList.getX(), serverSelectionList.getY(),
                serverSelectionList.getRight(), serverSelectionList.getBottom());
        ctx.pose().pushMatrix();
        try {
            ctx.pose().translate(left + width / 2f, top + h / 2f);
            ctx.pose().scale(scale, scale);
            // Draw in the entry's own coordinates so its content lands on the card.
            ctx.pose().translate(-(left + width / 2f), -(entry.getY() + h / 2f));
            AuroraShapes.dropShadow(ctx, left, entry.getY() + Math.round(2 + 3 * lift), width, h, radius, Math.min(1f, .5f * lift));
            if (AuroraConfig.get().customTitleScreen)
                MaterialSurface.cached(ctx, left, entry.getY(), width, h, radius,
                        MaterialSurface.color(com.aurora.client.theme.ThemeToken.MATERIAL_PANEL),
                        MaterialSurface.inspectorInk(), 0, false);
            else MaterialSurface.module(ctx, left, entry.getY(), width, h, radius, true, 1f);
            ctx.extractWithoutMouse(() -> entry.extractContent(ctx, false));
        } finally {
            ctx.pose().popMatrix();
            ctx.disableScissor();
        }
    }
}
