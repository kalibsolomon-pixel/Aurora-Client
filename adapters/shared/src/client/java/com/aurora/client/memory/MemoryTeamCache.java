package com.aurora.client.memory;

import io.netty.buffer.ByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.network.chat.Style;
import net.minecraft.network.chat.contents.PlainTextContents;
import net.minecraft.network.codec.StreamEncoder;
import net.minecraft.network.protocol.game.ClientboundSetPlayerTeamPacket;
import net.minecraft.world.scores.PlayerTeam;
import net.minecraft.world.scores.Team;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Full team definitions emitted by MemoryCapture, confined to the client thread.
 * Keep only bytes from the current protocol and small, immutable comparison keys.
 * Live packet recording and the order of state records never depend on this cache.
 */
final class MemoryTeamCache {
    private static final int MAX_TEAMS = 512;
    private static final int MAX_BYTES = 2048;
    private static final int MAX_NODES = 24;
    private final Map<String, Entry> entries = new HashMap<>();
    private Object protocol;
    private int nodesLeft;

    void encode(PlayerTeam team, StreamEncoder<? super ByteBuf, ? super ClientboundSetPlayerTeamPacket> codec,
                ByteBuf output, ClientboundSetPlayerTeamPacket packet) {
        if (codec != protocol) {
            entries.clear();
            protocol = codec;
        }
        Entry entry = entries.get(team.getName());
        if (entry != null && entry.matches(team, packet)) {
            output.writeBytes(entry.bytes);
            return;
        }

        codec.encode(output, packet);
        if (output.writerIndex() > MAX_BYTES || packet.getPlayers().size() > 32
                || (entry == null && entries.size() >= MAX_TEAMS)) return;
        nodesLeft = MAX_NODES;
        Label display = snapshot(team.getDisplayName());
        Label prefix = snapshot(team.getPlayerPrefix());
        Label suffix = snapshot(team.getPlayerSuffix());
        if (display == null || prefix == null || suffix == null) return;

        byte[] bytes = new byte[output.writerIndex()];
        output.getBytes(0, bytes);
        entries.put(team.getName(), new Entry(team.packOptions(), team.getNameTagVisibility(),
                team.getCollisionRule(), team.getColor(), List.copyOf(packet.getPlayers()),
                display, prefix, suffix, bytes));
    }

    // 26.1.2 uses ChatFormatting, later adapters use Optional<TeamColor>. Both are immutable.
    private record Entry(int options, Team.Visibility visibility, Team.CollisionRule collision, Object color,
                         List<String> players, Label display, Label prefix, Label suffix, byte[] bytes) {
        boolean matches(PlayerTeam team, ClientboundSetPlayerTeamPacket packet) {
            return options == team.packOptions() && visibility == team.getNameTagVisibility()
                    && collision == team.getCollisionRule() && color.equals(team.getColor())
                    && players.equals(packet.getPlayers()) && display.matches(team.getDisplayName())
                    && prefix.matches(team.getPlayerPrefix()) && suffix.matches(team.getPlayerSuffix());
        }
    }

    // Components can change in place, including a style or a child several levels down.
    // Restrict reuse to literal text with immutable style data and compare children in order.
    private Label snapshot(Component component) {
        if (--nodesLeft < 0 || component.getClass() != MutableComponent.class
                || !(component.getContents() instanceof PlainTextContents text)
                || (text != PlainTextContents.EMPTY && !(text instanceof PlainTextContents.LiteralContents))) return null;
        Style style = component.getStyle();
        List<Component> siblings = component.getSiblings();
        if (style.getClickEvent() != null || style.getHoverEvent() != null || siblings.size() > nodesLeft) return null;
        Label[] children = siblings.isEmpty() ? Label.EMPTY : new Label[siblings.size()];
        for (int i = 0; i < children.length; i++) {
            children[i] = snapshot(siblings.get(i));
            if (children[i] == null) return null;
        }
        return new Label(text, style, children);
    }

    private record Label(PlainTextContents contents, Style style, Label[] children) {
        private static final Label[] EMPTY = new Label[0];

        boolean matches(Component component) {
            if (component.getClass() != MutableComponent.class || contents != component.getContents()
                    || style != component.getStyle()) return false;
            List<Component> siblings = component.getSiblings();
            if (siblings.size() != children.length) return false;
            for (int i = 0; i < children.length; i++) {
                if (!children[i].matches(siblings.get(i))) return false;
            }
            return true;
        }
    }
}
