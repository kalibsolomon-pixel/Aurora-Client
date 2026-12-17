package com.aurora.client.memory;

import io.netty.buffer.ByteBuf;
import io.netty.buffer.Unpooled;
import net.minecraft.ChatFormatting;
import net.minecraft.SharedConstants;
import net.minecraft.core.RegistryAccess;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.network.codec.StreamEncoder;
import net.minecraft.network.protocol.game.ClientboundSetPlayerTeamPacket;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.scores.PlayerTeam;
import net.minecraft.world.scores.Scoreboard;
import net.minecraft.world.scores.Team;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

final class MemoryTeamCacheTest {
    @BeforeAll static void bootstrap() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
    }

    private int calls;
    private final MemoryTeamCache cache = new MemoryTeamCache();
    private final StreamEncoder<ByteBuf, ClientboundSetPlayerTeamPacket> codec = (buf, packet) -> {
        calls++;
        ClientboundSetPlayerTeamPacket.STREAM_CODEC.encode(new RegistryFriendlyByteBuf(buf, RegistryAccess.EMPTY), packet);
    };

    private void check(PlayerTeam team) {
        var packet = ClientboundSetPlayerTeamPacket.createAddOrModifyPacket(team, true);
        ByteBuf expected = Unpooled.buffer();
        ByteBuf actual = Unpooled.buffer();
        try {
            ClientboundSetPlayerTeamPacket.STREAM_CODEC.encode(
                    new RegistryFriendlyByteBuf(expected, RegistryAccess.EMPTY), packet);
            cache.encode(team, codec, actual, packet);
            assertEquals(expected, actual);
        } finally {
            expected.release();
            actual.release();
        }
    }

    @Test void identicalTeamsReuseTheEncodedDefinitionUntilSomethingChanges() {
        var team = new Scoreboard().addPlayerTeam("green");
        var label = Component.literal("VIP").withStyle(ChatFormatting.GREEN);
        team.setPlayerPrefix(Component.empty().append(label));
        team.getPlayers().add("A");
        check(team);
        check(team);
        assertEquals(1, calls);
        label.withStyle(ChatFormatting.BOLD);
        check(team);
        label.append("!");
        check(team);
        team.setDisplayName(Component.literal("New team"));
        check(team);
        team.setPlayerSuffix(Component.literal("★"));
        check(team);
        team.setCollisionRule(Team.CollisionRule.NEVER);
        check(team);
        team.setNameTagVisibility(Team.Visibility.NEVER);
        check(team);
        team.setAllowFriendlyFire(!team.isAllowFriendlyFire());
        check(team);
        team.getPlayers().add("B");
        check(team);
        check(team);
        assertEquals(9, calls);
    }

    @Test void newProtocolAndUnsupportedComponentsBypassStaleEntries() {
        var team = new Scoreboard().addPlayerTeam("red");
        check(team);
        var buf = Unpooled.buffer();
        try {
            cache.encode(team, (out, packet) -> out.writeByte(41), buf,
                    ClientboundSetPlayerTeamPacket.createAddOrModifyPacket(team, true));
            assertEquals(41, buf.readUnsignedByte());
        } finally {
            buf.release();
        }
        check(team);
        team.setDisplayName(Component.translatable("gameMode.survival"));
        check(team);
        check(team);
        assertEquals(4, calls);
    }
}
