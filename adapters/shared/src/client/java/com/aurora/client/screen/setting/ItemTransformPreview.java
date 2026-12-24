package com.aurora.client.screen.setting;

import com.aurora.client.config.AuroraConfig;
import com.aurora.client.theme.ThemeToken;
import com.aurora.client.ui.component.MaterialSurface;
import com.aurora.client.ui.util.AuroraFontRenderer;
import com.aurora.client.ui.util.ItemSpriteRenderer;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.world.item.ItemStack;
import org.joml.Matrix3x2f;

/** Orthographic sprite example of the held transform, with depth represented by apparent size. */
final class ItemTransformPreview extends FeatureSetting {
    private final String id;
    private final Matrix3x2f projection = new Matrix3x2f();
    private ItemStack stack;

    ItemTransformPreview(String id) {
        super("Held item preview");
        this.id = id;
    }

    @Override public int baseHeight() { return 76; }
    @Override public void onDetailScreenClose() { stack = null; }

    @Override public void render(GuiGraphicsExtractor g, int x, int y, int width, int mx, int my) {
        var d = AuroraConfig.get().itemScales.get(id);
        if (d == null) return;
        if (stack == null) {
            Identifier key = Identifier.tryParse(id);
            stack = ItemScaleSetting.defaultStackOrEmpty(key == null ? null : BuiltInRegistries.ITEM.getValue(key));
        }
        int center = x + width / 2;
        g.fill(x + 8, y, x + width - 8, y + 72, MaterialSurface.color(ThemeToken.SURFACE_INSET));
        var font = Minecraft.getInstance().font;
        String text = stack.isEmpty() ? "Item preview unavailable" : "Held item · approximate";
        AuroraFontRenderer.drawCentered(g, font, AuroraFontRenderer.caption(
                AuroraFontRenderer.ellipsizeCaption(font, text, width - 24)), center, y + 3,
                MaterialSurface.color(ThemeToken.ON_BACKGROUND_SECONDARY));
        if (stack.isEmpty()) return;

        // Match HeldItemTweaks' X, Y, Z order. Invert Y for screen coordinates.
        double pitch = Math.toRadians(d.pitch), yaw = Math.toRadians(d.yaw);
        float size = d.scale * (1 + .12f * d.translationZ);
        projection.set((float) Math.cos(yaw), (float) (-Math.sin(pitch) * Math.sin(yaw)),
                0, (float) Math.cos(pitch), 0, 0).rotate((float) -Math.toRadians(d.roll));
        g.pose().pushMatrix();
        g.pose().translate(center + 10 * d.translationX, y + 43 - 3 * d.translationY);
        g.pose().scale(size, size);
        g.pose().mul(projection);
        ItemSpriteRenderer.renderIcon(g, stack, -8, -8);
        g.pose().popMatrix();
    }

    @Override public boolean mouseClicked(double mx, double my, int button, int x, int y, int width) { return false; }
}
