package com.aurora.client.memory;

import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.network.protocol.game.ClientboundSetTimePacket;

/** 1.21.11 has one sky clock, with a boolean daylight-cycle rate. */
final class MemoryWorldClocks {
    private final MemoryClocks<Boolean> clocks = new MemoryClocks<>();
    private boolean ticking = true;

    void clear() {
        clocks.clear();
        ticking = true;
    }

    void sync(ClientboundSetTimePacket packet) {
        ticking = packet.tickDayTime();
        clocks.sync(true, new MemoryClocks.Reading(packet.gameTime(), packet.dayTime(), 0, ticking ? 1 : 0));
    }

    ClientboundSetTimePacket snapshot(ClientLevel level) {
        return new ClientboundSetTimePacket(level.getGameTime(), level.getLevelData().getDayTime(), ticking);
    }

    void show(ClientLevel level, long desired) {
        clocks.show(level.getGameTime(), true, level.getDayTime(), desired,
                (key, reading) -> level.setTimeFromServer(level.getGameTime(), reading.ticks(), reading.rate() != 0));
    }
}
