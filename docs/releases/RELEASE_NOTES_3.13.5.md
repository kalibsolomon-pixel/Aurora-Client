# Aurora Client 3.13.5

## What's new

- **Memory & Pulsar review:** Open any fight or specific swing directly in Memory from Pulsar, filter History by replay coverage, start and resume recording faster, set exact sky times and playback speeds, and preview cuts or choose game audio and HUD options before exporting.
- **Waypoints & Maps:** Waypoint beams now fade cleanly into the sky with a brighter destination center and floor outline, off-screen arrows and climb/descend readouts, Shift-click navigation and **D**/**P** shortcuts on the World Map, and faster nearby terrain loading on both maps.
- **Crosshair & HUD polish:** Crosshair stays centered across shapes and reach states with matching side-by-side previews; open chat temporarily hides overlapping HUD widgets, Reach Display catches quick hits and fades cleanly, Effect Expiry wraps crowded alerts, and **Alt** in the HUD Editor lets you grab widgets behind buttons.
- **Chat, Privacy & Controls:** Streamer Mode immediately hides Info HUD coordinates and masks earlier chat lines; Chat Suite keeps search, drafts, and repeat counts separate and accurate; Zoom preserves your Minecraft mouse sensitivity; Full Bright keeps brightness edits; and Sprint & Sneak releases cleanly in both Hold and Toggle modes.
- **Menus, Profiles & Resource Packs:** Search settings by feature and option name together, see feature descriptions and session warnings on hover or keyboard focus, verify downloaded resource packs safely, keep copied profiles and unfinished edits intact across resizes, and read tooltips clearly even over translucent windows.

One JAR per Minecraft version: **26.1.2**, **26.2**, and **26.3**, built from the same
source commit. Install the one matching your Minecraft version with Fabric Loader
and Fabric API. Java 25 is required.

## Details

- **Memory recording, editing, and exports.** Starting and resuming recording is faster, and
  you can save the last 15, 30, or 60 seconds or start a clip from the last marker. Search
  clips with **Ctrl+F**, jump to exact timestamps with **Ctrl+G**, pick cameras directly, set
  exact playback speeds and sky times, preview cuts and export duration before rendering, and
  choose whether to include game audio and the interface. Trimming keeps marker names, damaged
  edits are backed up before recovery, and resizing the window preserves your search, selection,
  and timeline text.
- **Pulsar replay integration and analysis.** Open a fight or individual attack in Memory
  straight from Pulsar, filter History by replay coverage, preview linked recordings, and switch
  between overlapping clips. Pulsar now tracks missed attacks, shield blocks, and trends even
  without footage, preserves corrected results across restarts, keeps replays out of live stats,
  and respects Streamer Mode in reviews and automatic clip titles.
- **Waypoints, World Map, and Minimap.** In-world beams rise from the marked block and fade
  into the sky, with a brighter center and floor outline for your active destination. Compact
  labels stay clear of the crosshair and hotbar, arrows point toward off-screen waypoints, and
  destinations show how far to climb or descend. You can save waypoints without changing your
  destination or choose **Save & navigate**, sort by distance with your current dimension first,
  Shift-click markers on the World Map to toggle navigation, press **D** to center your
  destination or **P** to return to your player, and paste copied coordinates. The Minimap
  prioritizes your destination when pins overlap and loads nearby terrain first on both maps.
  Expired death waypoints stop navigation cleanly without affecting other routes, and waypoint
  edits survive window resizes.
- **Crosshair and HUD improvements.** Crosshair stays centered when switching shapes or aiming
  at targets in reach, with side-by-side normal and Reach Indicator previews at the same scale,
  light and dark Vanilla Blending previews, and even color where translucent arms meet. Open
  chat temporarily hides overlapping HUD widgets and selects the right line when copying near
  boundaries. Reach Display registers quick clicks and fades its readout and background
  together; Effect Expiry alerts match potion countdowns and wrap crowded lists into columns;
  failed HUD draws no longer shift later widgets; and the HUD Editor finishes quick drags at
  release and lets you hold **Alt** to reach widgets underneath buttons.
- **Chat Suite, Streamer Mode, Zoom, Full Bright, and Sprint & Sneak.** Turning on Streamer
  Mode immediately hides Info HUD coordinates (and hides the panel when empty) and masks names
  and server addresses in earlier chat lines, search, and copy. Chat Suite keeps search queries
  and message drafts separate across resizes and history recall, and keeps repeat counts accurate
  even after older lines scroll out. Zoom slows mouse input without modifying saved Minecraft
  sensitivity, Full Bright preserves vanilla brightness changes through saves and restarts, and
  Sprint & Sneak releases Aurora-held keys cleanly in both Hold and Toggle modes.
- **Menus, Settings, Profiles, Resource Packs, and Screenshots.** Search now matches feature
  and setting names together, opens at the best match, and restores your previous card list on
  **Escape**. Feature cards show descriptions and session warnings on mouse hover or keyboard
  focus, and tooltips use an opaque face so text stays readable at low Background Opacity.
  Pack Tweaks separates water/lava visibility and Resize Totem Particles into independent
  switches; vanilla Controls resets match Aurora's shipped shortcuts; copied profiles stay
  independent with edits preserved across resizes; Resource Packs verifies downloads, protects
  existing files, keeps Modrinth searches current, and preserves local folder position and
  focus; and the Screenshot gallery keeps searches, selection, and rename drafts intact.
