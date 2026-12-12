# Aurora Client 3.13.4

## What's new

- Aurora's menus and Pulsar have a cleaner look matching Aurora Launcher: softer bevels and a fainter highlight, a solid accent tile for the active sidebar icon, soft silver knobs, recessed panels for Pulsar's tables and charts, and visible button shades even on pure-black backgrounds.
- Descriptions, hints, row subtitles, and chart labels across Aurora menus and Pulsar are now a step smaller than main labels, giving screens more breathing room while scaling cleanly with your **Text Size** and **Menu Size**.
- Every slider across Aurora and Pulsar now snaps in clean, noticeable steps (such as 5% or 10% for percentages and 15° for item rotations), and **Blur Radius** now runs from Off to 10 px.
- Pulsar detects wins and losses much more reliably from kill feeds, duel results, deaths, and respawn teleports, and automatic recordings now save only decided wins and losses instead of Unknown or Interrupted entries.
- Polish across menus and editors: dependent settings grey out while their parent switch is off, **Done** is consistent across windows, Settings and Pulsar no longer open with half-cut rows or charts, and the Custom Crosshair and Indicator canvases are smaller and aligned neatly with the rest of the page.

One JAR per Minecraft version: **26.1.2**, **26.2**, and **26.3**, built from the same
source commit. Install the one matching your Minecraft version with Fabric Loader
and Fabric API. Java 25 is required.

## Details

- **Launcher-matched UI polish.** Buttons, tiles, and rows use softer bevelled edges with a
  fainter highlight, grooved section dividers, soft silver switch and slider knobs, slimmer
  scrollbars at rest, a solid accent tile for the active sidebar icon, and a raised neutral face
  for selected segmented options. With very dark or pure-black background colours, controls keep
  visible neutral shades instead of collapsing to black.
- **Smaller caption text.** Descriptions, hints, row subtitles, stat qualifiers, chart axes and
  legends, and status lines across Aurora menus, manager screens, Memory, and Pulsar now render
  one step smaller than body text and scale with **Text Size** (falling back to plain body text
  when the vanilla font is selected).
- **Disabled controls and layout polish.** Disabled switches, sliders, and text fields retain
  visible outlines, and dependent options in Block Overlay, Animations, Totem Pop, Waypoints,
  Better Hitreg, and solid-background HUD modules automatically grey out while their parent
  setting is off. **Done** is the accented primary button on every window. Settings pages and
  Pulsar rest cleanly on whole rows and charts, selected outlines render crisply at fractional
  **Menu Size** values, units appear inline with slider values, Media Controls use proper
  playback icons, truncated resource pack names and descriptions show in full on hover, HUD
  editor instructions stay off shown modules, world map hints wrap as whole phrases, and an empty
  Memory library hides its search and sort controls.
- **Pulsar alignment and controls.** Pulsar's pages align on one left text edge; its History
  table, stat cards, charts, and Overview status panel sit in recessed bevelled panels with thin
  row dividers; dropdowns use proper chevron arrows; and Pulsar's tabs, switches, sliders,
  buttons, and scrollbars match the rest of Aurora.
- **Slider intervals and Blur Radius.** Sliders across Settings, feature pages, and Pulsar snap
  to noticeable intervals without floating-point drift (for example 5% or 10% for percentage
  sliders and 15° for item rotations). Background **Blur Radius** now spans Off to 10 px, and
  saved configs above 10 px clamp smoothly into range.
- **Compact Crosshair canvases.** The Custom Crosshair and Indicator Custom Canvas editors are
  smaller and sit side-by-side with their size and clear/default controls, aligned with the rest
  of the Crosshair page (stacking cleanly on narrow viewports).
- **Pulsar win/loss detection and decided-fight filtering.** Pulsar reads generic kill feeds,
  duel result lines, titles/subtitles, spectator switches, opponent removals, and respawn
  teleports—including a 6-second post-fight window for late kill or winner messages—while
  ignoring player chat, third-party kills, and ender-pearl chases. Automatic recordings now save
  only decided wins and losses so History is not cluttered with Unknown or Interrupted fights
  (manual recordings still save regardless of outcome).
