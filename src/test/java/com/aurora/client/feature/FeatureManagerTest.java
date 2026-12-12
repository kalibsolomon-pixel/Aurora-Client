package com.aurora.client.feature;

import net.minecraft.client.Minecraft;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class FeatureManagerTest {
    private record Handler(String id, Runnable tick) implements Feature {
        @Override public void onTick(Minecraft client) { tick.run(); }
    }

    @Test void registrationDuringDispatchKeepsThisTickStableAndUpdatesTheNext() {
        var manager = new FeatureManager();
        var later = new Handler("later", () -> {});
        var first = new Handler("first", () -> manager.register(later));
        var second = new Handler("second", () -> {});
        manager.register(first);
        manager.register(second);
        var order = manager.all();
        assertSame(order, manager.all());
        assertThrows(UnsupportedOperationException.class, order::clear);

        for (Feature handler : order) handler.onTick(null);
        assertEquals(List.of(first, second), order);
        assertEquals(List.of(first, second, later), manager.all());
        assertSame(later, manager.get("later"));

        var replacement = new Handler("first", () -> {});
        manager.register(replacement);
        assertEquals(List.of(replacement, second, later), manager.all());
        assertSame(replacement, manager.get("first"));
    }
}
