# Aurora Client 3.12.0

One JAR per Minecraft version: **26.1.2**, **26.2**, and **26.3**, built from the same
source commit. Install the one matching your Minecraft version with Fabric Loader
and Fabric API. Java 25 is required.

## New features

- **Cross-version keybind portability check:** saved Aurora bindings and profile hotkeys
  that use SDL-only scancodes without a GLFW equivalent on Minecraft 26.1.2 / 26.2 are now
  flagged in **Settings → General → Aurora Keys** and in Diagnostics, while keeping the
  saved binding intact and skipping unsupported native polls on GLFW hosts. Keep separate
  vanilla `options.txt` files per installation when moving between GLFW and SDL lines.
- **Local diagnostics run diff:** retains the last five completed local diagnostics runs
  (stored outside `aurora.json`) and adds **Copy Diagnostics Diff** under **Settings →
  Tools → Support**, summarizing mixin/feature health transitions, CPU mean/p95 frame
  times, and UI fill deltas against the previous run.
- **Non-destructive screenshot redaction:** **Screenshot Manager** adds a **Redact** mode
  supporting multiple opaque masks (drag to place, arrow keys to nudge, Shift+arrows to
  resize, Delete/Backspace to remove) and exports a uniquely named sibling PNG in the
  background while leaving the original screenshot untouched.

## Bug fixes & optimizations

- **Profiles & HUD:** switched profile renames in **Profiles** and **Profile Options** to
  asynchronous durable completion on the client thread; migrated legacy inactive profiles'
  effect-expiry exclusion lists on apply while preserving explicitly empty inclusion lists;
  normalized null collections on profile apply; restored registered HUD module defaults
  for modules omitted by sparse profiles; and cached profile card icon metadata.
- **Screenshots & crosshair editor:** tagged async screenshot decodes with a screen
  generation to avoid stranding native image buffers on close; guarded crop/scan results
  against stale selections; prevented grid focus from stealing Enter/Space from toolbar
  buttons; added a terminal **"Preview unavailable"** state for unreadable images; limited
  grid iteration to visible rows; and guarded crosshair benchmark resizes with a request
  token.
- **Rendering & maps:** eliminated linear icon record scans in `PackIconCache` and reduced
  `WorldMapClient` ring-capture enumeration from $O(r^3)$ to $O(r^2)$ perimeter walks.
