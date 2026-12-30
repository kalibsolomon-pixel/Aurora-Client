# Aurora Client architecture

The dependency direction is version adapter -> core -> ports. Ports have no library
dependencies. Core has no Minecraft, Fabric, LWJGL, Mixin or Log4j on its compile
classpath. See [ADR 0003](adr/0003-core-ports-adapter-layering.md).

| Location | Responsibility |
|---|---|
| `ports/src/main/java` | `DrawSurface`, `TextMetrics`, `ClockPort`, `InputPort`, `WorldPort` |
| `core/src/main/java` | Config/profile persistence and migration; feature/fair-play catalog; theme/layout/shape coverage; health and diagnostics policies; frame pacing; movement cadence; key edges; world identity |
| `adapters/shared/src/client` | Common Minecraft-facing feature registration, screens, settings, widgets and stable hooks; shared defaults, fonts and textures |
| `adapters/modern/src/client` | Bindings shared by all 26.x versions |
| `adapters/legacy/src/client` | Common bindings for 1.21.11 through 26.3 |
| `adapters/legacy/src/pre26.2`, `adapters/legacy/src/modern` | Bindings shared by 1.21.11 and 26.1.2, and by 26.1.2 through 26.3, respectively. Each version selects its roots in `gradle/minecraft-versions.json`. |
| `adapters/minecraft-1.21.11`, `minecraft-26.1`, `minecraft-26.2`, `minecraft-26.3`, `minecraft-26.4` (also 26.4.1) | Version-owned rendering, mixins, input and Fabric bindings; native manifests and shaders |
| `src/test/java` | Behavior and source-contract tests across all three layers |
| `adapters/minecraft-*/src/test/java` | Native shader and narration fixtures used by the common test suite |

The root Gradle project builds the adapter selected by `-Paurora.minecraft=<version>`
(default `minecraft_version` in `gradle.properties`) and
packages core and ports classes into one runtime JAR. Players install only that
JAR and its declared Fabric dependencies. Each Minecraft version has its own
artifact. [ADR 0008](adr/0008-full-feature-parity-across-supported-versions.md)
requires every supported line to build from this same source tree. Pins and
adapter names live in `gradle/minecraft-versions.json`; outputs are isolated in
`build/minecraft-<version>/`. `python tools/parity.py` builds/tests every line
sequentially, reusing compiled core/ports outputs. Native classpaths never mix.
No source preprocessor or universal runtime JAR is involved.

Gradle uses the same task names for every adapter. Each of the client and test
compilers records its last Minecraft version in `build/active-adapter/`. On a
version switch it rebuilds the selected class directory so retired classes from
an earlier checkout cannot enter a JAR or JUnit discovery. A client-only build
leaves the test compiler's record alone. Repeated builds on one line retain
incremental compilation. The client resources step also checks the selected
output's font directory against the shared and version-specific sources. It
removes retired font providers and typefaces before copying the current set.

Shared Minecraft-facing code is still adapter code, compiled against each native
classpath. It cannot move into the Minecraft-free core. Duplicate paths between
shared and selected sources/resources fail the build; there is no override order.

## Native bindings

`NativePorts.install()` runs first in the client initializer. It binds the native
SDL clock on 26.3+ or GLFW clock on older lines, key polling and current-world identity. The clock must use
the same epoch as vanilla's frame deadlines and must not change during play.
Input and world queries run on the client thread. No Minecraft object crosses
these interfaces or is retained by core.

Zoom scales the sensitivity read for mouse turns in both vanilla and Decoupled
Input. Neither path writes the reduced value into Minecraft's options. Each turn
uses the live setting divided by the target magnification, including wheel steps.
Release resets the wheel multiplier and restores normal mouse movement immediately
while the field of view eases back over the configured duration.

`NativeUi` owns screen access/transition and main-target lookup, whose locations
changed between Minecraft lines. `NativeKeyboard` translates host key values at
the controls/rebinding seam. Config and profiles store the same SDL scancode
identifiers on every line; the existing per-config/per-profile migrator upgrades
older GLFW data. Older hosts translate back only for native polling and vanilla
controls. UI input comparisons use that host's `InputConstants`.

`KeybindCatalog` pairs each Aurora Controls entry with its config field. The
migrator reads the field names from that list. Registration reads each field
from the active profile for its current binding and from `AuroraConfig.defaults()`
for the key restored by vanilla Reset. This includes the release overlay.

A binding may carry Ctrl, Shift and Alt (`core/util/KeyCombo`): the key in the
low 16 bits and the modifiers in bits 16–18 of the same int, so plain keys saved
before combos need no migration. One resolver decides every press — Aurora's
polled keys (`AuroraKey`), Minecraft's dispatch (`KeyMappingComboMixin` filters
`KeyMapping.click`/`set` to the winners) and profile hotkeys: the most specific
binding on a key whose modifiers are all held wins. Each tick the registry
counts every live binding and stores only those with modifiers, since plain
keys can never outrank another binding. A single pass combines the modifiers
of all matching combos. Every losing match contributes only bits that a more
specific winner already uses. Minecraft's mappings keep their plain key in
options.txt; their modifiers ride on the mapping (`KeyComboHolder`) and persist in
`AuroraConfig.vanillaKeyModifiers`; profiles' controls strings append `|<mods>`.
With no combos anywhere the mixins return before changing anything.

A modifier that some live combo uses waits (`KeyCombo.Deferral`, 2026-11-22): its
own bindings do nothing on press, so reaching for Ctrl + Right never sprints on
Ctrl. Let go with no combo, it taps (one press, held down through one tick, and
one click); held past 200 ms with no combo, hold bindings get it as a normal held
key, while one-shot and toggle bindings still fire only from the tap. The combo
mixin feeds the key events and ends each tick from `AuroraKeybinds.tick`; if the
mixin did not fully apply, nothing waits. `KeyMapping.matches(KeyEvent)`, which
screens and Minecraft's own shortcuts use, also requires the binding to win.

While the chat screen is open, draggable HUD modules skip drawing if their scaled
bounds overlap the visible chat rows. The same row geometry drives Chat Suite
copy clicks. Closing chat or filtering out the overlapping rows restores those
modules without changing their saved positions. Background chat and Chat Peek
leave the HUD in place.

HUD modules place themselves through `HudModule.screenX/screenY` and the editor
moves them through `moveTo`. A module can grow along an axis
(`core/hud/HudGrowth`): its anchor places a nominal-size reference box and the
real box keeps the edge facing the screen centre (Armor HUD, away from the
centre) or the screen border (Potion HUD, toward the centre).

The HUD Editor draws the module previews once, after applying the current drag.
Each `HudEditorFrame` stores the painted bounds in HUD font metrics. Live readings
continue to update, but the frame keeps its size under the pointer and during a
drag. Leaving the frame resumes measurement. The visible X takes priority over
bodies, which take priority over neighbouring grab margins.
Resizing projects movement onto the original diagonal and keeps the opposite
corner fixed until the screen edge intervenes. The editor applies the release
coordinates even if no drag frame was drawn. Holding Alt
hides the editor buttons, instructions and disable badges so a module behind
them can be moved or resized. These controls also hide during a drag.

`RenderUtil` owns native transforms and fill accounting. It sends physical-pixel
rectangles to core's `ShapeRasterizer` through `DrawSurface`. Both live GUI and
static-layer-cache destinations use the same coverage math. Live rounded
rectangles, outlines, squircles and circles instead go to each adapter's
`NativeShapeRenderer`, which draws one quad through an `aurora:pipeline/ui_shape`
GUI pipeline (ADR 0006). Layer captures, triangles and out-of-range cases stay on
the CPU path, as does the whole session if the shader fails to compile;
`-Daurora.shapes.cpu=true` forces it. Text layout measures through `TextMetrics`
using the active native font.

## World overlay geometry

Custom Hitboxes and Block Overlay submit camera-relative vertices through
`WorldGeometryBuffers`. The shared `OverlayVertices` writer reserves a batch
for each box, eye rectangle, line segment, cached block outline or set of exterior
fill faces. It uses only an exact Minecraft `BufferBuilder` with the expected format, stride
and topology. Wrapped consumers, unavailable builder fields, big-endian hosts
and installations with Ephemera keep the existing rendering paths.

Line vertices are stored twice except for the final pending endpoint, which
Minecraft duplicates when the next vertex starts or the mesh closes. Keep
`OverlayVerticesTest` passing on every supported line when updating Minecraft.
It compares the emitted mesh with ordinary consumer calls, including mixed
writes and buffer growth. Fill submission finishes before requesting the
outline buffer because switching render types can close the previous builder.
See the [submission benchmark](reports/2026-12-19-overlay-submission.md) for
the measured CPU costs and how to repeat the test.

## Screen layout

The shared adapter retains a core `ScreenLayout` for each migrated scroll band
and, where needed, a second one for stationary chrome. Hosts measure with the
active font and supply row heights, grid constraints, and a clip band. The
model retains boxes by logical ID, indexes the current paint and row focus
order, and answers clipped visibility, hit testing, scroll range and reveal.
Scrolling is a translation at query time, not a layout invalidation. Resizes,
changes in measurement, and changes to visible row order rebuild arrangement.
Native widgets, narration, and rendering still run through Minecraft (ADR 0006).

| Bounds | Owner and consumers |
|---|---|
| Overview cards in list/grid view | `AuroraScreen` arranges the search result order into cells; glass, content, hover, click and semantic card bounds read those cells. |
| Category, Profiles, list/grid, search and Settings page chrome | `AuroraScreen` arranges a fixed band, including the active font's fitted page labels. The EditBox and semantic controls receive its boxes. |
| Settings headers and inline rows | `AuroraScreen` arranges measured rows and the row-aligned viewport. Paint, click, scroll and reveal read it; header actions derive their subrects from the header row. |
| Feature detail rows and pinned Item Scale header | `FeatureDetailScreen` arranges visible measured rows and fits the clip to the window; it arranges the pinned header separately. The settings use these origins in both paint passes and pointer dispatch. |
| Profiles and Waypoints | `ManagerListScreen` arranges leading cells and row cells; subclasses anchor action, name and editor bounds to the cells. The scissor keeps its decorative horizontal bleed outside the interactive band. |
| Focus, tooltips and floating popups inside a row | The adapter's setting/component still owns its local subrects and overlay placement. `FocusReveal` uses the layout's scroll range and viewport with the semantic control's fitted subrect. Tooltips use the component's translated anchor. |
| `ui-bounds` probe | Reads arranged content and fixed boxes from `LayoutScreen`; native face/ink observations remain in the same schema, with a layout ID when matched to a box. |

Manager rename editors resolve their row by layout ID, so reordering cannot
move an open editor to another profile or waypoint.

Pulsar, title screen, resource pack browser, HUD editor and unrelated standalone
screens keep their existing geometry paths.

## Feature and failure contracts

HUD modules restore their pose transforms in `finally` so a failed draw cannot move later
widgets. The HUD and feature managers continue with the next callback and retry on the next
frame or tick. They log the first failure immediately and group repeated exceptions of the
same type from the same callback for ten seconds. The next report includes the skipped count.

`FeatureCatalog` is the single feature/mixin/fair-play inventory. Each adapter's
`aurora.mixins.json` selects its applicable bindings from that inventory; the
health audit counts those hooks rather than treating another line's hooks as
missing. Unknown or duplicate manifest bindings fail validation. Adapter hooks
read current config fields; health enforcement holds broken features off for the
session without overwriting saved values. Mixins remain fail-soft and accessors
are guarded. See [FAIR_PLAY](FAIR_PLAY.md) and [ADR 0004](adr/0004-fail-soft-mixins-and-single-feature-registry.md).

`FeatureManager` dispatches only the handlers that implement `Feature.onTick`. Registration
order is stable for a tick. Rendering and input helpers called directly from mixins or HUD
modules need no tick registration. Their settings and health still come from `FeatureCatalog`
and `FeatureRegistry`.

A binding can also depend on other mods (ADR 0009). `yieldsTo` names mods that
own the same area, and `requires` names the mod a patch targets. `AuroraMixinPlugin`
does not apply the mixin when a yielded-to mod is loaded or the required mod is
missing, and records it in `MixinHealth.standDowns()`. A stood-down mixin is not a
failure: its gates are not held off, its feature reports no issue, and the startup
log and diagnostics report say "applied or stood down" and list the reasons.

Full Bright tracks the latest vanilla slider value separately from the gamma it applies.
The options save hook uses that value until the tick that actually restores brightness,
including saves between switching the feature off and the next tick.

Persistence uses ordered atomic writes. A routine config save records a revision
and the active profile name alongside the settings. A full profile save advances
the same revision. At startup, a newer config for that same profile restores the
saved settings while retaining profile metadata, vanilla bindings and pack order.
A newer or equal profile wins, as do legacy profiles when no checkpoint exists.
Switching binds the incoming name and revision before any controls or pack
callback can save. A pointer-only save after a switch or rename keeps that
revision. Renaming the active profile stages the live settings under its new
name. Aurora reserves the old name and retains its file and backup until both
the replacement and the new config pointer are on disk. A superseding config
save must also finish before cleanup. If the source changes during staging, Aurora
writes the updated replacement before rebinding the name. A failed pointer save
restores the original name, assignments and history. Shutdown finishes pending
stages before flushing backup and deletion work.
During recovery Aurora migrates legacy keys before copying current
settings so that shared controls cannot mark old key codes as converted.

Routine saves copy mutable configuration data, including Waypoints, HUD layouts,
Pulsar settings and theme values, before leaving the client thread.
`ConfigSnapshot` captures session-held preferences at that point. Controls and
pack selection are sampled on the client too. A paired save uses one snapshot
and revision for both files. The active profile keeps its creation time, icon,
hotkey and server rules in the metadata cache refreshed on load and edits.
The two ordered writers encode only snapshots that survive queue replacement.
An immediate profile read may finish a pending encoding first. Encoding failures
leave the existing file intact.

Runtime profile requests from cards, shortcuts and server events prepare the
incoming file on a single reader. It resolves pending writes, checks recovery
files, migrates settings and decodes a detached config. The client discards stale
results after newer requests or changes to the source or destination profile.
Only then does it snapshot the outgoing profile, install the new settings,
update controls and packs, and notify listeners. Selecting the active card
commits inline editors and cancels a pending switch. If a manual switch is
pending at disconnect, its success takes priority. On failure Aurora resumes
the deferred return to the pre-server profile. Listed unreadable files follow the same recovery
path as at startup. A pending deletion or missing file never triggers a corrupt
backup. Startup still loads synchronously.

The same reader orders local history operations. Activations and committed edits
can add a checkpoint of the fields, controls and packs. Consecutive identical
versions of a profile share a checkpoint. A separate atomic writer retains
up to eight per profile and 32 total in `profiles/.history/revisions.json`.
These can contain private data such as waypoints. Deleting a profile removes
its history. Restoring creates a new inactive profile without a server
assignment or profile hotkey. Portable sharing never includes the archive.
The preview compares effective settings on the reader and counts game
controls and ordered packs when the profile owns them. The adapter checks
installed pack replacements and keyboard mappings on the client. Activation
checks the profile identity, saved contents and ownership switches again.
Changing either profile, the owned bindings or the pack order requires a
fresh preview.

Theme drags preview through the live setters and commit on release. Crosshair
and Memory slider definitions supply labels, ranges, steps and bindings for
the settings UI, including reset from the shipped defaults. Shared profile
imports validate these same ranges and steps before creating a copy.
`ProfileSettings` declares the two global ownership switches.

Profiles reset absent scoped fields to
defaults and run migrations independently. A profile's embedded display name
is used only when it maps to its own filename. External copies and renames
otherwise use the filename stem, including when recovering a last-good snapshot.
The Profiles grid reuses immutable name and server-binding snapshots and
refreshes filtered results when either changes.

A profile also stores its icon, hotkey
and the game's own key bindings; the core reads and applies those through the
`ControlsBridge` the adapter installs after boot (`VanillaControlsBridge`), so
starting the game never rewrites vanilla bindings. The global
`profilesOwnControls` switch decides whether switching applies key bindings at
all. Profile icons come from the bundled Material Symbols font: `IconCatalog`
(core) names every glyph and `MaterialIconRenderer` keeps an LRU of rasters
whose evictions are freed at the next frame start.

The core owns profile serialization and the portable sharing format. Imports overlay typed fields
on a fresh local snapshot and reserve a new name. Streamer Mode, logo sharing,
recording across servers, the recording indicator and whether exports include
audio or the HUD remain local to the recipient. Appearance and Gameplay keep a feature's colours
with its switches. Custom crosshair canvases require both dimensions and all
pixels. The overlay applies only after validation succeeds.
Only the adapter touches the clipboard. A separate
pack bridge captures the ordered selection in Minecraft options. It coalesces profile switches during
reloads and waits for recovery and pack archiving before applying the latest request.
The pack updater records old and new pack IDs in the backup directory before it
archives a verified ZIP. If an ID is missing, the bridge follows its replacement
history to the first installed version. That also handles inactive profiles and
restored snapshots without rewriting them during an update.

Crosshair canvases are validated against their own dimensions on import. For
shares exceeding the 131072-character clipboard budget, Aurora represents pixels
as strings of zeros and ones. Both representations decode to ordinary boolean
arrays. Reset and profile application give mutable settings independent copies.

HUD layouts use the ordinary module ID for shared positions and a GUI width and height prefix
for size-specific positions. The HUD manager selects a layout on viewport changes. The core
keeps bounded gesture history and calculates equal gap positions from measured spans.

Gameplay tests keep ten runs in the local configuration directory. The core handles comparison,
slow-frame windows and advice. The adapter supplies JVM and game counters and owns the reversible
Minecraft option change. The optional graph uses a fixed ring of frame intervals.

Memory computes highlight scenes from temporary replay markers. The editor merges the gaps
between selected scenes with recording pauses. Preview and export use the same time bounds and
skip intervals. The original recording and the saved range handles stay intact.

Every search field matches through the core `search/SearchMatcher` (normalized
words, prefix and substring hits, bounded Damerau-Levenshtein typos within the
owner's tolerance). Words allowing one edit compare the remaining suffix
directly after a mismatch, including a possible adjacent swap. Longer words
allowing more edits use the bounded distance table. `search/SearchIndex`
ranks a feature's name, each setting paired with that name, and the
description. Each setting hit links to one row. During initial resource
loading the client thread prepares the shared feature and settings rows.
The first nonempty Features search builds a single index shared across
menu openings. A new card order or a replacement settings page (such as
late Ephemera settings) invalidates it. The index memoizes the last query
and tolerance. Controls, selection and search text belong to the open menu,
which clears links and captions when the query clears. Feature
and icon searches check the last input before splitting it into words. A
different spelling with the same normalized text and tolerance also reuses
the results. The icon index stores one field per name and stays unloaded
until the first nonempty normalized search.

Text options resolve in `AuroraFontRenderer`: family, weight and italic pick the
provider (`<family>_<weight>[_italic][_ui]`, built by `tools/build_fonts.py`),
underline and italic flags ride on the style, and the letter case is mapped per
codepoint in the same helpers the font mixin uses for drawing and measuring, so
measured width always equals drawn width. HUD text draws through
`hud/HudTextPainter` for the shadow option. Aurora's TrueType providers are
rasterized at the screen's pixel size (oversample = GUI scale,
`TrueTypeProviderDefinitionMixin`), because Minecraft samples font atlases
with nearest filtering; `AuroraFontQuality` re-loads only those providers and
swaps them into their font sets at the next frame boundary when the GUI scale
changes. Every timed callback contributes to
the unchanged [overhead budget](OVERHEAD_BUDGET.md).

Chat Suite tracks the repeat count and original copy text for each accepted
`GuiMessage` by object identity. Minecraft's history and wrapped lines keep the
message alive. The metadata map uses weak keys so evicting old messages lets
their metadata expire without resetting counts on messages still in view.

## Working on the code

Use `python tools/parity.py` for all supported lines, or
`./gradlew test build -Paurora.minecraft=26.2` for one. Source-contract tests use `SourceTree`, and Python
tools use `tools/source_tree.py`; neither should assume the old `src/client`
location. `AURORA_MINECRAFT` selects a line for Python source checks. Shared
behavior belongs in `adapters/shared`; genuinely native differences belong in
each version adapter. New policy belongs in
core when it can be expressed without native objects. Add a port only when a
real caller needs it, and test behavior through that interface.

The earlier UI investigations and acceptance history are preserved in
[the architecture archive](history/ARCHITECTURE-before-adapters-2026-11-11.md).

## Profile safety

Tools → Profiles previews clipboard changes before creating a separate copy. Chat Suite activation, per-server history, media controls, local music and Now Playing activation stay local. Imported scalar controls are checked against UI ranges. An empty or unrecognized profile is treated as unreadable. On launch, changed prior backups enter bounded local profile history, where Restore creates an inactive copy.

The incoming server's indexed Memory preference gates configuration capture. Auto-Record and chat history wait for the current connection's profile to finish loading. A failed switch suppresses both. Diagnostics records a pending trial before changing vanilla options. On the next launch it restores the original value only if the option still matches the trial.

## Profile index and Memory storage

Profile names come from the metadata index plus unreadable names retained for recovery. Opening the manager reconciles external files in the background. Local writes invalidate any in-flight scan. New names are also checked against pending and on-disk profiles.

Recording finalization hands the segment stream to the storage worker after the compression queue barrier. Thumbnail callbacks return to the compressor. A separate start check keeps recording available while a previous file finishes. The optional machine-wide budget and 256 MiB free-space threshold gate new operations only. In-flight captures can exceed the budget and are never purged. Deleted clips and sidecars stay in timestamped folders under memories/.trash until restored or removed by the player.

The recording handoff detaches thumbnail delivery before moving the file, then binds any late image to the finished clip. On exit Aurora waits up to four seconds for pending segment, file and thumbnail work. Storage checks stop walking as soon as the budget is reached. The budget also covers trimmed copies. A reset of the Memory feature preserves the device budget.

## Editing and measurement

Feature edits detach a settings snapshot for the ordered history worker. The worker serializes profile fields and suppresses unchanged revisions. Combined copies use the reviewed values, checking profile identity, ownership and the live baseline before saving. Restores and combined copies inherit no server assignments or profile hotkeys.

The opt-in tick measurement uses the existing timed dispatcher. It only reads per-handler clocks during a bounded sample. It ranks totals once at the end and caches the label for Diagnostics.

### Recovery checks

Settings files containing only unknown keys, null values or format markers enter recovery before migrations run. A removed enum choice uses its field default while other settings remain usable. Validation avoids constructing a default configuration. For healthy profiles, the history worker reads and compares the prior backup. An ordered write reserves its place immediately, so later saves and deletions still win. Each active configuration receives its own mutable defaults. Profile reads validate known settings through the migrated decoder on a separate copy before promoting a launch backup. Malformed settings follow the same fallback as damaged JSON. Screenshot Manager closes the original detail view on a successful crop or redaction and selects the new file only after a matching scan completes. Both editors stay locked during saving. Memory masks generated opponent names in trash, refreshes the list after restore conflicts and stops active encoding passes when the disk reserve is reached.

### Startup and background work

Profile startup collects paths and pending writes together. One validated primary supplies metadata and the launch snapshot. Matching backups stay untouched. The active profile is applied separately, and history serialization runs on its own ordered worker. Screenshot Manager admits six thumbnail requests and reserves a seventh slot for the preview. A request holds its slot through upload or disposal. Detail changes invalidate pending decodes. Preview and clipboard work each have a separate worker.

With a Memory budget, a worker builds a file-size index and reconciles filesystem notifications on subsequent checks. Temporary names that have already disappeared cost no rescan. The watcher closes after 30 seconds or at shutdown. Lost events and directory changes trigger a rebuild. Unsupported watches fall back to a walk. Check Storage always measures directly. Free space is queried on every preflight. Pack updates use two hash lookups per group of up to 50 distinct ZIP hashes, matching the primary file, project and publication time before staging releases.
