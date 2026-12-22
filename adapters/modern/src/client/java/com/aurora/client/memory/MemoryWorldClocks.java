package com.aurora.client.memory;

import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.Holder;
import net.minecraft.network.protocol.game.ClientboundSetTimePacket;
import net.minecraft.world.clock.ClockNetworkState;
import net.minecraft.world.clock.WorldClock;

import java.util.HashMap;
import java.util.Map;

/** Converts between native clock updates and the per-session clock history. */
final class MemoryWorldClocks {
    private final MemoryClocks<Holder<WorldClock>> clocks = new MemoryClocks<>();

    void clear() {
        clocks.clear();
    }

    void sync(ClientboundSetTimePacket packet) {
        packet.clockUpdates().forEach((clock, state) -> clocks.sync(clock,
                new MemoryClocks.Reading(packet.gameTime(), state.totalTicks(), state.partialTick(), state.rate())));
    }

    ClientboundSetTimePacket snapshot(ClientLevel level) {
        long now = level.getGameTime();
        Map<Holder<WorldClock>, ClockNetworkState> states = new HashMap<>();
        clocks.snapshot(now, level.dimensionType().defaultClock().orElse(null), level.getDefaultClockTime(),
                (clock, reading) -> states.put(clock, state(reading)));
        return new ClientboundSetTimePacket(now, states);
    }

    void show(ClientLevel level, long desired) {
        if (desired < 0 && !clocks.overridden()) return;
        // An edit should never set the world's game time or resend the last server update.
        clocks.show(level.getGameTime(), level.dimensionType().defaultClock().orElse(null),
                level.getDefaultClockTime(), desired, (clock, reading) -> {
                    level.clockManager().handleUpdates(reading.gameTime(), Map.of(clock, state(reading)));
                    level.environmentAttributes().invalidateTickCache();
                });
    }

    private static ClockNetworkState state(MemoryClocks.Reading reading) {
        return new ClockNetworkState(reading.ticks(), reading.fraction(), reading.rate());
    }
}
