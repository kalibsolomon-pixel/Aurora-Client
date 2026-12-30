package com.aurora.client.screen;

import com.aurora.client.config.AuroraConfig;
import com.aurora.client.config.HitboxSettings.Group;
import com.aurora.client.config.HitboxSettings.Style;
import com.aurora.client.config.HitboxSettings.Target;
import com.aurora.client.config.HitboxSettings.Type;
import com.aurora.client.screen.setting.*;

import java.util.ArrayList;
import java.util.List;
import java.util.function.BooleanSupplier;
import java.util.function.Supplier;

/** One set of controls for all eight groups. Resolve live values again after a profile switch or reset. */
final class HitboxEditor {
    private final AuroraConfig cfg, defaults;
    private Type selected = Type.PLAYERS;

    HitboxEditor(AuroraConfig cfg, AuroraConfig defaults) {
        this.cfg = cfg;
        this.defaults = defaults;
    }

    private Group group() { return cfg.hitboxGroups.group(selected); }

    /** A session selection, shared with the preview and fixed header, never saved to a profile. */
    final class Selector extends EnumSetting<Type> {
        Selector() {
            super("Entity group", Type.class, () -> selected, v -> selected = v);
            labels(type -> type.label);
            description("Choose the group to edit. Each group keeps its own settings.");
        }

        Type selection() { return selected; }

        String summary() {
            return switch (selected) {
                case PLAYERS -> "Players include you in third person.";
                case PASSIVE -> "Passive mobs include animals and villagers.";
                case NEUTRAL -> "Neutral mobs include wolves, bees and endermen.";
                case HOSTILE -> "Hostile mobs include monsters and bosses.";
                case ITEMS -> "Dropped items rarely count as crosshair targets.";
                case PROJECTILES -> "Projectiles only count as targets when Minecraft picks them.";
                case VEHICLES -> "Vehicles include boats and minecarts.";
                case OTHER -> "Other entities include armor stands and item frames.";
            };
        }
    }

    List<FeatureSetting> rows() {
        List<FeatureSetting> rows = new ArrayList<>();
        rows.add(new KeybindSetting("Toggle key", () -> cfg.hitboxToggleKey, v -> cfg.hitboxToggleKey = v)
                .resetDefault(() -> defaults.hitboxToggleKey).keyId("key.aurora.hitbox_toggle")
                .description("Turn all hitboxes on or off without changing individual groups."));
        rows.add(new Selector());
        Group factory = defaults.hitboxGroups.players;
        rows.add(new BooleanSetting("Show group", () -> group().enabled, v -> group().enabled = v)
                .resetDefault(() -> factory.enabled).description("Show hitboxes for this group."));
        rows.add(new SectionHeaderSetting("Normal"));
        rows.add(new BooleanSetting("Show normally", () -> group().showNormal, v -> group().showNormal = v)
                .resetDefault(() -> factory.showNormal)
                .description("Turn this off and choose Custom under Targeted to show only the entity under your crosshair.")
                .disabled(() -> !group().enabled));
        style(rows, false);
        rows.add(new SectionHeaderSetting("Targeted"));
        rows.add(new EnumSetting<>("Target style", Target.class, () -> group().target, v -> group().target = v)
                .resetDefault(() -> factory.target)
                .labels(v -> switch (v) {
                    case CUSTOM -> "Custom";
                    case NORMAL -> "Use normal";
                    case HIDDEN -> "Hidden";
                })
                .description(() -> selected == Type.ITEMS || selected == Type.PROJECTILES
                        ? "Only applies when Minecraft can target the entity. Dropped items and most projectiles cannot be picked."
                        : "Use a custom style, keep the normal appearance or hide the entity Minecraft targets.")
                .disabled(() -> !group().enabled));
        style(rows, true);
        return rows;
    }

    private void style(List<FeatureSetting> rows, boolean target) {
        Supplier<Style> style = target ? () -> group().targeted : () -> group().normal;
        BooleanSupplier active = () -> group().enabled &&
                (target ? group().target == Target.CUSTOM : group().showNormal);
        Group factory = defaults.hitboxGroups.players;
        Style base = target ? factory.targeted : factory.normal;
        rows.add(new ColorSetting("Color", () -> style.get().color, v -> style.get().color = v)
                .resetGroupDefault(() -> {
                    Group selectedDefaults = defaults.hitboxGroups.group(selected);
                    return target ? selectedDefaults.targeted.color : selectedDefaults.normal.color;
                }).description("Outline color and opacity.").visibleWhen(active));
        rows.add(new BooleanSetting("Fill", () -> style.get().fill, v -> style.get().fill = v)
                .resetDefault(() -> base.fill).description("Tint the inside of the hitbox.").visibleWhen(active));
        BooleanSupplier filled = () -> active.getAsBoolean() && style.get().fill;
        rows.add(new ColorSetting("Fill color", () -> style.get().fillColor, v -> style.get().fillColor = v)
                .resetDefault(() -> {
                    Group selectedDefaults = defaults.hitboxGroups.group(selected);
                    return target ? selectedDefaults.targeted.fillColor : selectedDefaults.normal.fillColor;
                }).description("Fill color and opacity.").visibleWhen(filled));
        rows.add(new BooleanSetting("Change in reach", () -> style.get().changeInReach, v -> style.get().changeInReach = v)
                .resetDefault(() -> base.changeInReach)
                .description("Change the fill when the box is within attack range, even when aiming elsewhere.")
                .visibleWhen(filled));
        rows.add(new ColorSetting("In-reach color", () -> style.get().reachColor, v -> style.get().reachColor = v)
                .resetDefault(() -> base.reachColor).description("Fill color and opacity within attack range.")
                .visibleWhen(() -> filled.getAsBoolean() && style.get().changeInReach));
        rows.add(SliderSetting.of("Line width", () -> style.get().width, v -> style.get().width = v, 0.5, 6, 0.5)
                .resetDefault(() -> base.width).description("Thickness in screen pixels.").visibleWhen(active));
        rows.add(new BooleanSetting("Eye-level line", () -> style.get().eyeLine, v -> style.get().eyeLine = v)
                .resetDefault(() -> base.eyeLine).description("Draw a rectangle at eye height.").visibleWhen(active));
        rows.add(new BooleanSetting("Look direction", () -> style.get().lookDirection, v -> style.get().lookDirection = v)
                .resetDefault(() -> base.lookDirection).description("Draw a line in the direction the entity faces.").visibleWhen(active));
        rows.add(SliderSetting.of("Look length", () -> style.get().lookLength, v -> style.get().lookLength = v, 0.1, 20, 0.1)
                .resetDefault(() -> base.lookLength).description("Length of the facing line in blocks.")
                .visibleWhen(() -> active.getAsBoolean() && style.get().lookDirection));
    }
}
