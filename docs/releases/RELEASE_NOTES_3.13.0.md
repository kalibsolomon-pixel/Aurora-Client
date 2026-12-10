# Aurora Client 3.13.0

## What's new

- New feature, **Memory**: Aurora can keep the last few minutes of play, so a Save Clip key saves what just happened. It can also record whole sessions, and every clip goes into a library with thumbnails, search and sorting. Memory is off until you turn it on.
- Rewatch any clip with a free camera, follow or orbit any player, change the speed, time of day and weather, and build cinematic camera paths on a zoomable timeline with draggable keyframes, markers and undo.
- Export clips as MP4, WebM, GIF or PNG frames, with game audio, a choice of resolutions (including vertical) and optionally the interface. Aurora can download FFmpeg for you in one click when an export needs it.
- Better Hitreg now does nothing at all while it is switched off, and fewer small stutters from Item Physics and playtime saving.
- Behind-the-scenes fixes and cleanup.

One JAR per Minecraft version: **26.1.2**, **26.2**, and **26.3**, built from the same
source commit. Install the one matching your Minecraft version with Fabric Loader
and Fabric API. Java 25 is required.

## Details

- **Memory: recording.** Memory records the game's own incoming data, not video, so it is light
  enough to run all the time: on Minecraft 26.3 it costs about 0.06–0.07 ms per frame, and its
  rolling buffer stays around 8 MB over five minutes. Clip length (30 s to 10 min) and a RAM cap
  are in its settings. Full recordings have a start/stop key, pause, markers, an on-screen
  indicator, optional start on join, numbered parts across server switches and crash recovery
  at the next launch. Memory sends nothing to servers.
- **Memory: fair play.** Clips can be watched at any time, including while still connected, and
  the free camera shows things vanilla does not. Memory is therefore classed as an information
  advantage and ships off; turn it on only where that is allowed.
- **Memory: viewer and editor.** A compact timeline with play, pause, frame stepping and
  0.25×–16× speed; free camera, first-person, follow and orbit views of any entity; a player list
  to watch or hide players; time, weather and night-vision overrides; hidden nametags, players or
  single entities; and composition guides. The editor timeline zooms to about 5 s, pans with an
  overview strip, and has lanes of draggable camera, speed and time keys, markers and in/out
  handles. Camera keys interpolate (Smooth, Linear, Spline) with zoom, roll and optional shake.
  In/out ranges save as new clips. Edits keep 50 steps of undo and redo.
- **Memory: export.** MP4 (H.264) and WebM (VP9) through FFmpeg, GIF (20 fps, 640 px, global
  palette) and PNG frames. Game audio is captured in sync. Resolution presets go from the window
  size to 4K, plus vertical. Include Interface keeps chat, scoreboards, boss bars and titles.
  Exports run several times faster than real time and restore your frame-rate settings
  afterwards. When FFmpeg is missing, Aurora offers to download an LGPL build from BtbN's GitHub
  releases, checks its SHA-256 and keeps it in `aurora/ffmpeg` in your game folder; it never
  downloads without your consent, and the copy can be removed from Memory's settings. On macOS it
  points to `brew install ffmpeg` instead.
- **Memory: compared with other replay tools.** `docs/MEMORY_COMPARISON.md` lists Memory feature
  by feature against Lunar Client's Rewind, Replay Mod and Flashback. Memory is Aurora's own
  engine, written from scratch; it contains no code from any of them.
- **Better Hitreg.** While switched off, its hooks return immediately (sound packets no longer
  allocate and string-match when the feature is off), and it releases its last target when you
  change worlds or arenas instead of holding on to the old world.
- **Playtime and Item Physics.** Playtime is still counted all the time, but the once-a-minute
  save now runs only while the Playtime row is shown and is skipped when another config save
  already went out that minute. Item Physics keeps its per-frame data on the item's render state
  instead of a synchronized map, removing a lock and a map insert per dropped item per frame.
- **Click counter.** CPS tracking is a fixed 256-entry ring, so it stays bounded even when no CPS
  readout is shown.
