# Native acceptance probe

This optional Fabric helper drives Aurora's existing screens and key-capture
paths inside a disposable dev client. It is excluded from production sources,
dependencies and JARs. It adds no renderer or feature behavior.

Build for the selected native classpath:

```sh
./gradlew parityProbeJar -Paurora.minecraft=26.2 -I tools/parity/runtime.init.gradle
```

Copy `build/minecraft-26.2/acceptance-tooling/parity-probe.jar` into a disposable
fixture's `mods/`. Create an absolute command directory with `DISPOSABLE.txt`.
Pass `-Daurora.parity.probe=<directory>` to the game JVM and select the fixture
with `-Paurora.runDir=<fixture>`. Never install this helper in the owner's live
instance or include it during overhead measurements.

Write one command to `command.txt`, then wait for matching `result.txt` ending
in `OK`. A `FAILED` result must be investigated; commands are consumed once.
Use native desktop screenshots to inspect the resulting screen.
`python tools/parity/command.py <control-directory> '<command>'` performs that
exchange atomically and refuses an unmarked fixture or a pending command.
`-Daurora.parity.earlySdf=true` makes the Minecraft constructor ask for Aurora's SDF text pipeline as it
returns, the lookup a first draw makes when a mod such as RRLS lets screens draw during the first reload;
it logs `early-sdf pipelineAvailable=…`. The Shader Loader's first apply cannot have run by then, so the
lookup must wait, not fail.

| Command | Action |
|---|---|
| `world` | Wait for a loaded world, then close the current screen |
| `binding-defaults` | Check every registered Aurora shortcut's vanilla reset key and Reset availability against its release default and live binding |
| `window-focused false` | Set the window's recorded focus (as its focus callback would) without moving real focus |
| `waypoints40` | Seed 40 rows in an empty disposable waypoint scope and open their manager |
| `waypoints-screen` | Open the waypoint manager without changing its rows |
| `shape-benchmark` | Measure 120 warm-up and 600 sampled manager extraction frames; write `shape-benchmark.json` |
| `shape-cases` | Open fixed shape, scissor and transform cases for visual comparison |
| `ui-open-benchmark label modules` / `ui-open-benchmark label text_fonts` | Arm before opening a fresh main/detail screen; write `label.json` after 120 warm-up and 600 sampled extraction frames |
| `ui-benchmark label [scroll]` | Sample the current main/detail screen; optional alternating wheel input every four frames |
| `ui-bounds label` | For one frame of the current main, feature detail, Profiles or Waypoints screen, write `label.json` with the native face/ink observations and arranged `layout` boxes (GUI px). A native control whose centre hits an arranged box also carries that box's `layoutId`. Compare face/ink with the baseline and use the IDs to match rows across scroll and filter changes. |
| `ui-cache-state label` | Snapshot observed layer-cache allocation/commit totals and tracked CPU image bytes |
| `ui-suppress` | Trigger the same 400 ms glass suppression as F2, without writing a screenshot |
| `ui-tooltip remember` / `unchanged` / `changed` / `absent` | Assert prepared-tooltip reuse, invalidation or release after hovering a described label |
| `fps-cap 120` | Set the disposable client's native FPS option and disable VSync |
| `brightness 0.25` / `brightness save` / `brightness disable` | Save options immediately after setting vanilla brightness, without a change, or just after disabling Full Bright |
| `expect-brightness 5.0` | Check live gamma, including any active Full Bright override |
| `assert-inactivity afk` | Assert that the fixture's prior inactivity option was restored |
| `settings` | Open Aurora settings |
| `screenshots` | Open the Screenshot Manager in the disposable game directory |
| `stable-settings` | Open the same screen with the singleplayer world paused |
| `blur` / `blur-radius 9` | Open the native blur harness / set the screen theme blur radius |
| `gui-scale 2` | Change GUI scale through the version's native resize entry point |
| `font-state` / `font-check` | Count deferred sets / compare metrics across all Aurora font IDs |
| `mipmap-check` | Compare every pixel at each cutout mip level with Fast mipmaps on and off, including nonzero alpha biases |
| `panorama-view remember/same/changed` | Remember the displayed Aurora panorama's GPU view, check it stays the same across a reload or changes after switching away and back |
| `info-privacy` | In a world with FPS, all four location rows and Hide Coordinates enabled, check that changing Streamer Mode and Hide Coordinates updates the cached rows within one tick |
| `font-first-use aurora:inter_medium_ui` | Time one actual font-width lookup |
| `font-specimen` | Render fallback, bold/italic, decorations and obfuscation samples |
| `sdf-compare [scale]` | Explicit-ID columns, Inter Medium bitmap vs SDF, with width deltas at 8/9/11 px and `HudTextPainter` FULL. Scales 0.5, 0.75, 1, 1.25, 1.5, 2, 3 (default 1). Enables SDF temporarily without saving; wait for glyphs to warm, and widen the viewport or lower GUI scale to fit all rows. |
| `hud-failure` | In a world with HUD visible, fail a scaled test module three times and recover on the fourth draw. Expect one intentional error and `HUD isolation attempts=4 following=4 leaks=0`. |
| `profile-switch-async NAME` | Request a runtime switch. Verify completion with `expect-config activeProfile NAME`. |
| `profile-switch NAME` | Switch to an existing disposable profile |
| `profile-packs file/A\|file/B` | Check the exact ordered Minecraft options list. Omit the argument for an empty list. |
| `memory-test-highlights` | Prepare the same hit scenes directly in the Export tab. |
| `memory-test-reel` | Watch the latest disposable recording with synthetic hits at 2 and 8 seconds. Use a clip longer than 10 seconds. |
| `hud-editor` | Open the universal HUD editor |
| `expect-chat-row <bottom offset> <text or none>` | Check the chat row under the pointer at x = 5 and the given GUI distance above the bottom. Also verify that the HUD overlap check agrees at that pixel. |
| `packs` | Open Aurora's folder-aware resource pack manager |
| `pack-feed` / `pack-reply <name\|empty\|error>` | Open a pack browser with simulated search, then answer the most recent uncached request with a sample pack, no results or an error. Wait for the 400 ms debounce after typing. |
| Install in `pack-feed` | Write a local sample ZIP to the disposable pack folder. Use `pack-reply Invalid` for an invalid archive or `pack-reply Conflict` for different contents under the same filename. |
| `factory` | Replace the disposable client's in-memory settings with field initializers (does not overlay the shipped defaults JSON) |
| `benchmark label` | Export an exploratory eight-second frame sample; not release overhead evidence |
| `grab label` | Read the main render target (the last finished frame) back into `label.png` in the control directory |
| `inventory` | Open the player's survival inventory screen |
| `zoom-key down|up|native` | Simulate an unmodified Zoom key or restore native input. Wait for the next tick before checking the turn. |
| `zoom-wheel 1` / `zoom-save` | Apply one wheel step or save the disposable client's options and log the live sensitivity. |
| `zoom-turn 0.5 4` | Verify the setting and the turn for ten horizontal mouse units at the expected sensitivity and magnification. Uses the selected mouse path in a disposable singleplayer world with camera smoothing off. |
| `flat-faces-mode 1` | With `perfGuiFlatFaces` on, GUI atlas drawings write only the quads GUI Flat Faces leaves out (`1`), no item quads (`2`) or as shipped (`0`): `1` and `2` must give identical pixels |
| `option glintSpeed 0.5` | Set one vanilla option in memory by its `Options` method name; not saved |
| `count 8 label` | Log work counters over a window: listener updates, text effects, atlas draws and CPU time (`us per draw`, `ms/s`), quads offered inside atlas drawings and those GUI Flat Faces left out, sprite steps |
| `resize 854 480` | Set the native window size |
| `settings-page Appearance` | Open a named settings page in the split inspector |
| `detail animations` | Open the split inspector on a feature by ID |
| `settings-reveal gradient_dither` | Open the Settings tab scrolled to that entry, as its search result does |
| `search <text>` | Focus and fill the native search field |
| `mouse-down x y` / `mouse-drag x y` / `mouse-up x y` | One left press, drag step or release at GUI px through the open screen, with the pointer parked there (a card drag spans several commands) |
| `escape` | Send Escape through the active screen's key handler |
| `theme-set field json` | Set one theme field in memory and reload the theme (e.g. `theme-set backgroundOpacity 0.5`) |
| `config field json` | Set one `AuroraConfig` field in memory from a JSON value (e.g. `config keystrokesKeyStyle "KEYCAP"`) |
| `create-world` | Open vanilla's fresh Create World screen (for lines with no matching fixture world) |
| `press Create New World` | Press the open screen's button with exactly that label |
| `server time set noon` | Run a server command in the disposable world |
| `effect-state` | Log the player's remaining effect ticks and the seconds shown by Effect Expiry Alert |
| `expect-config hitboxEnabled true` | Fail unless the live config field equals the JSON value |
| `expect-screen FeatureDetailScreen` | Fail unless the open screen has that simple class name (`none` for no screen) |
| `look -90 30` | Close any screen and point the player's view (yaw, pitch in degrees) |
| `occlusion-counts` | Write cumulative skipped entities, skipped block entities and active occlusion frames to `occlusion-counts.txt` |
| `occlusion-scene` | Write loaded entity, leashed, glowing and custom-named counts to `occlusion-scene.txt` |
| `occlusion-image <name>` | Capture the main render target into `<name>.png` in the probe directory |
| `perspective back` | Set the camera to `first`, `back` (third person) or `front` |
| `detail-reveal First-Person Eating` | Scroll the open feature page to the setting with that label, expanding its section |
| `remote-use minecraft:golden_apple lost` | Place another player ahead who swaps to the item and uses it at once. `lost` applies the use flag before the held item, as servers before 26.3 send them; `kept` applies the item first |
| `expect-remote-use 15 400` | Check the use time renderers read for that player, in ticks. Without `RemoteItemUseMixin` a `lost` use stays under 1 |
| `toggle-gui` | Press the F1 mapping once: hides (or shows again) the HUD and hand, for world-only captures |
| `slot 3` | Select a hotbar slot (0-8) |
| `key-press attack` | Queue one press of the attack (or `use`) key, as a mouse click does |
| `hold forward on` | Hold a vanilla key mapping down (`forward left back right jump attack use sneak sprint`, `on`/`off`); on a Toggle-mode mapping `on` is one press |
| `probe-key 14` | Supply one held SDL scancode to Aurora in the disposable client. Use 0 for none or `native` to restore physical input. |
| `movement-mode sneak toggle` | Set vanilla sprint or sneak to `hold` or `toggle` |
| `movement-state 8` | Log the sprint and sneak mappings for the next eight ticks |
| `expect-down sprint on` | Fail unless the sprint or sneak mapping is down (`on`) or up (`off`); in Toggle mode, whether sprint is toggled on |
| `open-world New World` | Join a saved singleplayer world by its folder name, as the world list's Play button does |
| `type <text>` | Send each code point through the active screen's character handler |
| `key z ctrl shift` | Send one key (`z y a d f g s left right up down pageup pagedown home end backspace enter`, optional `ctrl`/`shift`) through the screen's key handler. Arrows select keyboard input mode for focus tooltips. |
| `field-state` | Log the focused text field's value, caret and selected text |
| `expect-field <caret> ["value","selection"]` | Check the focused text field without logging its contents. For example, after selecting the last letter in a chat search and resizing, use `expect-field 3 ["pack","k"]`. |
| `capture` | Capture F7 through a real KeybindSetting and save |
| `bindings` | Assert config/vanilla sync and the native C reset default |
| `persisted` | Assert the F7 capture survived restart |
| `keycaps` | Assert the native extra-key label is F7 and show it in the HUD |
| `expect-reach 1.50` / `expect-reach none` | Check Reach Display's local distance within 0.01 blocks or require an empty display |
| `pulsar-target` | Summon a still husk 1.8 blocks east of the player |
| `hitreg-state none` / `hitreg-state held` | Log Better Hitreg's static fight target and fail unless it is cleared (`none`) or set (`held`) |
| `pulsar-reach 400 [creative]` | Switch to survival (or creative), then for N ticks sprint at the husk clicking the real attack key; logs `[parity-probe] pulsar-reach PASS/FAIL` comparing recorded reach with the vanilla pick (Reach Display) and the old interpolated formula |
| `pulsar-delete` | Select the second-newest recording in History and press its Delete button (opens the real confirmation; Escape cancels) |
| `pulsar-reach-stats [creative]` | After `pulsar-end`, assert the newest recording's hit reach statistics never exceed 3.0 (creative: hold no reach samples) |
| `menu` | Disconnect to Aurora's title screen |
| `chat-churn` | Clear disposable chat and add 260 local lines. Check for 100 retained messages, a repeat count of three and clean copy text. Enable Chat Suite and compact duplicates, set the window to at least 3 and the history limit to 100, and disable per-server history first. |
| `chat-open` | Open the chat screen over recent lines (add lines with `server tellraw @a ...`) |
| `expect-chat <text>` | Check that the latest visible line and its Chat Suite copy text both contain the supplied text. Use `@self` for the local username. |
| `multiplayer` | Open vanilla's server list |
| `profile-hotkey <name> <key>` | Create the profile if missing and bind its hotkey (stored SDL/KeyCombo int) |
| `profile-options <name>` | Open `ProfileOptionsScreen` for that profile |
| `controls` | Open vanilla's `KeyBindsScreen` and log Aurora/profile extra conflict detection |
| `hud-drag 20 30 60 70 [alt]` | In the HUD Editor, press and release at two GUI coordinates in one tick, without an intervening draw |
| `hud-bounds keystrokes [x y [scale]]` | Log the module rectangle and optionally check its top left and scale |
| `vhud-layout <id> <anchor> <ox> <oy> <scale> [enabled]` | Position/scale/hide a HUD module in memory |
| `vhud-toast` | Push a sample `SystemToast` onto the client's `ToastManager` |
| `inventory` / `hover-slot 0` | Open the survival inventory / park the GUI pointer on an inventory slot, showing its tooltip |
| `memory-clip [seconds]` | Save a Memory clip of the last N seconds (default: Clip Length), as the Save Clip key does; logs `Memory saved a … clip` |
| `memory-watch` | Leave the current world and play the newest saved Memory clip (no confirmation) |
| `memory-control pause\|faster\|slower\|camera\|target\|keyframe\|time\|weather\|nametags\|players\|controls\|leave\|watch-latest\|in\|out\|save-range\|clear-range\|marker\|next-marker\|previous-marker\|export-cancel\|ffmpeg-accept\|ffmpeg-remove\|ffmpeg-state\|ffmpeg-screen\|shake\|night-vision\|guides\|overlays\|player-list\|speed-key\|time-key\|clear-keys\|zoom-in\|zoom-out\|roll-left\|roll-right\|lens-reset\|undo\|redo\|next-key\|previous-key` / `memory-control seek <s>` / `memory-control export [mp4\|webm\|gif\|png] [30\|60] [window\|720p\|1080p\|1440p\|4k\|vertical]` / `memory-control timeline-zoom <factor>` / `memory-control timeline-pan <s>` / `memory-control timeline-drag <camera\|fov\|speed\|time\|shake\|marker\|in\|out\|scrub\|pan> <fromS> <toS>` / `memory-control timeline-remove <camera\|fov\|speed\|time\|shake\|marker> <s>` / `memory-control timeline-hover <kind> <s>`/ `memory-control timeline-menu <kind> <s>` / `memory-control key <camera\|fov\|speed\|time\|shake> [value]` / `memory-control layer <name>` / `memory-control queue-add` / `memory-control queue-start` / `memory-control fold <true\|false>` / `memory-control controls [Camera\|Visuals\|Clip\|Projects\|Export]` | Drive the Memory viewer as its keys, buttons and interactive editor timeline do; `watch-latest` is the settings button, which asks first inside a world; `export` is the Export tab's button, `export-cancel` is Esc during an export, `ffmpeg-accept` accepts the open FFmpeg consent screen, `ffmpeg-remove` deletes Aurora's managed FFmpeg and `ffmpeg-state` logs discovery/download/encoder state; other export choices are config fields (`config memoryExportBlur 4`); `timeline-*` drive the open `MemoryViewerScreen`'s timeline widget through its real mouse/zoom handlers |
| `memory-state` | Log the viewer's position, duration, keyframes, speed, camera mode, entity count and the recorded player's and camera's blocks |
| `memory-record` / `memory-pause` / `memory-marker` | Start or stop a Memory recording, pause or resume it, add a marker, as their keys do |
| `memory-voice <microphone\|chat\|both> <seconds>` / `memory-voice-screen` | Feed made-up speech to Memory as the microphone and Simple Voice Chat would, opening no device / open the Voice Recording window |
| `memory-library` / `memory-panel` / `pause-menu` | Open Memory's library, its pause-menu panel, or the vanilla pause menu (which carries the Memory icon) |
| `native-escape` | Press and release Esc through the keyboard handler's own entry point, as the window's key callback calls it (no OS input) |
| `background-reload` | With `config resourcepackBackgroundReload true` and RRLS absent, check the overlay stays clear and repeated requests share one queued reload. Wait for `background-reload finished both reloads`. |
| `reload-resources` | Start the reload F3+T starts (`Minecraft.reloadResourcePacks()`); logs `reload-resources finished` once every listener has applied |
| `stop` | Shut down normally |

For an Aurora-absent/installed/candidate FPS comparison, `fpsObserverJar` builds
a separate `fps-observer.jar` with **no Aurora dependency**. Install only that
observer in marked disposable fixtures with otherwise identical mod sets. It
waits 20 seconds in-world, then samples `Minecraft.getFps()` once a second for
20 seconds and writes `fps-observer.json` before closing normally. VSync is off,
the frame limit is Unlimited and the inactivity policy is MINIMIZED. This is a
short FPS observation, not frame-time, input-latency or release-overhead proof.
Do not install both observer JARs together. Neither belongs in an overhead boot.

`tools/performance/blur_phase_compare.py` drives the actual blur pipeline with
a four-device-pixel stripe pattern at fixed phases. `patternscale` and `phase`
are harness-only state tokens. A radius-9 test should remain constant within
two 8-bit intensity levels. Supply a body ROI matching the window and GUI scale;
the default ROI is for 1280x960 at scale 3, and scale 2 uses
`--box 440,500,840,610`.

Check both layouts at small and large sizes, at factory and live background
opacity, plus details, focused search, and menu settings without a world. Repeat
on OpenGL and native Vulkan (VulkanMod on 26.1.2). Run `capture`, then `bindings`
on a later tick; restart the same fixture and run `persisted` and `bindings`.
This verifies native handlers and persistence; it does not synthesize OS keys
or replace a physical-input/accessibility audit.

## Chat search across a resize

In a disposable world with an empty chat draft, run these commands one at a time.
Check that the last letter stays selected, replacing it updates the search,
and returning to the message leaves the draft intact.

```text
config chatEnabled true
config chatSearchEnabled true
resize 854 480
chat-open
type unsent
key f ctrl
type pack
key left shift
resize 1280 900
expect-field 3 ["pack","k"]
type t
expect-field 4 ["pact",""]
key up
escape
expect-field 6 ["unsent",""]
key a ctrl
key backspace
escape
```

To check the other direction, start a disposable client with `/help` as its last
entry in `command_history.txt`. With Chat Suite enabled, run `chat-open`, `key up`,
`type q` and `expect-field 6 ["/helpq",""]`. Clear the draft before closing chat.

## Screen/cache measurements

The UI benchmark separates first extraction, warm-up and steady extraction,
and reports frame intervals separately. It observes `UiLayerCache` allocation
boundaries and commits through optional probe-only mixins; production Aurora
has no measurement callbacks. Upload payload is image width × height × 4,
including shared material templates. It is not GPU traffic measured by a
driver. Tracked backing bytes cover currently observed CPU images, not VRAM,
Java heap, every font cache or a process-wide memory total. Weak owner keys
avoid retaining closed screens. Totals accumulate for the probe session;
`cacheDuringRun` subtracts the counters captured at arm time.

Elapsed extraction includes scheduling stalls and excludes deferred GUI draws
and GPU work. The first extraction includes other first-use work such as fonts
and icons. Use repeated runs with matching framebuffer, scale, theme, world,
font and backend; do not infer an FPS gain from a smaller upload. A scrolling
sample must actually overflow: `text_fonts` at 854×480, GUI scale 2, does.
Wheel direction alternates every 120 frames, so time-based smoothing may
produce different commit counts. Compare payload per rebuild as well as totals.

Labels must be unique and contain only letters, digits, underscores or hyphens;
existing JSON files are never overwritten. Command acknowledgement means the
sample was armed; wait for its JSON or the completion log before changing
screens. The inactivity policy is temporarily `MINIMIZED` and restored on
completion, cancellation, screen replacement or `stop`. Other sampling modes
should be run sequentially. Record `-Daurora.ui.revision=<source>` and
`-Daurora.ui.backend=OPENGL` (or `VULKAN`) on the game JVM. These are provenance
labels; verify the selected backend in the actual launch log.

Native Unlimited currently takes precedence over Aurora's GUI FPS cap. The
report records the native option and tracker limit; Aurora's own frame pacing
can reduce the rate further. Inspect frame intervals, rather than assuming the
configured GUI cap applied. `fps-cap` changes only the disposable fixture's
options. This opt-in screen benchmark supplements the separate gameplay
[overhead gate](../../docs/OVERHEAD_BUDGET.md); never install the probe in a
release-overhead run.

The shape benchmark measures elapsed time inside the manager's extraction method
and `RenderUtil` fill and experimental shader quad submissions. It also measures
the interval between successive extractions, including frame pacing and waits.
Extraction time can include waits; it is not a CPU-only timer. Neither measure
isolates GPU time, and cold cache creation is outside the samples. Compare runs with the same
window, GUI scale, theme, backend, world and mod set; record these independently.
While sampling, the probe temporarily switches the inactivity FPS option to
`MINIMIZED` to prevent Minecraft's AFK cap from changing the comparison. It
restores the prior option on completion, cancellation or screen change.
The `waypoints40` command requires an empty waypoint scope and a second marker,
`SHAPE-BENCHMARK-DISPOSABLE.txt`, in the actual game directory. Create a fresh
disposable configuration for each new seed; the command refuses existing rows.
Pass `-Daurora.shapes.cpu=true` to the game JVM to compare the CPU path with
the default live shader path. Caches retain CPU capture coverage.

To check compile-failure fallback, run `python tools/parity/shape_failure_pack.py
26.3 <game-dir>` against a marked disposable game directory, enable the
generated `file/AuroraShapeFailure` resource pack, and pass
`-Daurora.shapes.expectFallback=true` to the game JVM. Remove any old
`shape-cases-rendered.txt` from the probe command directory, send `shape-cases`
and wait for the new marker. The probe asserts that the wide shape used CPU
fills instead of a shader quad. Check the log for the single Aurora fallback
warning; the deliberately invalid shader produces expected compiler errors.
The fallback lasts until the client restarts.
