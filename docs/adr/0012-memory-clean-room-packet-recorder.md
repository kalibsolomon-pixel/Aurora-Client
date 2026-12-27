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

### Optional OBS controls (2026-12-27)

Screen recording runs in a separate OBS Studio process. The JDK
WebSocket client speaks [obs-websocket 5](https://github.com/obsproject/obs-websocket/blob/master/docs/generated/protocol.md)
to IPv4 loopback only, bypassing proxies. It answers the OBS challenge and discards the session
password. OBS handles video capture, encoding, audio and file storage.

**Paste & remember** opts in to storing a credential in the system password store, scoped by game
directory and port. It requires an authenticated handshake and initial output status. Vault I/O runs
off the client thread. No password goes in config, profiles or command arguments. Only the local
`memoryObsAutoPort` is persisted by Aurora (zero disables automatic connections). Startup and
unexpected disconnects have bounded retries. Rejection, cancellation and shutdown stop retries.
**Forget** disables automatic connections even if deletion fails and reports any vault error.
The key target starts on Replay every session. Full recording always requires an explicit action.

The machine-only `memoryObsStartReplayBuffer` switch defaults to off. When enabled, it starts
the OBS Replay Buffer once per accepted connection after both initial status requests settle
and OBS reports an idle buffer. A newer buffer event or manual command takes precedence.
A failed status query gives a setup hint. There is no polling or restart loop after a manual stop.

The initial status requests and subsequent events drive the controls and HUD. The HUD extrapolates
elapsed time locally, without per-frame requests. No render hooks or frame readback are added.
Manual key presses can target both recorders independently.

The machine-only `memoryStartObs` switch defaults to off. It runs a known OBS executable with
[the minimized launch flag](https://obsproject.com/kb/launch-parameters) from its installation
directory after client startup. No executable path comes from OBS, profiles or shared settings.

An explicitly opened video uses Memory’s FFmpeg installation. Local-file inputs are restricted
to supported containers. Separate video and audio pipes allow silent playback when an audio
device or track is unavailable. Two reusable frame buffers and one dynamic texture bound the
preview cost. Seeking replaces the decoders. Closing the player stops them and queues the
texture for release on the next frame. See the [setup and key behavior](../MEMORY_COMPARISON.md#screen-recording-with-obs-studio).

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
  kept for as long as the connection lasts. Held clips share the exact-size header. Appending a late record or starting a new session uses a separate array, so older clips keep their configuration. Saving copies the header on the I/O worker.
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

- **First tick:** the latest login, respawn, world border, spawn, difficulty, abilities, health and
  experience as the server last sent them. Capture stores current game time and a full clock snapshot.
  Minecraft also sends time updates with just one clock or no clocks. Each clock keeps its last rate
  and fraction between updates, and the active clock uses the time visible in the level. Capture adds weather and game mode, the tab list (chat sessions left
  out), scoreboard objectives, scores, teams, boss bars and the local player.
- **Following ticks:** other entities with their data, equipment and passengers, and every loaded
  chunk as `ClientboundLevelChunkWithLightPacket`. The chunk pass
  targets 0.12 ms per tick in the background and 0.75 ms while waiting for a requested recording
  or resume to become playable. Both process at least their share of the queue over 400 ticks
  (20 s at 20 TPS). A chunk already being serialized may run over the target.

Every snapshot still includes all teams in order. For unchanged teams with simple literal labels,
Memory reuses the current connection codec's encoded bytes. It checks the ordered members, options,
visibility, collision, color and full text trees before reuse. The cache holds at most 512 definitions
of up to 2 KiB each and resets on disconnect, session change or a new codec. Live packets and
verification mode always use the codec directly.

Keyframe records (`STATE`) apply only when playback starts at their keyframe; otherwise they would reload
the world in the middle of a clip. The session start is a keyframe of its own, because everything from the
login packet on is in the stream. Playback may only start at a completed keyframe. A clip therefore
starts at the newest one fully in place by the requested time. The extra footage with the default Save Clip key depends on keyframe timing.
From marker saves from the most recent buffered marker to the pause boundary or the latest packet during live play. The option requires playable footage after the marker. Trimming its segment or changing sessions clears the bookmark. Capture and range selection use the same buffer lock.

The pause panel also offers one-time 15, 30 and 60 second windows. These play only the selected tail
of the available buffer and keep earlier reconstruction packets hidden. If the world pauses, all panel saves
end at the packet time when the pause menu opened. Markers added inside the paused panel appear
on the last visible frame. Where a marker and a range handle overlap, use the upper half to inspect
the marker and the lower lip to drag the handle. Servers that keep playing use the latest packet. The optional
`bufferWindow` metadata flag identifies an original capture with a known end time for Pulsar matching.
Save Range removes that flag. Saving or closing the panel returns the choice to Default without writing config.

Known gaps, which the viewer will show as vanilla would after a fresh join:

- mob effects and entity attributes;
- inventory contents;
- server resource packs.

### The buffer

- **The buffer** (`core` `MemoryBuffer`): made of segments of at most 5 s or 1 MB, backed by a small recycled buffer pool with zero-copy handoff on close.
- Closed segments are deflated (level 4, reusing a single `Deflater` freed on `clear()`) on one daemon thread with idle timeout, so the network and client threads only copy bytes and no background thread stays alive while Memory is off.
- The compressor reserves raw array capacity against the RAM limit, with at most 256 admitted segments. The rolling window counts whole raw arrays, the header and queued bytes still needed after eviction. A held clip, the newest reconstruction group and working memory can outlive or exceed that budget.
- If the worker stalls, the buffer trims whole groups and keeps unqueued segments readable until the worker catches up. If a single group fills the window under pressure, capture pauses until a new keyframe so playback cannot cross a gap. A recording stops at the first segment that cannot be queued and finalizes its accepted footage in order.
- Large `STATE` payloads (≥ 512 B, chiefly keyframe chunks) are deduplicated across keyframes in RAM by SHA-256 content hash with per-group reference counting, so unchanged chunks stay resident once while clips still reconstruct the exact original stream bytes.
- A keyframe segment and the segments after it form a group:
  - trimming to the clip length and the memory limit both drop whole groups, oldest first (releasing unreferenced deduplicated `STATE` entries);
  - neither drops the newest complete keyframe before the window, so a clip can always start somewhere.
- After leaving a world, the buffer stays until the next session starts, while live connection/protocol/capture references (`ClientLevel`, `ItemStack`s, `ProtocolInfo`, thread-local buffers) are released promptly. Turning Memory off clears the buffer, session header storage and compressor state immediately.

### The file

`<game dir>/memories/<date>_<time>.aurora-memory` is a zip holding three entries:

- **`meta.json`:** the format, the Minecraft version and protocol, the time, the duration, and whether the
  clip is from singleplayer or multiplayer. The server address is included only when Streamer Mode is off.
  Optional `playable` intervals (`fromMs`, `toMs` relative to the first stream record) describe when the world
  was ready, excluding setup and recording gaps. `durationMs` keeps the stream duration. The library uses
  `timelineMs()` to subtract the initial setup time. The viewer jumps across pauses at cuts. Files without
  intervals still load and use their stored duration.
  Clips saved from Pulsar also carry the local recording UUID in `fightId`. They retain setup packets
  for reconstruction and use `startMs` to hide them and any earlier markers. Their duration starts
  at the in point and their timestamp anchors the last packet kept. Save Range drops the association.
- **`config.bin`:** the session header.
- **`stream.bin`:** the records, from the starting keyframe on.

Every record is a kind byte, the time in ms as a varlong, then a varint-length payload. Packet ids differ
between versions, so a clip plays only on the Minecraft version that recorded it. The file is written beside
its final name and renamed into place, never over another file.

### The viewer

Minecraft runs one world at a time, so watching a clip leaves the current world first, after asking (owner
decision, 2026-12-09; a second world drawn inside the session was declined as far larger and riskier). The
Memory buffer survives this, so a clip can still be saved afterwards.

- **Connection:** the viewer builds a `Connection` on an `EmbeddedChannel` whose only outbound handler
  drops every write, so nothing the client tries to send goes anywhere. It hands `config.bin`, then
  `stream.bin` from the chosen keyframe, to the game's own configuration and play listeners on the client
  thread. Memory's recorder ignores this connection.
- **Camera:** the login packet is rewritten with an entity id no server uses (and secure chat and online
  mode off), and the listener's local profile gets a fresh UUID. The recorded player, who is the same
  account, then spawns as an ordinary player entity. The camera gets a hidden tab-list entry in spectator
  mode, which is what lets it fly through blocks. Free camera is the default; "Your View" looks through the
  recorded player's eyes.
- **Dropped packets:** by type id, the same on every version. These are packets that would move or reshape
  the camera player, open menus or inventories, prompt downloads or dialogs, leave or reconfigure the
  world, or change the replay's clock. Game mode changes, the credits and the demo screen are dropped too.
  Signed player chat cannot be checked offline, so it is shown as plain system chat in its chat type's
  format.
- **Clock** (`core` `MemoryPlayback`): pause and 0.25× to 16×. Select the speed between − and + to use a
  preset, drag, or enter a multiplier with up to two decimal places. The duration estimate for a
  constant speed excludes recording pauses. The selection applies to this playback and its exports.
  Set key stores a speed at the playhead, and Use for next key leaves existing animation intact.
  Slower and Faster move to the adjacent preset. The client never ticks faster than 20 times
  a second, so faster speeds apply more recorded time per tick, while slower ones lower the replay world's
  own tick rate (and raise the camera's flying speed to match) so movement stays smooth. Pausing freezes
  the replay world; the camera still moves.
- **Seeking** (`core` `MemoryTimeline`): a forward jump of up to 60 s plays the packets in between at
  25 ms of work per tick. A longer jump, or any jump back, leaves the replay world and starts again at the
  newest keyframe in place by the target.
- **Memory:** a clip is read with its stream held to about 256 MB. A larger clip keeps only every n-th
  keyframe (the first always) and all of its live packets, so it can still be seeked, at coarser points.
- **Controls:** a timeline bar along the bottom while the clip plays. Esc opens the controls screen instead
  of the pause menu: a timeline to scrub, five seconds back and forward, pause, speed, camera, Minecraft's
  options (above the strip's left end) and Leave Clip, a red button standing apart above its right end.
  A review opened from Memories returns to a fresh library with its search, sort, filter and watched row
  in place. Pulsar restores its dashboard. Both use a new title screen as their parent after playback.
  The library checks the format, the presence of both packet entries and the metadata checksum.
  The JSON index has a 16 MiB read and write limit independent of the footage size.
  Before decompressing footage the worker checks the protocol, Pulsar selection and configuration
  record boundaries. It verifies packet checksums and indexes the timeline before disconnecting. Large recordings stream retained records directly into the playback
  buffer, skipping discarded snapshot payloads. The first complete snapshot after each cut stays available. A missing
  or unreadable file keeps the world open and offers Back or Try again. A superseded load cannot replace
  a new screen or disconnect a new world. Direct playback returns to the title screen. The arrow keys seek
  and change speed, and Enter pauses. Until the clip browser (part 3), Memory's settings have a Watch
  button for the latest clip.

### Recordings and the library

Besides the always-on buffer, Memory records whole sessions, as Lunar's Rewind does (owner scope, 2026-12-10).

- **Writing to disk:** the worker opens the file and a recording taps the buffer (`MemoryBuffer.SegmentListener`) and writes each segment as it is compressed, on the same thread, to an append-only `*.recording` file (`core` `MemoryRecordingFile`). Each chunk is written whole and forced to disk, so a recording's length is not bounded by RAM. Stopping turns the file into an ordinary clip (`kind: recording` in `meta.json`).
- **Starting:** the HUD shows preparation progress before counting whole seconds of playable footage. With the indicator disabled, brief messages announce manual transitions instead. A recording starts at a fresh keyframe, which it asks the capture for. It writes nothing before that keyframe. An optional `T` chunk stores the request time on the capture clock so finalization and crash recovery can date the recording from its actual first record.
- **Pausing:** each change of listener seals the open segment. Queued segments retain the listener they had when submitted, so pausing or stopping drains the right recording even when compression falls behind. Resuming asks for another keyframe and writes a `CUT` record before it. The world in between is unknown. Playback jumps immediately after the last pre-pause frame to the next completed keyframe, even for older recordings where the cut carries the later resume timestamp. Stopping during an incomplete resume leaves playback at the last usable frame.
- **Markers:** a marker is a `MARKER` record carrying its label. Markers go into the stream, so clips saved afterwards carry them too. `meta.json` lists their times.
- **Server switches:** a reconfiguration ends the current part. With Keep Recording on Server Switch on, the next part starts when the new server's world arrives, as `… recording part N`. Leaving the world ends the recording; Record When Joining starts one on every join.
- **Crash recovery:** at launch, recordings a crash left behind are turned into clips, minus any half-written last chunk.
- **Controls:**
  - Record, Pause and Marker keys, all unbound by default;
  - a hideable top-right indicator for preparation percentage, playable time and pause state, with a steady dot under reduced motion. A manual start or resume can replace a periodic snapshot that has not finished yet. It never interrupts another manual snapshot. The per-tick chunk budget stays the same.
  - recording status replaces stale pause and resume messages. A marker placed while paused or preparing is identified as a buffer-only marker. Save results and errors stay queued. Gameplay notices sit above the hotbar, and HUD exports suppress local notices.
  - the timer counts packet time only after the first complete frame in each part of a recording. The save confirmation, library and Longest sort use the sum of the playable intervals. The editor retains the original timestamps across pauses.
  - a Memory icon in the pause menu opens the recording controls, marker action and Library. The panel previews how much footage Save Clip can include, the buffer target and RAM usage. It reports preparation while waiting for a complete keyframe.
- **Resume** and **Restart** appear on partially watched rows in Memories. The colored line below the
  thumbnail tracks the editor clock, including jumps across pauses. Up to 32 positions stay in memory
  for this game session. Leaving within a second of the start or end clears that position. Renaming moves
  the position and deleting clears it. Watch Latest and Pulsar shortcuts keep their own starting points.
- **Library** (`MemoryLibraryScreen`, on the shared list screen; pure sorting/filtering/sidecar logic in `core` `MemoryLibrary`): every clip and recording with a thumbnail preview, kind (`Clip` / `Recording` / `Recording part N`), duration, marker count (recorded plus viewer-added), date and time, file size, and server or `Singleplayer` (omitted in Streamer Mode), plus the Minecraft version first when it differs. Filter by All, Clips, Recordings, Pulsar or Marked and sort by Newest, Oldest, Longest or Largest. Pulsar clips also appear under Clips and start in Follow mode. Their Pulsar button looks up the linked recording by ID without starting playback, even if the clip needs another Minecraft version. Search matches the name, kind, Minecraft version, visible server label or a marker name. When a marker supplies a search term, the row shows its name. On compatible clips, Jump opens a single match paused on its recorded frame with Edit controls. If several flags match, Choose lists them in time order. Only the picker requests the start of the playback clock on the worker. It falls back to numbered matches if a clip lacks intervals and its first snapshot exceeds the scan budget. Clear the search to restore the usual playback actions. Memory checks that the named marker is still present and playable before leaving a world. Streamer Mode excludes server labels from search too. Ctrl+F focuses search and Esc clears search or resets the filter. The summary shows the matching count and size. Listing, creating the folder, renaming and deleting run on the worker. A missing folder is normal before a first save. Failed scans and unreadable files show a Retry action and keep other readable clips available. Pulsar also offers Retry when the scan is incomplete and no linked replay is available. Hover a shortened name to expand it to as many as three lines within the row. The rename field accepts up to 120 characters and flags longer input before saving. Renaming checks for sidecar conflicts and attempts to roll back a partial move. Watch is disabled for incompatible protocols and Watch Latest skips those files. Delete asks again on the same button. Open the library from Memory's settings, global search, the pause menu or the capture panel, even with capture off.
- **Automatic titles**. The library formats generated timestamps as a type and readable time, with the date on the details line. It labels split parts, copies and trims. Search in Memories and Pulsar accepts both the visible time and the original filename, subject to opponent privacy. Renaming edits the filename. Custom names stay literal.
- **Pulsar review**. When Pulsar opens a clip, playback checks that its metadata still matches and overlays temporary attack markers on the indexed timeline. The clip’s byte arrays are shared. Only the review session sees the merged markers. The original stream and edit sidecar remain unchanged. While paused, marker navigation uses exact times to keep closely spaced swings reachable. The HUD and idle editor show the name at the playhead. A marker named by the player takes priority over a Pulsar result at the same instant.
- **Keyboard search**. Ctrl+F selects the existing search. Up, Down, Page Up and Page Down move between matches while typing stays in the search field. Enter takes the highlighted row’s Watch, Resume or Jump action and keeps the same compatibility and world-exit checks as clicking. Scrolling the list keeps the target in view. Cancel or leave a keyboard-opened replay to continue from the same search result if the file still matches.
- **Window resizing**. The library keeps the highlighted result in view and reuses its list during a resize. Opening the library again, retrying a scan or changing a clip refreshes the list. Search, Jump to time and marker naming keep the caret and text selection as the window changes size.
- **Opponent privacy**. When Streamer Mode hides other players, the library, search, Pulsar links and watch confirmation replace generated `timestamp vs player` titles with `timestamp fight`. Opening and accepting the masked rename field leaves the file alone. User-written titles and markers can still include identifying text. This changes only the on-screen label, leaving filenames, packets and exports untouched.
- **Thumbnails** (`MemoryThumbnails`): saving a clip directly in Memory, starting a recording, or trimming a range queues a world-only capture inside `GuiRendererGlassMixin` right after the world renders and before the GUI/HUD draws, using `Screenshot.takeScreenshot` (async readback, never stalling the client thread), downscaling to 256 px wide on `MemoryRecorder.WORKER`, and atomically writing a `<clip file>.png` sidecar beside `<clip file>.edits.json`. Renaming or deleting carries or removes the sidecar; finished or recovered recordings carry their `.recording.png` sidecar along. Pulsar fight offers use the clip icon. This avoids a speculative capture after every fight and prevents a later save from photographing an unrelated scene. Library rows and Pulsar replay previews share a center crop. Streamer Mode replaces the image with a clip or video icon on both screens, including when enabled with a screen open. They decode thumbnails lazily off-thread into a bounded LRU texture cache, show a themed placeholder icon when missing, and defer GPU texture release to `UiLayerCache.beginFrame()` (closing the screen retires all cached textures). At most twelve requests can be decoding or awaiting upload at a time. Writes invalidate pending decodes, and late workers cannot replace images from a reopened screen.

### The editor timeline

The viewer edits clips without rewriting them. What a player changes is kept beside the clip as `<clip>.edits.json` (`core` `MemoryEdits`); renaming or deleting in the library carries the file along.

- **Autosave and recovery.** The icon beside Undo shows save progress. Opening a clip or browsing the library leaves the edits file alone. If the file contains broken JSON or UTF-8, the viewer opens without those edits and backs up the damaged bytes beside the clip before the first change. Files over 16 MiB, links and unreadable files are left alone. Memory checks the bytes on disk against the last loaded or saved copy before writing or clearing edits. If another copy appeared, changed or disappeared, saving pauses. Click the warning or press Ctrl+S in the controls to back up the disk copy and save your changes. A write failure offers a retry. Leave Clip waits for a pending save and asks before discarding unsaved edits. Backups end in `.bak` and stay in the folder independently of the clip. Undo and Redo are dimmed when empty. Large histories can keep fewer than 50 undo steps to limit memory use.

- **Markers:** recorded `MARKER` records and markers added in the viewer (M) both show as ticks on the bar and on the controls' timeline. `[` and `]`, or the controls, jump to the previous and next marker. A jump never lands on the marker it starts from. Click a viewer-added flag to pause and name it, then press Enter to save or Esc to cancel. Playback returns to its previous state. A blank name restores the default. Names stay with the flag when moved and support undo and redo.
- **Range:** I and O set the in and out points, drawn as a band on the timeline with draggable in/out bracket handles on the editor track. Preview plays the selection once and pauses at Out. Stop pauses where you are. Manual seeks leave preview, and changing the range stops it. Preview, Save Range and export resolve missing endpoints to the clip edges and skip recording pauses together. Save Range writes that span as a new clip, `… trimmed` (`MemoryClipFile.trim`). It starts at the keyframe in place by the in point and keeps the span's later keyframes for seeking. `meta.json` stores the in point and a `trimmed` flag, including for a range starting at zero. A timestamp-only `END` record holds the final frame when the out point falls between packets. The selected start, end and playable duration appear between Options and Leave Clip, including while dragging the handles. The library counts only playable time. Edit notices replace earlier ones and clear on exit. Save Range copies viewer-added markers within both endpoints into the new clip’s own edits file, leaving the original and unrelated edits alone. The worker uses the viewer’s already indexed packets and header. It does not reopen or decompress the source. Save Range stays busy during the write and skips names with existing edits or thumbnails. Like playback, a large clip may have fewer seek snapshots. Reconstruction starts at the preceding retained snapshot, so a trim can contain earlier packets needed for playback. Temporary Pulsar cues stay out of the new clip.
- **Cuts:** the HUD and editor shade the full pause and world reconstruction interval. The editor caches marks at the menu scale so handles and the playhead stay aligned when HUD scale differs. Hovering shows the boundaries. Scrubbing and dragging snap to a playable edge. Forward and backward steps cross the gap in the requested direction. Save Range and export reject selections containing only a pause. Existing edits keep their original timestamps.
- **Jump to time:** Click the playback clock or press Ctrl+G in the controls. Enter seconds or minutes and seconds (`1:23.45`) with up to three decimal places. Jump pauses playback at that time. In a recording pause the dialog previews the nearest recorded boundary. Cancel restores the previous playback state. Seeking outside a zoomed view brings the target into view without resetting the zoom. On clips longer than five seconds the transport offers Zoom in when space allows. Click again to fit the whole clip.
- **Interactive timeline** (`MemoryTimelineWidget`, pure viewport/snap math in `core` `MemoryTimelineView`): a docked track view along the bottom of the editor. From the top: a ruler, the scrub/range/marker track, a voice lane when the clip has speech, one row for each key track, and an overview strip.
  - **Key tracks** (`core` `MemoryTrack`): Camera, FOV, Speed, Time of Day and Shake. Each row has +, − and an eye. + sets a key at the playhead, − removes the nearest one, and the eye mutes the track without losing its keys. The lines between keys show how they ease. The rows fold away, and start folded when the window is under 280 units tall.
  - **Selecting:** click a key, Ctrl-click for more, or drag a box over empty rows. Selected keys drag together. Ctrl+A, C, X and V and Delete work on the selection, and Paste lands at the playhead.
  - **Menus** (`MemoryMenu`): right-click a key for Go To, Look From Here, Replace With Current View, Edit Value, easing, Copy and Remove. Markers offer Go To, Rename and Remove. Double-click a key to go to it.
  - **Zoom and pan:** mouse wheel zooms centred on the cursor from the whole clip down to ~5 s visible; right-drag or middle-drag on empty track, Shift+wheel, or dragging the overview strip pans; zoom and pan persist for the clip session.
  - **Export files**. Every job renders to its own working directory under `memories/exports`. A finished video or frame folder is moved into place without replacing another export. A duplicate name gets a numeric suffix. Cancellation removes only the job's working files. If publication fails, Memory keeps the finished render in the working directory and reports where to find it.
  - **Export controls** are in the export window (see Video export). Audio and interface preferences are kept when switching to a silent GIF or a fixed resolution that omits the interface. With no selection, Preview on the Clip page plays the whole clip once. Both folder buttons prepare their directories on the storage worker.
  - **Export progress**. The bar, percentage and footage clock follow the selected footage, excluding pauses and keyframe setup. Playback speed affects the output length. The HUD shows the export format, dimensions, frame rate and number of captured frames. GIF shows the capped output width and frame rate. The cancel hint disappears while finishing. Before the first frame and after each pause, Memory waits for terrain to build and the vanilla chunk fade to finish so nearby entities can render. The wait keeps its ten-second limit.
  - **Recorded marker names**. Right-click a recorded flag and choose Rename. Click it to seek. Clear the name to restore its original label. These names live in the edits file under the original stream time. They appear in Memories search and on the paused playhead, support undo and redo and stay with a saved range. The flag stays fixed and counts once. Pulsar review markers remain read-only.
  - **Scrub, drag and delete:** left-dragging empty track scrubs and seeks on release; left-dragging a key, viewer-added marker (recorded markers stay fixed), or in/out handle moves it, snapping to whole ticks (50 ms) and magnetically to the playhead when near it; Esc cancels an in-progress drag. Every move or removal commits once through `editsChanged`, so Ctrl+Z / Ctrl+Y undoes and redoes it cleanly and saves to `<clip>.edits.json`.
  - **Live readout:** hovering or dragging shows a compact floating pill above the controls with the cursor time or the item's kind and time (`m:ss.cc`).

### The cinematic camera and visuals

These follow the shape of Flashback's camera tools (its public feature list only; no code).

- **Camera modes** (`MemoryCamera`):
  - Free;
  - Their View, through the target's eyes;
  - Follow, behind and above the target;
  - Orbit, circling the target every 12 seconds of playable footage. Pausing holds the view, and seeking or exporting uses the same angle at the same time. A prefix sum excludes recording pauses from the camera clock.
  - Camera Path.

  The Camera page offers all five modes directly. Camera Path becomes available with two keys. C still cycles through available modes during playback.
  The target is the recorded player, or any entity picked under the crosshair (T). Follow, Orbit and Path move an invisible marker entity, which the game renders from. It is placed every tick, so the game's own interpolation keeps motion smooth. The marker type comes from `MemoryNative`: `EntityType` on 26.1, `EntityTypes` from 26.2.
- **Camera keyframes** (`core` `MemoryCameraPath`, stored in the edits file) hold position, yaw, pitch, field of view and roll. Each one moves on to the next by Smooth (eased), Linear, Spline (Catmull-Rom through its neighbours, never across a cut) or Hold (stays still, then cuts to the next keyframe at its time; the camera snaps there instead of gliding over the frame, and the drawn path breaks). Yaw turns the short way. The camera holds still before the first keyframe and after the last.
  - The path is drawn in the world while the camera is not flying it (`MemoryPathPreview`): a dashed yellow line where the camera moves, a wireframe camera at each key showing its real field of view, roll and the output's shape, orange for selected keys and a red camera at the playhead. A muted track turns grey. The preview never reaches a video, and can be turned off under Visuals.
  - FOV and roll are applied per frame through `MemoryFovMixin` (the camera's FOV) and `MemoryRollMixin` (`GameRenderer.bobHurt`, `rotateAround`, ordered ahead of the hurt-camera hooks).
- **Look:**
  - **Time of day** on Visuals previews the paused scene. Try Recorded, Sunrise, Noon, Sunset or Midnight, drag the slider, or enter a 24-hour time such as 18:07. The focused slider moves by a minute with the arrows or ten minutes with Shift. **Apply to clip** sets a fixed sky or restores Recorded. **Set key** saves a time at the playhead. If keys already control the sky, **Use for next key** chooses the value for Edit without changing the existing keys. Enter in the field or slider activates the highlighted action. Cancel restores the prior sky and playback state without saving a draft.
  - A time override freezes only the current dimension’s clock. Recorded time packets still update game time and the other clocks. Turning the override off restores the recorded sky at the current game time, including paused and fractional rates. Older clips missing a clock sync use the sky visible in the replay as their starting point.
  - **Weather** (Recorded, Clear, Rain, Thunder) works the same way with the rain and thunder game events.
  - **Layers** (`core` `MemoryLayer`, `MemoryVisuals`) leave a part of the picture out of the clip and its exports: Blocks, Entities, Players, Particles, Sky and Fog, and from the interface Chat, Boss Bar, Titles, Scoreboard and Action Bar. The choice is kept with the clip. Hiding Blocks also works with Sodium. Each hook acts only while a clip is being watched.
  - **Hiding:**
    - nametags, through `MemoryNametagMixin`;
    - every player but the recording one;
    - a picked target, through `MemoryEntityVisibilityMixin`. It is per version, because `EntityRenderer.shouldRender` gained a partial-tick argument in 26.3.
- **Night vision** (kept with the clip) lights dark scenes through a hidden, endless night-vision effect on the camera player, which the lightmap reads whatever the camera follows.
- **Camera shake** (Off, Subtle, Strong) on Follow, Orbit and Camera Path: slow sines at unrelated frequencies (`MemoryCameraPath.shake`), sampled from recorded time, so the preview and an export shake the same way.
- **Clean footage:** Aurora's world overlays (hitboxes, waypoints) are hidden in a clip unless its Overlays option is on, and the block outline never draws there; otherwise they would land in every export. The camera's own spectator body and rig are never drawn.
- **Players** (P, or Target on the Camera page): a list of the players in range, the recorder first, to watch through one's eyes, follow one, or hide one (Replay Mod's player overview, Flashback's player list).
- **Guides:** thirds, centre and the export frame, which shows what a resolution of another shape will cut off. They are drawn with the interface, so never exported.
- **Start view:** the free camera starts behind and above the recorded player when there is space. Free Camera at startup, Follow and Orbit check the line of sight. Under ceilings they try eye height, then other angles if a wall is too close. Saved paths keep the chosen shot.
- **Keys:** vanilla keys that open screens with nothing to show in a clip (chat on T, which picks the target; social interactions; advancements; inventory; saved hotbars on C) are swallowed while watching.
- **Keyframe jumps** (Shift+[ and Shift+]): to the previous or next keyframe of any kind (camera, speed, time). The controls' Previous and Next buttons also stop at markers. They search the sorted tracks directly. Seeking backwards or crossing a recording pause reopens the controls after the world loads if they were open. Paused and scrubbed timestamps show hundredths. Recorded chat and notices clear the controls even when menu and GUI scales differ.
- **Undo** (Ctrl+Z, Ctrl+Y to redo, or the Undo and Redo buttons on the timeline): every change to a clip's edits (keyframes, keys, markers, range, looks) is kept as a snapshot of the edits file, 50 deep for the session, after FlashbackNH's keyframe undo.
- **The lens** (`-`/`=` zoom in 5° steps, `Z`/`X` roll, `R` level): field of view and roll for the cameras the player steers (Free, Follow, Orbit), through the same FOV and roll hooks Camera Path uses. A new camera keyframe keeps the lens, so a path can zoom and tilt from key to key. Their View keeps the recorded player's own view. While paused, `,` and `.` step one tick back or forward (a step back may reload from a keyframe).
- **Value keys** (after Flashback's speed and time keyframes; `core` `MemoryKeyTrack`, kept in the edits file):
  - a speed key keeps the chosen multiplier at that moment, and playback eases (smoothstep) from one to the next: ramps into slow motion, timelapses. Speeds stay within 0.25×–16×; fractions of a millisecond carry over so a keyed 2.37× keeps exact time. While keys play, Slower and Faster set the speed the next key keeps;
  - a time key keeps the time chosen on Visuals, or the visible sky when set to Recorded. The sky turns forwards between keys, crossing midnight when the next time is earlier. The first frame after a seek or a cut uses the new playhead position.
  - an FOV key zooms without a camera key, in any camera mode, and wins over the field of view in the path. A shake key sets how strongly the camera shakes from that moment;
  - every key has its own easing: Smooth, Linear or Hold, and Spline for the camera;
  - all drive the same clock exports use, so a video follows them.
- **Speed:** up to 16×, for timelapses. Voices play between 0.5× and 2× and are silent outside that. Pausing freezes the world while the camera still moves (Flashback's freeze).
- **Controls** (owner, 2026-12-23, "improve Memory based off of Flashback", replacing the compact four-tab strip of 2026-12-10):
  - `MemoryViewerScreen` is a dock along the bottom and a panel on the right, with the clip in full view between them. Nothing dims it. The dock holds the time (click or Ctrl+G to jump), the transport, the speed, buttons to fold the rows and hide the panel, Export (Ctrl+E) and the timeline;
  - the panel has three pages. **Camera**: view, target, FOV, roll, easing and shake. **Visuals**: sky, weather, night vision, layers and guides. **Clip**: range, voice volumes, highlights, stats and projects. A page is as tall as its rows and scrolls when the window is short (`MemoryRows`);
  - Options and Leave Clip sit above the dock. Dock, panel and those two draw in one glass pass;
  - every control explains itself on hover, with its key. Ctrl+Z and Ctrl+Y undo and redo while the editor is open;
  - the playback bar shrinks to one line and the track while playing, and lists the keys only while paused;
  - toasts move above whichever of the two is showing.
- **Hooks:** every viewer mixin is gateless and harmless alone: each acts only while a clip is being watched.

### Video export

The export window (`MemoryExportScreen`) renders the range from the in point to the out point, or the whole
clip, to a video, with Minecraft's own sounds and any recorded voices synced to the export clock. Choices are
machine settings shared with *Export Defaults* in Memory's settings. An export takes a copy of them when it starts or joins
the queue (`core` `MemoryExportSettings`), so changing the window later never reaches it.

- **Choices:**

  | | |
  |---|---|
  | Format | MP4, MKV, MOV, WebM, GIF, PNG frames |
  | Video codec | H.264, H.265, AV1, VP9, VP8, ProRes, as the format allows |
  | Encoder | Automatic, or any that FFmpeg has and this computer can run, on the processor or graphics card |
  | Rate | Quality, or a bitrate from 0.5 to 200 Mbps |
  | Size | Window, the presets, or custom from 64 to 8192 pixels |
  | Frame rate | 24, 30, 50, 60, 120 or custom, 1 to 240 |
  | Motion blur | Off, or 2 to 16 frames blended into each |
  | Smooth Edges | Renders at twice the size and averages down |
  | Audio | Game sounds with a volume, microphone, voice chat; AAC, Opus, FLAC or PCM; a bitrate for the first two |
  | Separate Tracks | Adds each source as its own named track after the mix |

- **Encoders:** a build of FFmpeg lists encoders the computer may not have the hardware for, so Memory tries each
  once on a tiny picture before offering it. Automatic takes the first that works.
- **Motion blur and Smooth Edges** render more or larger frames and blend them inside FFmpeg, so GIF and video have them
  and PNG frames do not. The game never renders more than 960 frames for a second of video, and a frame size that will not
  fit in memory is refused before the export starts.
- **Queue** (`MemoryExportQueue`): up to 20 exports of the open clip, one after another. Each keeps its settings, range,
  camera, speed and edits as they were when it was added. The clip is put back as it was when the queue ends. What did not
  finish stays queued, and closing the clip drops it.
- **Reels** join shots without encoding video again, so they are always MP4 with one mixed audio track. Every shot uses the
  settings from when the reel started (`MemoryProjectMovie`).
- **FFmpeg** makes every format but PNG, which is a folder of frames with `audio.wav` beside them and one more WAV for
  each separate track. Exports go
  to `memories/exports/`.
- **FFmpeg discovery, encoder probing and one-click download** (`core` `MemoryFfmpegPlan`, `MemoryFfmpeg`,
  `MemoryFfmpegDownload`, `MemoryFfmpegScreen`): Aurora does not bundle FFmpeg in its mod JAR (an 80–200 MB binary with
  licensing requirements). When a video export starts, Memory looks for FFmpeg in order: (1) Aurora's managed folder
  `<game dir>/aurora/ffmpeg/bin/ffmpeg(.exe)`, (2) `PATH`, and (3) common install locations that GUI launchers often
  omit (`/opt/homebrew/bin` and `/usr/local/bin` on macOS, `/usr/bin` and `/usr/local/bin` on Linux, and WinGet's
  `%LOCALAPPDATA%\Microsoft\WinGet\Links`, Chocolatey's `bin`, and `%ProgramFiles%\ffmpeg\bin` on Windows). Once found,
  Memory probes `ffmpeg -hide_banner -encoders` once off the client thread and caches the result per binary, selecting
  H.264 in order `libx264` → `h264_mf` → `libopenh264` → `h264_nvenc` → `h264_qsv` → `h264_amf` (with per-encoder
  High/Medium/Small quality flags and a near-lossless GIF intermediate) and WebM in order `libvpx-vp9` → `libvpx`. If no
  FFmpeg is found (or when the player presses **Get FFmpeg** in Memory's settings), a themed consent screen names the
  source (BtbN `FFmpeg-Builds` GitHub release), approximate download size, licence (**LGPL v3**) and destination folder
  before downloading anything. On consent, Aurora downloads the platform's **LGPL** build
  (`ffmpeg-master-latest-<win64|winarm64|linux64|linuxarm64>-lgpl.<zip|tar.xz>`) off the client thread with progress,
  cancel and error toasts (`MemoryNotices`), verifies it against the release's `checksums.sha256` (failing closed: without a published checksum nothing is downloaded or installed),
  extracts `bin/ffmpeg(.exe)` and `LICENSE.txt` atomically into `<game dir>/aurora/ffmpeg/` (marking it executable on
  Linux), and resumes the export. On macOS, where BtbN publishes no build, the consent screen directs the player to
  `brew install ffmpeg` and downloads nothing. **Remove Downloaded FFmpeg** in Memory's settings deletes only
  `<game dir>/aurora/ffmpeg/`.
- **Managed FFmpeg licence note:** the optional FFmpeg binary is LGPL-3.0 (never GPL, so Aurora never steers players to
  a GPL build). It is downloaded directly from BtbN's GitHub release at the player's explicit request and is **not**
  bundled with or distributed by Aurora; its upstream `LICENSE.txt` is unpacked alongside the binary in
  `<game dir>/aurora/ffmpeg/`, and `THIRD_PARTY_NOTICES.md` (which lists only code, fonts and libraries shipped inside
  the Aurora JAR) does not claim it as a bundled library.
- **Include Interface** (`memoryExportHud`, off by default; Lunar Rewind's UI rendering): the frame is read after the
  interface is drawn instead of before (a second hook on `GameRenderer.render`), so the clip's chat, scoreboard, boss bars
  and titles are in the video. Aurora's own HUD (every `Timed.hud` element, including the viewer's bar and toasts) and the
  crosshair (`VanillaHudElements.CROSSHAIR`, wrapped) stay out, and progress shows in the window title instead. The
  interface is drawn at the window's size, so it only goes into Window-resolution exports; other resolutions export
  without it and say so. Keyframes now also repeat teams, objectives, scores, display slots and boss bars
  (`BossHealthOverlayAccessor`, `MemoryNative.bossOverlay`), which the server sends once: clips starting later had
  neither a sidebar nor boss bars nor team colours.
- **GIF** (no sound, at most 20 fps and 640 px wide, for sharing): frames go to a near-lossless H.264 intermediate
  (using the probed H.264 encoder, e.g. `libx264` CRF 12 or `h264_mf` quality 95), then two quick FFmpeg passes make one
  palette for the whole clip (`stats_mode=diff`) and the GIF through it, redrawing only what changed. A palette per
  frame streamed straight from the frames was tried first: a 6 s 720p clip came out at 46 MB; this way it is 4 MB at
  640 px, and reading a file twice holds no frames in memory. The intermediate and palette are removed afterwards, and
  on cancel.
- **Resolution and orientation** (`MemoryExportPlan.Resolution`, `MemoryExportCameraMixin`,
  `MemoryExportPresentMixin`, per-version `MemoryExportPreview`): `memoryExportResolution` offers `Window`
  (default), `720p` (1280×720), `1080p` (1920×1080), `1440p` (2560×1440), `4K` (3840×2160) and
  `Vertical 1080×1920` (1080×1920), and `Custom`. Target dimensions clamp to the GPU's maximum texture size while preserving
  aspect ratio and flooring clamped fixed presets to even sizes ≥ 2 for `yuv420p` (odd `Window` sizes keep
  FFmpeg's even crop). `Window` itself is never mutated so OS swapchain sizing, GUI layout and mouse input
  stay truthful; instead, `MemoryExportCameraMixin` redirects `Window.getWidth()`/`getHeight()` inside
  `Camera.update` and `Camera.createProjectionMatrixForCulling` so projection, near-plane math and frustum
  culling match the export aspect ratio without stretching, while `MemoryExportCaptureMixin` applies the
  locked export dimensions to `GameRenderer`'s `WindowRenderState` and synchronizes `GameRenderer.resize`
  across all three lines (including 26.1.2's `isResized` gate). Because vanilla's OpenGL and Vulkan swapchain
  blits copy 1:1 without scaling, `MemoryExportPreview` draws a centered letterboxed/pillarboxed preview quad
  into a reusable window-sized `MainTarget` via `RenderPipelines.GUI_TEXTURED`, and `MemoryExportPresentMixin`
  directs `GuiRenderer` and screen presentation to it so the progress bar stays unclipped on both OpenGL and
  native Vulkan. Resizing the real OS window mid-export resizes only the preview target while the locked
  export size continues uninterrupted. Render targets, camera/present overrides, preview buffers and frame
  limits restore on finish, cancel, failure, leaving the clip and shutdown. If the camera or present mixin
  fails to apply (ADR 0004), or the present mixin stands down for VulkanMod on 26.1.2 (VulkanMod presents
  frames itself, so there is no blit to redirect), custom resolutions are unavailable for the session and
  Window-size exports still work.
- **A steady clock** (`MemoryExportClockMixin`, on `DeltaTracker.Timer.advanceGameTime`): while exporting,
  the game clock moves exactly one video frame per rendered frame instead of by the wall clock. The body is
  vanilla's with the frame's length in place of the elapsed time, so ticks, interpolation, slow motion and
  timelapse speeds all follow the video's time. The game runs slower than real time while exporting, and the
  video still plays at full speed.
- **Capture** (`MemoryExportCaptureMixin`, on `GameRenderer.render` before the interface is drawn): 26.x
  builds the interface before it draws the world, so a HUD callback would read back the previous frame with
  its interface. The hook names `GuiRenderer.render` without its descriptor, which differs on each version.
  Frames are read back in bulk through pooled GPU staging buffers (`MemoryExportReadback`, per version) into
  pooled CPU frame buffers: raw bottom-up `rgb0` bytes stream directly to FFmpeg's standard input with
  `-vf vflip` (on one writer thread, in order), while PNG frames flip and encode as opaque RGB PNGs in
  parallel (`MemoryPngWriter`) on a bounded worker pool. The frame-rate cap, VSync and inactivity throttle
  are lifted for the duration of the export and restored when it finishes, cancels or fails. When the bounded
  in-flight window is full, the clock holds still until the writers catch up.
- **Start and end:** the clip pauses at the in point and waits for the world's chunks to be built (at most
  10 s) before the first frame and after each recording pause. Each scene starts with a fresh fractional
  tick. No video or audio is captured during the wait. At constant speed, the exporter omits
  extra frames spent waiting for a game tick at each boundary. Speed keys still follow the replay clock.
  The progress bar excludes gaps, and playback
  stops at the out point before applying later packets, even if the next tick would cross a cut. Esc
  cancels and removes the partial output. Losing the window's focus, which also asks the game to pause, does
  not. The interface, the camera path preview and the viewer's keys stay out of the video.
- **Game audio** (`MemoryExportAudio`, `core` `MemoryExportAudioPlan` / `MemoryWavWriter`,
  `MemoryExportAudioLibraryMixin`, `MemoryExportAudioEngineMixin`): captures only Minecraft's own OpenAL
  output. Recorded voices are mixed in from the clip; an export never opens a microphone or records other programs. When `memoryExportAudio` is on, the sound engine reloads onto an
  OpenAL Soft `ALC_SOFT_loopback` device (48 kHz, 16-bit signed stereo; speakers stay silent while exporting).
  Catch-up sounds from seeking to the in point are stopped before frame 0. First-play sound decodes settle
  synchronously during export so `channel.play()` queues before that frame renders, and each captured frame
  calls `alcRenderSamplesSOFT` on `SoundEngine`'s executor for `sampleRate / fps` samples (carrying any
  fractional remainder exactly), writing PCM chunks to a WAV file on the export writer thread. Once video
  encoding finishes, every format with sound runs a quick FFmpeg mux pass that copies the video, encodes the audio and
  replace the output file atomically, then remove the temporary WAV; PNG-frame exports keep `audio.wav` beside
  the frames. The real audio device is always restored on finish, cancel, failure, leaving the clip and
  shutdown. If `ALC_SOFT_loopback` or its hooks are unavailable, the export continues video-only with a toast.

### Voices

The owner first declined microphone recording (2026-12-10) and asked for it, with Simple Voice Chat, on 2026-12-23.
System audio stays declined. Both sources are off by default.

- **Format:** a `VOICE` record holds up to 100 ms of 48 kHz mono speech as IMA ADPCM, with its source, speaker, loudness and
  side (`core` `MemoryVoice`). That is about 24 KB per second of speech, and silence is not stored. Each record can be decoded
  alone, so seeking and trimming work as for packets. Older versions of Aurora skip the records.
- **Microphone** (`memoryMicrophone`, `MemoryMicrophone`): opened through OpenAL only while the setting is on and Memory is
  recording a session. A gate drops anything quieter than the chosen sensitivity. The HUD shows a microphone while it is
  open, and a crossed-out one while it should be but is not; it follows Recording Indicator. A missing device is tried again every five seconds.
- **Simple Voice Chat** (`memoryVoiceChat`, `compat.SimpleVoiceChatPlugin`): the mod's own API hands over what it plays.
  Aurora listens and never sends, mutes or changes sound. The players' volumes and positions are
  recorded as heard. It also records what the player sends over voice chat, unless Record Microphone already does. The API is All Rights
  Reserved: it is a compile-only dependency, nothing of it ships in Aurora, and only the `voicechat` entrypoint loads the class, so
  Aurora runs without the mod.
- **Playback and export:** `MemoryVoiceTracks` lays each speaker on the clip's clock. The viewer plays them in step with the
  picture (`MemoryVoicePlayer`); an export mixes the same samples. The Clip page has a volume from 0 to 200% for each source, kept with the clip.
- **Privacy:** voices stay in the clip on this computer. The Voice Chat setting reminds the player to tell others they are being recorded.

### Fair play

A free camera over the recent past is a view vanilla does not allow, so Memory is an information advantage
(ADR 0007) and ships off (`memoryEnabled`). This holds even though watching a clip means leaving the world:
a player can leave, look, and rejoin. It only reads what the server sent. It sends nothing, and it changes,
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

- **Overhead:** with factory defaults Memory is off, and each of its mixins checks one boolean, so the
  overhead budget is unchanged.
  - **Measured with Memory on** (26.3 singleplayer, render distance 16, 5 s diagnostics runs): between
    keyframes, Aurora's client-thread cost averaged 0.057–0.069 ms per frame. With Memory off it was
    0.051–0.076 ms.
  - **While a keyframe is built** (about 4.5 s every 30 s): the 5 s run containing it averaged 0.13 ms
    with a p95 of 0.66 ms at 120 fps, and 0.47 ms with a p95 of 0.77 ms at 30 fps. The first budget of
    1 ms per tick gave p95s of 1.14 and 1.25 ms, so it was halved.
  - **2026-12-10, 0.2 ms per tick** (26.3 singleplayer, render distance as configured, 14 diagnostics runs of 5 s
    each, before and after in separate boots): the windows holding a keyframe went from 0.35–0.36 ms mean and
    0.63–0.73 ms p95 to 0.09–0.25 ms mean and 0.33–0.48 ms p95; windows without one were unchanged (about
    0.05–0.10 ms mean). A keyframe now takes longer to build, so each tick also does at least the share of the
    remaining chunks that finishes it within 15 s, which only matters at very large render distances.
- **2026-12-10, resource-overhead pass** (26.3 singleplayer, render distance 12, 14 diagnostics runs of 5 s each + JFR + viewer/export checks, identical world fixture before and after):
    - **Recording CPU:** keyframe-window p95 dropped from 0.337–0.368 ms to 0.238–0.277 ms (mean 0.087–0.101 ms to 0.069–0.093 ms) by separating tick-0 entity/state capture from chunk streaming, pre-filtering loaded chunks into an unboxed `long[]` queue, and tightening per-tick chunk budget to 0.12 ms over 400 ticks (20 s); non-keyframe windows stayed ~0.057–0.074 ms mean.
    - **Allocations & GC:** total Memory-attributed JFR allocations fell 54.8% (616.70 MB → 278.60 MB; client thread 291.00 MB → 117.83 MB, −59.5%) via recycled segment buffers, zero-copy segment handoff, reusable `Deflater`, exact-size `inflateExact`, zero-alloc `MemoryRecords.Cursor`, pre-sized `readAll`, and cached `MemoryPathPreview` geometry; GC count dropped 86 → 74 and average post-GC heap dropped 388.6 MB → 331.4 MB.
    - **RAM & threads:** cross-keyframe `STATE` deduplication + level-4 segment compression cut rolling buffer RAM by 34.7% at 75 s (11.63 → 7.59 MB), 59.8% at 2 min (19.22 → 7.74 MB) and 80.6% at 5 min (41.98 → 8.16 MB). Lazy, idle-expiring pools reduced threads started with Memory off from 11 to 0.
    - **Viewer & clips:** caching static `MemoryViewerHud` and `MemoryTimelineWidget` rasters in `UiLayerCache` (retired on close) and memoizing text cut viewer HUD fills from 26 → 6/frame (−77%) and editor screen fills from 56 → 10/frame (−82%), with viewer CPU down 17–24%. Default-level ZIP compression in `MemoryClipFile.write` (format 1 unchanged) reduced 75 s clip size on disk by 15.7% (11.66 → 9.83 MB). Streaming `.recording` finalization keeps peak heap to one segment.
- **Size:** singleplayer at render distance 12 uses ~7.6–8.2 MB of deduplicated buffer RAM across 1–5 min and ~7.9 MB/min on disk (~9.8 MB for 75 s); render distance 15–16 stays proportionally smaller than before deduplication.
- **Version boundaries:** the recorder hooks are the same on 26.1.2, 26.2 and 26.3. Swing detection differs
  (26.3 replaced `swingTime` with a swing state), so it lives in each adapter's `MemoryNative`.
- **Recordings:** they cost what the buffer costs; writing one adds a forced write about every 5 s on the compressor thread. A playback that crosses a cut restarts there, which takes a few seconds behind the loading screen.
- **Viewer:** clips from another Minecraft version are refused. Starting or seeking back takes a few
  seconds behind a loading screen, because the viewer leaves the replay world and replays the configuration
  and a keyframe. The keyframe gaps listed above show as vanilla would after a fresh join. While a clip
  plays, other features see an ordinary offline world.
