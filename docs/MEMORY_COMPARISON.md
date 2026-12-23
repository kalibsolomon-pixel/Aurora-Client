# Memory compared with Lunar Rewind, Replay Mod and Flashback

How Aurora's Memory ([ADR 0012](adr/0012-memory-clean-room-packet-recorder.md)) lines up with the three tools the owner asked it to match (2026-12-10). The other columns come from each tool's public documentation and feature pages only; Memory is a clean-room engine with no code from any of them. "✓" means the tool has it, "–" means it does not, "partial" is explained in the notes. Written against the PR stack #153–#168 (2026-12-10) and updated for the new editor, export window and voices (2026-12-23).

## Recording

| | Lunar Rewind | Replay Mod | Flashback | Memory |
|---|---|---|---|---|
| Save the last minutes after the fact | ✓ Shadow Rewind, 30 s–10 min | – | – | ✓ Save Clip key, 30 s–10 min, RAM-capped buffer |
| Full recording, start/stop key | ✓ | ✓ | ✓ | ✓ |
| Pause recording, markers | ✓ | ✓ markers | ✓ markers | ✓ both, keys |
| Start automatically on join | ✓ | ✓ | ✓ | ✓ |
| Keep recording across server switches | ✓ | – | – | ✓ numbered parts |
| Crash backup | ✓ | – | – | ✓ recovered at launch |
| Recording indicator, pause-menu controls | ✓ | ✓ | ✓ | ✓ |
| Microphone recording | ✓ | – | – | ✓ opt-in, own track, sensitivity |
| Voice chat recording | not published | – | ✓ Simple Voice Chat | ✓ opt-in, Simple Voice Chat, with positions |
| System audio recording | ✓ | – | – | – declined by the owner |
| Recording cost | not published | not published | not published | measured: keyframe windows 0.24–0.28 ms p95, otherwise ~0.06–0.07 ms mean per frame (26.3, RD 12); ~8 MB deduplicated buffer RAM over 5 min |

## Library

| | Lunar Rewind | Replay Mod | Flashback | Memory |
|---|---|---|---|---|
| List of recordings, watch, rename, delete | ✓ | ✓ | ✓ | ✓ |
| Thumbnails | ✓ | ✓ | ✓ | ✓ world-only, 256 px |
| Details (date, length, size, server) | ✓ | ✓ | ✓ | ✓ plus markers; server hidden in Streamer Mode |
| Search and sort | partial | ✓ | ✓ | ✓ name search; newest, oldest, longest, largest |

## Viewer and editor

| | Lunar Rewind | Replay Mod | Flashback | Memory |
|---|---|---|---|---|
| Timeline, seek, play/pause | ✓ | ✓ | ✓ | ✓ undimmed dock with a row per track, and a side panel; frame stepping |
| Speed range | ✓ | ✓ | ✓ | ✓ 0.25×–16× |
| Free camera | ✓ Flight mode | ✓ | ✓ | ✓ |
| First-person / follow / orbit a player | ✓ | ✓ spectate | ✓ track entity | ✓ Their View, Follow, Orbit; any entity |
| Player list (watch, hide) | – | ✓ | ✓ | ✓ |
| Camera keyframes with interpolation | ✓ | ✓ | ✓ | ✓ Smooth, Linear, Spline, Hold (cut), drawn in the world with a camera at each key |
| FOV and roll per keyframe | ✓ zoom | ✓ | ✓ | ✓ in the camera key, plus a separate FOV track |
| Camera shake | ✓ effect | – | ✓ | ✓ deterministic, same in exports, with keys |
| Speed / timelapse keyframes | – | ✓ time keyframes | ✓ | ✓ eased speed keys |
| Time-of-day keyframes | ✓ via Time Changer | – | ✓ | ✓ time keys with a 24-hour preview |
| Time, weather, night vision overrides | ✓ | partial | ✓ | ✓ |
| Hide nametags, players, single entities | ✓ | ✓ | ✓ | ✓ |
| Hide blocks, entities, particles, sky, fog, parts of the interface | not published | not published | ✓ | ✓ |
| Trim (in/out) and save a range | ✓ split | ✓ editor | ✓ | ✓ |
| Undo / redo | ✓ | – | partial (FlashbackNH) | ✓ up to 50 steps, with autosave and file conflict recovery |
| Composition guides | – | – | ✓ | ✓ thirds, centre, export frame |
| Clean footage (no debug overlays) | ✓ | ✓ | ✓ | ✓ Aurora overlays off unless asked |
| Zoomable timeline with draggable keyframes | ✓ | ✓ | ✓ | ✓ wheel zoom to ~5 s, pan with overview strip, box select, group drag, copy and paste, right-click menus, mutable tracks, markers and in/out handles (50 ms tick + playhead snap, undoable) |
| Text, images, chroma key, multi-track compositing | ✓ | ✓ chroma | – | – declined by the owner |
| Keyframing resource packs and other mods | ✓ | – | – | – |
| Render HUD elements (scoreboard, boss bar) into the video | ✓ | – | – | ✓ Include Interface: chat, scoreboard, boss bars, titles (Window resolution) |

## Export

Memory estimates output length and frame count using the selected range, recording pauses and the speed curve. A tilde marks estimates for speed keys because playback advances in whole game ticks. The speed you choose for the next key only affects the export once you place that key.

| | Lunar Rewind | Replay Mod | Flashback | Memory |
|---|---|---|---|---|
| Video formats | ✓ MP4, WebM | ✓ MP4, WebM | ✓ | ✓ MP4, MKV, MOV, WebM |
| Video codecs, choice of encoder | not published | ✓ through FFmpeg | ✓ | ✓ H.264, H.265, AV1, VP9, VP8, ProRes; processor or graphics card |
| Quality or bitrate | not published | ✓ | ✓ | ✓ both |
| PNG frames | – | ✓ | ✓ | ✓ |
| GIF | – | – | ✓ | ✓ 20 fps, 640 px, global palette |
| Game audio in the video | ✓ | – | ✓ | ✓ loopback capture, exact sync; AAC, Opus, FLAC, PCM |
| Separate audio tracks | not published | – | not published | ✓ mix, game, microphone, voice chat |
| Export queue | not published | ✓ | ✓ | ✓ up to 20 per clip |
| Motion blur, supersampling | not published | ✓ supersampling | ✓ supersampling | ✓ both |
| Resolution presets, vertical | ✓ | ✓ | ✓ | ✓ window, 720p–4K, 1080×1920, custom |
| Frame rate | ✓ | ✓ | ✓ | ✓ 24–120, or custom up to 240 |
| Smooth output whatever the frame rate | ✓ | ✓ | ✓ | ✓ one video frame per rendered frame |
| Export speed | not published | not published | not published | 26.3, 854×480: MP4 ~469 frames/s, PNG ~511 frames/s |
| Encoder setup | ✓ bundled | – needs FFmpeg | ✓ bundled | ✓ one-click consented LGPL FFmpeg download (Windows/Linux), smarter search (managed, PATH, Homebrew/WinGet/Chocolatey); macOS prompts `brew install ffmpeg`; PNG needs nothing |
| EXR, depth, 360°/cubemap | – | ✓ 360/ODS | ✓ | – |

## Verdict

For what the owner scoped (recording, the library, the viewer and its cinematic camera, the editor timeline, visuals and video export), Memory matches or exceeds each tool feature for feature, with measured costs and exports checked by `ffprobe`. The honest gaps:

- **Declined by the owner:** system-audio recording; text, image and chroma compositing.
- **Not built:**
  - keyframing resource packs and other mods (Lunar);
  - EXR, depth and 360° output.

These are the candidates for later work.
