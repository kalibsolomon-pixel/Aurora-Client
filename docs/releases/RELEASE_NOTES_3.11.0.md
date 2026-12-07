# Aurora Client 3.11.0

One JAR per Minecraft version: **26.1.2**, **26.2**, and **26.3**, built from the same
source commit. Install the one matching your Minecraft version with Fabric Loader
and Fabric API. Java 25 is required.

## A smoother, glossier UI

- **Motion everywhere (PR #136, #139):** windows fade and scale in, tabs and Settings pages
  slide, toggles, sliders and segmented controls move on springs, lists rubber-band at their
  ends and collapsible sections animate open. Opening a feature now rises out of the card or
  row you clicked and tucks back into it on close, and switching grid ↔ list morphs every card
  into place. **Reduced Motion** (Settings → Appearance → Motion) turns it all into instant changes.
- **Ceramic glaze (PR #141):** raised surfaces gained a lit top edge; primary buttons, enabled
  feature cards and switch knobs get a full glossy glaze. It is baked into cached textures, so
  it costs nothing per frame.
- **Your accent at full strength (PR #142):** enabled feature icons now use exactly the accent
  you chose instead of a washed-out tint.
- **Drag to reorder (PR #145):** drag selected resource packs into a new order. The Multiplayer
  server list's drag was rebuilt the same way: the real row lifts onto a glazed card, the rows
  around it slide apart to open its spot, and it springs into place when you let go. Esc puts
  everything back.

## Resource packs

- **Roomier pack manager (PR #143):** columns grow with your screen, rows and icons are larger,
  the search spans both columns and the footer buttons line up beneath them. Selected packs
  wear the enabled-card glaze.
- **Modrinth browser from the pack screen only (PR #143):** the Resourcepack Browser card left
  the feature grid; open the browser with the **Modrinth** button in the pack manager.
- **Cleaner Modrinth browser layout (PR #126).**

## Finding and using settings

- **Ctrl+F** focuses search from either tab (PR #135).
- **Bind current server** in a profile's options adds the server you are on (PR #135).
- **Faster tooltips:** descriptions appear after half a second, and on keyboard focus; every
  setting now has one, and the feature header shows one line with the rest on hover (PR #135).
- **Settings reorganized into five pages** with a new General landing page (PR #128), and a
  more compact Crosshair page with paired rows (PR #129, #140).
- **Keyboard navigation** across every Aurora screen: arrows move through grids and lists,
  Enter activates, Escape backs out one level (PR #137).
- **Consistent empty, loading and error states** in every list (PR #134), and a sweep for text
  overflow at small window sizes (PR #138).

## Reliability

- **Config safety net (PR #132):** Aurora keeps a last-good copy of your settings and each
  profile and restores from it if a file is ever damaged, with a short notice.
- **Crash attribution (PR #133):** if an Aurora feature causes a crash, the next launch says
  which one and why, and turns it off until you turn it back on.
- **Full Bright** saves your own brightness while it is on, and no longer logs an error each
  time options are saved (PR #144).
- **Readable notices on the title screen (PR #146):** the crash notice and the settings-restored
  toast are now solid, so the menu no longer shows through their text.

## Features

- **Pulsar** now focuses on reach, aim and jump resets (PR #127).
- **Hit Color** keeps one flat flash with an adjustable flash length (PR #130).
- **Block Overlay** traces only real shape edges, fills right to the edge and keeps thick
  outlines visible at shallow angles (PR #124).

## Smaller and faster

- **28% smaller JARs (PR #125):** shared adapter code, variable fonts and a built-in WebP
  decoder replaced duplicated code and bundled libraries, with faster font, HUD and world
  rendering paths.

## Upgrading

Settings and profiles carry over. Fields removed in this release (the browser card's switch
and Hit Color's flash styles) are ignored quietly in older profiles.
