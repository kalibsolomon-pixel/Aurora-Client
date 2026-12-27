package com.aurora.client.screen;

import com.aurora.client.adapter.NativeGame;

import com.aurora.client.config.AuroraConfig;
import com.aurora.client.screen.setting.EnumSetting;
import com.aurora.client.screen.setting.FeatureSetting;
import com.aurora.client.theme.ThemeToken;
import com.aurora.client.ui.component.MaterialSurface;
import com.aurora.client.ui.component.SegmentedControl;
import com.aurora.client.ui.interaction.SemanticActionControl;
import com.aurora.client.ui.util.AuroraFontRenderer;
import com.aurora.client.ui.util.MenuScaleContext;
import com.aurora.client.util.ActionPose.Action;
import com.aurora.client.util.PlayerMotion;
import com.aurora.client.util.StreamerMode;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.model.HumanoidModel.ArmPose;
import net.minecraft.client.renderer.entity.state.AvatarRenderState;
import net.minecraft.client.resources.DefaultPlayerSkin;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.Pose;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import org.joml.Quaternionf;
import org.joml.Vector3f;

import java.util.List;

/** An isolated avatar. Preview controls never use an item or change the live player's pose. */
final class AnimationPreview extends FeatureSetting {
    // Ephemera shares empty hand and head models on vanilla states until entity extraction.
    // A custom state gets private models for this preview's direct item resolver writes.
    private static final class PreviewAvatar extends AvatarRenderState {}

    private static final Vector3f CENTER = new Vector3f(0, 0.92f, 0);
    private static final Vector3f PRONE = new Vector3f();
    private static final Quaternionf FACING = new Quaternionf().rotateZ((float) Math.PI);
    private Action action = Action.EAT;
    private boolean sample;
    private ItemStack held = ItemStack.EMPTY;
    private float yaw = 212;
    private final SegmentedControl compare = new SegmentedControl(new String[]{"Current", "Sample"},
            () -> sample ? 1 : 0, i -> sample = i == 1).trackHeight(20).glassEnabled(false);

    AnimationPreview() { super("Player preview"); }

    void resetTransientState() {
        action = Action.EAT;
        sample = false;
        held = ItemStack.EMPTY;
        yaw = 212;
    }

    FeatureSetting selector() {
        return new EnumSetting<>("Third-person preview", new Action[]{Action.EAT, Action.DRINK, Action.SOUP, Action.BRUSH, Action.HORN,
                Action.BOW, Action.CROSSBOW, Action.MAP, Action.ROW, Action.LADDER, Action.SPRINT, Action.SWIM, Action.GLIDE},
                () -> action, next -> action = next).labels(a -> switch (a) {
            case BOW -> "Bow draw";
            case CROSSBOW -> "Crossbow";
            case MAP -> "Read map";
            case ROW -> "Row boat";
            case LADDER -> "Climb ladder";
            case SPRINT -> "Sprint";
            case SWIM -> "Swim";
            case GLIDE -> "Glide";
            case EAT -> "Eat food";
            case DRINK -> "Drink";
            case SOUP -> "Eat stew";
            case BRUSH -> "Brush";
            case HORN -> "Goat horn";
            default -> "Idle";
        }).description("Current uses your settings. Sample demonstrates the enhanced pose. Join a world to see held items.");
    }

    @Override public List<SemanticActionControl> interactionControls() { return compare.interactionControls(label); }
    @Override public int baseHeight() { return 132; }
    @Override public boolean mouseClicked(double mx, double my, int button, int x, int y, int width) {
        return compare.mouseClicked(mx, my, button);
    }

    @Override public void render(GuiGraphicsExtractor g, int x, int y, int w, int mx, int my) {
        Minecraft mc = Minecraft.getInstance();
        var font = mc.font;
        int h = baseHeight(), controlW = Math.min(140, w - 10), cx = x + w - controlW - 4, cy = y + h - 23;
        compare.layout(cx, cy, controlW, 20);
        compare.renderOverlay(g, cx, cy, controlW, 20, mx, my);
        int muted = MaterialSurface.color(ThemeToken.ON_BACKGROUND_SECONDARY);
        String hint = "Third person · Move to rotate";
        if (AuroraFontRenderer.captionWidth(font, hint) <= cx - x - 10)
            g.text(font, AuroraFontRenderer.caption(hint), x + 5, AuroraFontRenderer.captionTextY(font, cy, 20), muted, false);
        if (mx >= x && mx < x + w && my >= y && my < cy)
            yaw = 180 + 320f * ((mx - x) / (float) w - 0.5f);
        var rect = MenuScaleContext.scissorBounds(g.pose(), x, y, x + w, cy - 2);
        if (rect.width() <= 0 || rect.height() <= 0) return;
        // GuiGraphics records entity coordinates in native GUI units, outside the menu transform.
        AvatarRenderState avatar = new PreviewAvatar();
        avatar.skin = mc.player == null || StreamerMode.hideOwnSkin() ? DefaultPlayerSkin.getDefaultSkin() : mc.player.getSkin();
        avatar.pose = Pose.STANDING;
        boolean prone = action == Action.SWIM || action == Action.GLIDE;
        avatar.bodyRot = prone ? yaw + 34 : yaw;
        avatar.showHat = avatar.showJacket = avatar.showLeftSleeve = avatar.showRightSleeve = true;
        avatar.showLeftPants = avatar.showRightPants = true;
        avatar.isPassenger = action == Action.ROW;
        float time = AuroraConfig.get().reducedMotion ? 16 : (System.nanoTime() % 2_000_000_000L) / 50_000_000f;
        float phase = time * 0.31415927f;
        if (action == Action.SPRINT) {
            avatar.walkAnimationPos = phase / 0.6662f;
            avatar.walkAnimationSpeed = 0.85f;
        } else if (action == Action.SWIM) {
            avatar.pose = Pose.SWIMMING;
            avatar.isInWater = true;
            avatar.swimAmount = 1;
        } else if (action == Action.GLIDE) {
            avatar.pose = Pose.FALL_FLYING;
            avatar.isFallFlying = true;
            avatar.fallFlyingTimeInTicks = 20;
            phase *= 0.5f;
        }
        avatar.ageInTicks = time;
        avatar.maxCrossbowChargeDuration = 25;
        if (action == Action.BOW || action == Action.CROSSBOW) {
            phase = Math.min(time, 40 - time) * 1.25f;
            avatar.ticksUsingItem = phase;
            avatar.rightArmPose = action == Action.BOW ? ArmPose.BOW_AND_ARROW : ArmPose.CROSSBOW_CHARGE;
        }
        var item = switch (action) {
            case BOW -> Items.BOW;
            case CROSSBOW -> Items.CROSSBOW;
            case MAP -> Items.FILLED_MAP;
            case EAT -> Items.APPLE;
            case DRINK -> Items.HONEY_BOTTLE;
            case SOUP -> Items.MUSHROOM_STEW;
            case BRUSH -> Items.BRUSH;
            case HORN -> Items.GOAT_HORN;
            default -> null;
        };
        // The title screen can open Animations before item components are bound.
        var holder = item == null ? null : item.builtInRegistryHolder();
        if (holder != null && NativeGame.componentsBound(holder)) {
            if (held.getItem() != item) held = new ItemStack(item);
            avatar.rightHandItemStack = held;
            if (action != Action.BOW && action != Action.CROSSBOW && action != Action.MAP) {
                avatar.isUsingItem = true;
                avatar.useItemHand = InteractionHand.MAIN_HAND;
                // The brush cycles continuously. Lower the other items before the preview loops.
                avatar.ticksUsingItem = action == Action.BRUSH ? time + 10 : Math.min(time, 40 - time);
                avatar.rightArmPose = switch (action) {
                    case BRUSH -> ArmPose.BRUSH;
                    case HORN -> ArmPose.TOOT_HORN;
                    default -> ArmPose.ITEM;
                };
            }
            if (mc.player != null && avatar.rightHandItemState != avatar.leftHandItemState) {
                mc.getItemModelResolver().updateForLiving(avatar.rightHandItemState, avatar.rightHandItemStack,
                        ItemDisplayContext.THIRD_PERSON_RIGHT_HAND, mc.player);
            }
        }
        if (avatar instanceof PlayerMotion carrier) {
            var motion = carrier.aurora$ensureMotion();
            motion.sample = sample;
            motion.update(action, time, false, true, phase, action == Action.SPRINT ? 0.85f : phase, true);
        }
        // The native renderer rotates a horizontal player about the feet.
        int offset = prone ? Math.round(rect.height() * 0.45f * (float) Math.sin(Math.toRadians(180 - avatar.bodyRot))) : 0;
        g.entity(avatar, rect.height() * 0.49f, prone ? PRONE : CENTER, FACING, null,
                rect.left() - offset, rect.top(), rect.right() - offset, rect.bottom());
    }
}
