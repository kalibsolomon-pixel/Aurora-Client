---
status: accepted
date: 2026-12-09
---

# Memory records the client's packet stream with its own engine

The feature was called Rewind until 2026-12-10, when the owner renamed it Memory. "Backtrack" was considered and declined, because it is the name of a well-known PvP cheat module.

The owner wants a feature like Lunar Client's Rewind (2026-12-09). Aurora keeps the last few minutes of
play, a key saves them as a clip, and the clip can be watched again with a free camera. The work ships in
three PRs: the recorder and Save Clip key, then the viewer with a timeline and free camera, then a clip
browser.

## Decision

### Our own engine, no code from other replay mods

Replay Mod is GPL-3.0. Porting or bundling its code would make all of Aurora GPL, and Aurora is MIT.
Flashback's licence forbids redistribution. So neither project's code is used, and their source is not
read while this is built. Memory is written from what the game itself does: its connection, codecs and
packet handlers.

### A clip is the client's own packet stream

A clip holds clientbound packets, written by the connection's own codec. These are exactly what the
client received, in the order it applied them.

- **Where packets are recorded:**
  - A packet the client queues for its own thread (most of them) is recorded when that thread handles it
    (`PacketProcessor$ListenerAndPacket.handle`).
  - A packet handled on arrival, such as enabled features in the configuration phase, is recorded at the
    end of `Connection.channelRead0`.
  - Because the stream is in the order the client applied it, anything Memory builds on the client thread
    sits exactly between the packets before and after it.
  - Recording happens before any listener method, so features that cancel a handler (Better Hitreg) do not
    hide packets from the recording.
- **What is left out:** keep-alives, pings and mod channels. A replay shows none of them and must not answer
  any of them.
- **Configuration phase:** these packets (registries, tags, enabled features) form the session header,
  kept for as long as the connection lasts.
  - A reconfiguration, such as a proxy moving the player to another server, starts a new session. A clip
    never crosses one.
  - Turning Memory on mid-session records from the next world joined, because the header is already gone.
- **Your own player:** the server sends the local player no packets about themselves, so Memory builds
  clientbound packets for them. These are a spawn after each keyframe, then movement, head turns, swings,
  equipment and pose changes. In a replay you are an ordinary player entity.

### Keyframes

The chunks, entities and tab list at the start of a clip were set up by packets that have since left the
buffer. Every 30 s, measured from the start of the last keyframe, Memory writes a keyframe of packets built
from the client's state:

- **First tick:** the latest login, respawn, time, world border, spawn, difficulty, abilities, health and
  experience as the server last sent them, plus weather and game mode, the tab list (chat sessions left
  out) and every entity with its data, equipment and passengers.
- **Following ticks:** every loaded chunk, as `ClientboundLevelChunkWithLightPacket`. At most 0.5 ms is
  spent per tick, so at render distance 16 a keyframe takes about 5 s and no frame stalls.

Keyframe records (`STATE`) apply only when playback starts at their keyframe; otherwise they would reload
the world in the middle of a clip. The session start is a keyframe of its own, because everything from the
login packet on is in the stream. Playback may only start at a completed keyframe. A clip therefore
starts at the newest one at or before the time asked for, up to 30 s earlier.

Known gaps, which the viewer will show as vanilla would after a fresh join:

- scoreboards and teams;
- boss bars;
- mob effects and entity attributes;
- inventory contents;
- server resource packs.

### The buffer

- The buffer is in `core` (`MemoryBuffer`), made of segments of at most 5 s or 1 MB.
- Closed segments are deflated on one daemon thread, so the network and client threads only copy bytes.
- A keyframe segment and the segments after it form a group:
  - trimming to the clip length and the memory limit both drop whole groups, oldest first;
  - neither drops the newest complete keyframe before the window, so a clip can always start somewhere.
- After leaving a world, the buffer stays until the next session starts.

### The file

`<game dir>/memories/<date>_<time>.aurora-memory` is a zip holding three entries:

- **`meta.json`:** the format, the Minecraft version and protocol, the time, the duration, and whether the
  clip is from singleplayer or multiplayer. The server address is included only when Streamer Mode is off.
- **`config.bin`:** the session header.
- **`stream.bin`:** the records, from the starting keyframe on.

Every record is a kind byte, the time in ms as a varlong, then a varint-length payload. Packet ids differ
between versions, so a clip plays only on the Minecraft version that recorded it. The file is written beside
its final name and renamed into place, never over another file.

### Fair play

Clips can be watched at any time, including while still connected (owner decision, 2026-12-09). A free
camera over the recent past is a view vanilla does not allow, so Memory is an information advantage (ADR
0007) and ships off (`memoryEnabled`). It only reads what the server sent. It sends nothing, and it changes,
delays and cancels no packet.

## Considered options

- **Port or bundle Replay Mod or Flashback.** Rejected for licensing; see above.
- **Hand off to an installed Replay Mod or Flashback.** Rejected: Memory would depend on their 26.x support
  and APIs.
- **Record video instead of packets.** Rejected: it needs a bundled encoder, breaks the overhead budget, and
  a video can't be watched from another angle.
- **Record raw bytes from the network pipeline.** Rejected: singleplayer uses an in-memory connection that
  never encodes packets, and bytes taken off the wire would be in arrival order, not the order the client
  applied them.

## Consequences

- **Overhead:** with factory defaults Memory is off, and its four mixins each check one boolean, so the
  overhead budget is unchanged.
  - **Measured with Memory on** (26.3 singleplayer, render distance 16, 5 s diagnostics runs): between
    keyframes, Aurora's client-thread cost averaged 0.057–0.069 ms per frame. With Memory off it was
    0.051–0.076 ms.
  - **While a keyframe is built** (about 4.5 s every 30 s): the 5 s run containing it averaged 0.13 ms
    with a p95 of 0.66 ms at 120 fps, and 0.47 ms with a p95 of 0.77 ms at 30 fps. The first budget of
    1 ms per tick gave p95s of 1.14 and 1.25 ms, so it was halved.
- **Size:** singleplayer at render distance 15–16 uses about 6–7 MB of compressed memory per keyframe, and
  a one-minute clip is 12–25 MB on disk. Keyframes are most of both.
- **Version boundaries:** the recorder hooks are the same on 26.1.2, 26.2 and 26.3. Swing detection differs
  (26.3 replaced `swingTime` with a swing state), so it lives in each adapter's `MemoryNative`.
- **Viewer contract:** the viewer (PR 2) reads `config.bin` and then `stream.bin` from a keyframe into a
  client level, with nothing sent anywhere. It refuses clips from another version.
