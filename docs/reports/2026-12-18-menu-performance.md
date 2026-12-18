# Menu consistency and performance review

## Scope

Checked the split inspector, search results, HUD Editor and manager navigation on Minecraft
26.3 with OpenGL, a Radeon RX 9070 XT and Java 25. Used a disposable singleplayer save
and the parity probe. The owner's game directory was left unchanged.

The review found three layout problems. Long target names lost their FPS value with
Largest text, the label fitting cache could reuse the width of a different sidebar row,
and Screenshots and the standalone list managers opened at the old compact size.
The goal now has its own row. The fitting cache is keyed by row and the manager frame
uses the same size limits as Settings. Status rows use equal left and right insets and
can stack a long value on its own baseline. Pickers and edit dialogs remain compact.

## Interaction checks

- At 854 by 480 with Largest text and 100% opacity, the Competitive label and its
  240 FPS goal fit on separate rows. Also checked Default text at 82% opacity, and
  the manager frames at small and larger sizes up to 1100 by 800.
- In a focused test world capped at 120 FPS, Measure recorded 119 FPS on average
  and a 105 FPS 1% low. Competitive identified the cap and suggested raising it.
  Switching to a custom 75 FPS goal showed it was sustained and recommended keeping
  the limit. The test used the probe's focus flag. This covers the cap case only.
- Search opened Benchmark 32 from 40 waypoints and Escape restored the query.
  The Screenshot Manager opened directly from its name. Reviewed the populated
  Waypoint Manager and empty Screenshots and Memories screens.
- Dragging Keystrokes near the center of a 480 by 320 GUI showed both guides and
  placed its 93 by 118 rectangle at (193, 101). Turning snapping off preserved a
  subsequent two-pixel move on both axes with guides still enabled.
- Verified the Quick strike selection in Animations. Automated tests cover timing,
  endpoints, monotonicity and the disabled path for the two new curves.

## Measurements

The following are single before and after samples during development. Each used a 960 by
640 framebuffer, GUI scale 2, 82% opacity, a 120 FPS limit and 120 warmup frames followed
by 600 recorded frames. The baseline was the merge of PR #308. The UI benchmark measures
screen extraction on the CPU. Deferred rendering and GPU work happen later.

| Screen | Extraction p95 in ms | Extraction p99 in ms | Frame interval p95 in ms |
| --- | --- | --- | --- |
| Animations | 0.285 to 0.207 | 0.510 to 0.312 | 9.444 to 9.434 |
| Performance | 0.363 to 0.393 | 0.557 to 0.557 | 10.138 to 10.000 |

Performance gained two rows during this pass. Its p95 extraction time increased slightly.
Neither screen recorded any new layer-cache images or upload bytes in the sample window.
The worst individual frame interval on Animations rose from 10.96 to 13.33 ms. These
runs do not establish a general FPS improvement.

Two 18-second Java Flight Recorder profiles of the Performance page contained 30 and
14 allocation samples respectively for the native SDF glyph instance, out of 764 and
765 total allocation samples. Sampling counts are directional. They do not measure
bytes saved. Each font provider now retains at most 512 immutable glyph draws, with
exact matching of the baked glyph, position, style, colors and offsets. Hover and click
events bypass storage. The cache holds no new textures and dies with the provider.

## Gameplay overhead

A separate 26.3 OpenGL boot used factory Aurora settings with no parity probe installed,
a 960 by 640 window, 120 FPS limit, render distance 6 and simulation distance 5.
The client applied all 187 mixins. After two warmups, all four measured runs passed
`tools/overhead_check.py`. Mean Aurora CPU cost ranged from 0.064 to 0.072 ms per frame
and p95 ranged from 0.116 to 0.161 ms. This checks the gameplay budget on one machine.
