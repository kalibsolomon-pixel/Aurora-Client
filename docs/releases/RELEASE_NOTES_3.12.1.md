# Aurora Client 3.12.1

## What's new

- Opening and closing a feature's settings is faster and no longer stutters at the start or end: the window grows smoothly out of its card and settles without a jump.
- Toggle sprint now stays on when you switch servers, rejoin a world, respawn, change dimension or restart the game, for both Minecraft's Sprint: Toggle and Aurora's Sprint & Sneak.
- The Aurora menu's sidebar is now a compact icon bar (hover an icon for its name), giving features and settings more room. The selected icon is a raised button; the others stay flat until you hover them.
- The custom crosshair editor's Clear, Apply and Default buttons now match the other buttons in settings.
- Fixed short stutters while Block Overlay draws the block outline on Minecraft 26.3 and 26.2.

One JAR per Minecraft version: **26.1.2**, **26.2**, and **26.3**, built from the same
source commit. Install the one matching your Minecraft version with Fabric Loader
and Fabric API. Java 25 is required.

## Details

- **Block Overlay stutter.** On Minecraft 26.3 and 26.2, whenever the graphics card ran a frame
  behind, drawing the block outline made the game wait for it, which showed up as bursts of
  20-40 ms frames that could last several seconds. Aurora now cycles three sets of
  buffers for world overlays (block outline, hitboxes, waypoints), so it never has to wait.
- **Feature settings transition.** The main screen no longer shows through the settings
  window while it opens and then vanishes in the last frame (or pops back in on the first
  frame of a close). The two windows now draw as layers, so the opening window covers the
  screen behind it exactly as it does once open; leaving the card it starts as a solid plate
  and clears to glass. The opening curve no longer covers almost half its travel in the first
  frame and then crawls; both directions are about 25% quicker (200 ms open, 170 ms close).
  Window animations count drawn frames, so a slow frame delays the motion instead of skipping
  part of it.
- **Toggle sprint.** Minecraft keeps Sprint: Toggle only while the game runs and clears it on
  respawn; with immediate respawn (common on PvP servers) nothing restored it. Aurora now
  remembers the toggle while you are alive in a world and turns it back on for each new world,
  server, respawn and game session. Aurora's own Sprint & Sneak toggle is remembered too, and
  turning it off now actually stops sprinting.
- **Sidebar.** Features, Settings and Profiles are icons at every window size, each named in a
  tooltip on hover; the full-size window's content column grows from 338 to 396 px, with four
  wider feature cards per row. Very narrow windows still show the tabs as text above the
  content. A focused item shows the same thin accent outline as the list/grid buttons.
