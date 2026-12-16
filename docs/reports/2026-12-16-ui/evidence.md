# Evidence and test plan · Aurora UI

[Gallery](README.md) · [Screen review](screen-review.md) · [Design proposal](design-proposal.md)

## Scope and limits

Reviewed on 16 December 2026 against `87e20297` on master. Also considered the separate picker, fade and hover changes at `00ee3f94`. This report stands independently of those changes. It does not request another picker sizing fix or restoring hover tips.

The inventory came from the [catalog](../../../core/src/main/java/com/aurora/client/feature/FeatureCatalog.java#L229), [registry](../../../adapters/shared/src/client/java/com/aurora/client/screen/FeatureRegistry.java), [settings pages](../../../adapters/shared/src/client/java/com/aurora/client/screen/SettingsPages.java#L70), concrete screen classes, HUD and vanilla integrations, and the offline report. Cross-check against [Fair play](../../FAIR_PLAY.md) for the distinction between feature and individual-setting defaults. The older [settings tree](../../SETTINGS_TREE.md) is useful for routes, but some entries have since changed. For example, the current title omits Mods when Mod Menu is absent.

I inspected existing captures at several sizes, checked the current input and rendering paths and sampled colors from one PNG. I did not boot a fresh game, observe players, run a screen reader, benchmark a prototype or exercise every mod combination. Older images inform layout history. They cannot establish a current regression. The review excludes development probes, unmodified Minecraft screens and third-party UIs beyond Aurora's entry points. The ten generated images are proposals. Their numbers, example settings, world detail and pixel geometry are illustrative.

## Findings tied to implementation

Paths below refer to the reviewed revision. Screen names link to the relevant code. “Observed” means visible in a capture, “source” identifies a behavior in code and “risk” needs reproduction.

| Reference | Evidence | First change to test |
|---|---|---|
| [AuroraTitleScreen.java:108](../../../adapters/shared/src/client/java/com/aurora/client/screen/AuroraTitleScreen.java#L108), [TitleScreenMixin.java:68](../../../adapters/shared/src/client/java/com/aurora/client/mixin/TitleScreenMixin.java#L68) | Source. The two title paths use different prominence for Aurora. The custom screen has conditional account and mod integrations. | Name both settings destinations and verify the compact account path. |
| [AuroraScreen.java:1962](../../../adapters/shared/src/client/java/com/aurora/client/screen/AuroraScreen.java#L1962), [pointer routing:2860](../../../adapters/shared/src/client/java/com/aurora/client/screen/AuroraScreen.java#L2860), [keyboard:3066](../../../adapters/shared/src/client/java/com/aurora/client/screen/AuroraScreen.java#L3066) | Source. The settings chevron fades in. A matched subtitle and the surrounding body can invoke different actions. Shift + Enter already opens detail. | Give the whole matched result one destination. Isolate the switch. |
| [UiDensity.java:19](../../../core/src/main/java/com/aurora/client/ui/util/UiDensity.java#L19), [AuroraScreen.java:1072](../../../adapters/shared/src/client/java/com/aurora/client/screen/AuroraScreen.java#L1072) | Observed. At 480 × 360, the wordmark, three destinations and five pages sit above a viewport showing just Menu Size and Text Size. | Compare that view with a single page selector and the same text size. |
| [KeybindSetting.java:405](../../../adapters/shared/src/client/java/com/aurora/client/screen/setting/KeybindSetting.java#L405), [ProfileManagerScreen.java:917](../../../adapters/shared/src/client/java/com/aurora/client/screen/ProfileManagerScreen.java#L917), [ProfileOptionsScreen.java:359](../../../adapters/shared/src/client/java/com/aurora/client/screen/ProfileOptionsScreen.java#L359) | Source. Escape and Backspace clear a captured binding. | Give cancellation and clearing separate actions and update hints at every entry. |
| [ColorSetting.java:406](../../../adapters/shared/src/client/java/com/aurora/client/screen/setting/ColorSetting.java#L406), [ColorPickerScreen.java:168](../../../adapters/shared/src/client/java/com/aurora/client/screen/ColorPickerScreen.java#L168) | Source. Inline value selection is pointer-driven. The standalone picker accepts hex. | Allow precise keyboard entry in the inline editor. Retain validation and alpha semantics. |
| [CrosshairPreviewSetting.java:17](../../../adapters/shared/src/client/java/com/aurora/client/screen/setting/CrosshairPreviewSetting.java#L17), [PixelCanvasSetting.java:998](../../../adapters/shared/src/client/java/com/aurora/client/screen/setting/PixelCanvasSetting.java#L998) | Source. The preview uses 36-unit wells. The custom editor handles dimension fields separately from painting. | Preview real terrain at equal scale and add a keyboard paint cursor. |
| [HudEditorScreen.java:447](../../../adapters/shared/src/client/java/com/aurora/client/screen/HudEditorScreen.java#L447), [pointer gestures:603](../../../adapters/shared/src/client/java/com/aurora/client/screen/HudEditorScreen.java#L603), [keys:795](../../../adapters/shared/src/client/java/com/aurora/client/screen/HudEditorScreen.java#L795) | Source. Multiple modules show handles. Hide, lock and open depend on mouse combinations. The editor's own key handler disarms reset. | Add explicit selection, arrows and click steppers. Move disable away from resize. |
| [ScreenshotManagerScreen.java:601](../../../adapters/shared/src/client/java/com/aurora/client/screen/ScreenshotManagerScreen.java#L601), [feedback:769](../../../adapters/shared/src/client/java/com/aurora/client/screen/ScreenshotManagerScreen.java#L769) | Observed. Save feedback overlaps the middle of the action row at 854 × 480. Source. Arrow editing targets redaction masks. | Use a reserved metadata line and offer precise crop input. |
| [ResourcePackBrowserScreen.java:2028](../../../adapters/shared/src/client/java/com/aurora/client/screen/ResourcePackBrowserScreen.java#L2028) | Source. Several different failure reasons pass through the same failed phase with distinct transient messages. | Retain a cause and useful next action on the affected pack. |
| [WorldMapScreen.java:257](../../../adapters/shared/src/client/java/com/aurora/client/worldmap/screen/WorldMapScreen.java#L257), [WaypointEditScreen.java:135](../../../adapters/shared/src/client/java/com/aurora/client/screen/WaypointEditScreen.java#L135) | Source and capture. The map teaches Shift-click through a tooltip. The editor already exposes Save & navigate. | Add a named navigation action to pin selection and measure extra edit effort. |
| [MemoryViewerScreen.java:240](../../../adapters/shared/src/client/java/com/aurora/client/memory/MemoryViewerScreen.java#L240), [MemoryLibraryScreen.java:794](../../../adapters/shared/src/client/java/com/aurora/client/memory/MemoryLibraryScreen.java#L794) | Observed. Compact export stacks transport, timeline, tabs and three settings rows over the scene. Source. Search and return position already have support. | Keep the timeline anchored and reveal one editing task at a time. Retain restoration. |
| [OverviewPage.java:174](../../../adapters/shared/src/client/java/dev/phenomena/gui/screens/OverviewPage.java#L174), [Pulsar reference](../../PULSAR.md) | Source and capture. Some summary tiles drill down and others are counts. Similar styling asks players to infer which is which. | Separate links from static figures and tie review to the selected recording. |
| [report-viewer.html:200](../../../core/src/main/resources/report-viewer.html#L200), [redraw:247](../../../core/src/main/resources/report-viewer.html#L247), [points:260](../../../core/src/main/resources/report-viewer.html#L260) | Risk. Each hit has a tab stop inside an image-role SVG. Choosing a point replaces the focused nodes. Test focus loss and how assistive technology exposes the buttons. | Keep selection by hit ID, restore focus after redraw, give the chart an interactive group and add a list alternative. |

## What the pixels show

The local review set included November's UI council final round for historical context, December's menu clarity, scale, crosshair, waypoint, screenshot, Memory and Pulsar captures, and the newer picker check. Examples below identify original local evidence without committing personal game captures.

| Local capture under `build/` | What to inspect |
|---|---|
| `menu-clarity/settings-480x360.png` | Largest text, 2.5× displayed, first section begins around y=160. |
| `approved-proposals-evidence/screenshot-export-854.png` | Saved-file confirmation across the bottom button row. Compare `screenshot-redact-854.png` for the mask instructions. |
| `picker-check/gridfade.png` | 1040 × 900 four-column grid with both raised and recessed icons. Source of the samples below. |
| `crosshair-polish/evidence/large-26.png` and `live-26.png` | Normal versus in-reach preview and custom canvas. |
| `waypoint-navigation-evidence/hover.png` and `circle.png` | Shift-click hint versus HUD destination, distance and direction. |
| `memory-pulsar-screenshots/memory-export-controls-compact.png` and `pulsar-large-history-compact.png` | Tool rows competing with footage or recording rows. |

Sampled interior icon pixels and nearby backgrounds in the same scanline of the original grid PNG. Coordinates are zero-based from top left. Convert each sRGB channel to linear light. Sum R, G and B with weights 0.2126, 0.7152 and 0.0722, then divide the lighter luminance plus 0.05 by the darker plus 0.05. Display ratios are rounded.

| Sample | Foreground | Background | Ratio |
|---|---|---|---|
| Saturation Bar, on | (621, 410) `#5C6BC0` | (616, 410) `#383C4B` | 2.25:1 |
| Crosshair, on | (615, 546) `#5C6BC0` | (620, 546) `#3C4051` | 2.11:1 |
| Health Indicators, off | (262, 410) `#A7A7A7` | (235, 410) `#121318` | 7.71:1 |

In this frame the off glyph has much stronger separation. Text labels and elevation also convey information. These samples flag a potential hierarchy problem. A full accessibility assessment would require more states and scenes. [UnifiedPalette.java:44](../../../core/src/main/java/com/aurora/client/theme/UnifiedPalette.java#L44) already computes a marker against a neutral surface. Check the actual raised surface after composition too.

For the proposed solid colors, Snow on Ink measures 16.89:1 and Mist on Slate 8.67:1. White on Ice is only 1.35:1, while Ink on Ice is 13.30:1. Use the dark thumb from the grid concept in the list and HUD editor too. Glass and terrain can change the outcome. Check rendered pixels in context.

## Online guidance and its limits

| Source | Application to Aurora |
|---|---|
| Microsoft [Xbox Accessibility Guideline 101](https://learn.microsoft.com/en-us/xbox/accessibility/xbox-accessibility-guidelines/101) and [102](https://learn.microsoft.com/en-us/xbox/accessibility/xbox-accessibility-guidelines/102) | Measure visible glyphs and contrast against the scene at play distance. Include HUD values and tooltips, especially on snow. |
| Microsoft [XAG 107](https://learn.microsoft.com/en-us/xbox/accessibility/xbox-accessibility-guidelines/107), [112](https://learn.microsoft.com/en-us/xbox/accessibility/xbox-accessibility-guidelines/112) and [114](https://learn.microsoft.com/en-us/xbox/accessibility/xbox-accessibility-guidelines/114) | Offer digital alternatives to precision motion, predictable directions through menus and labels next to the action they explain. |
| Nielsen Norman Group [Icon Usability](https://www.nngroup.com/articles/icon-usability/) | Test whether new players recognize the Profiles icon and distinguish Minecraft options from Aurora settings without hover. |
| W3C [text contrast](https://www.w3.org/WAI/WCAG22/Understanding/contrast-minimum.html) and [non-text contrast](https://www.w3.org/WAI/WCAG22/Understanding/non-text-contrast.html) | Adopt 4.5:1 for ordinary text and 3:1 for essential visual control or state cues as review targets. Check adjacent surfaces and meaningful cues. |
| W3C [drag alternatives](https://www.w3.org/WAI/WCAG22/Understanding/dragging-movements.html), [target size](https://www.w3.org/WAI/WCAG22/Understanding/target-size-minimum.html) and [focus visibility around overlays](https://www.w3.org/WAI/WCAG22/Understanding/focus-not-obscured-minimum.html) | Test single clicks independently from keyboard input. Keep focused controls fully visible as an Aurora goal. The web's 24 CSS pixel criterion includes exceptions and has no automatic conversion into Minecraft units. |
| W3C [grid interaction pattern](https://www.w3.org/WAI/ARIA/apg/patterns/grid/) and Vercel [Web Interface Guidelines](https://raw.githubusercontent.com/vercel-labs/web-interface-guidelines/main/command.md) | Use bounded tab traversal, arrow navigation, accessible names, inline feedback and reduced motion. HTML semantics apply directly to the offline report. Use native controls and narration in the game. |

These are design inputs. The proposed palette, scale budgets, list preference and menu composition are design judgments. No standards body mandates those choices.

## How to decide what ships

Start with a small moderated comparison. Include first-time and regular players, keyboard-only players and people using larger text. Alternate which version they see first. Use equivalent tasks with different feature names on the second pass. Observe locally with consent. No client telemetry. Record completion, misclicks, backtracks, time and the player's description of what changed. Do not extrapolate population-wide results from a small group.

| Task | Proposed acceptance check |
|---|---|
| Find a Minimap player setting without enabling it. Then deliberately toggle Zoom. | Zero unrequested toggles. Both tasks work without instructions in grid, list and search. Compare frequent users' toggle times against current controls. |
| Inspect a profile and cancel a new binding. | Players predict whether controls will switch. Existing key and active profile remain unchanged. |
| Move Keystrokes four units, lock it, hide it, show it and undo. | Repeat with keyboard only and clicks only. Other modules keep their geometry and feature state. |
| Set a color from a hex value and change one custom pixel. | Round-trip the exact value, including alpha where supported. Invalid input keeps its prior valid value. |
| Crop and redact a copy, then open the saved file. | No overlap with the next action, original unchanged, mask bounds correct at multiple scales. |
| Navigate to a pin, edit its name, then stop. | Discoverable without a modifier. Preserve dimension, selected target and map zoom. Compare direct-edit time. |
| Resume a clip, select a 12-second range and export. | Start and end match the preview. Cancelling the leave-world prompt preserves the session. Export summary predicts audio and UI inclusion. |
| Open a recording from a trend and return. | Same range, point and scroll position. Unavailable measurements remain gaps. Actual zeros remain visible. Test report focus with 100 hits and no mouse. |

**Capture matrix for implementation.** Begin with 480 × 360, 854 × 480, 1280 × 720, 1920 × 1080 and 3840 × 2160. Exercise Auto, minimum and oversized menu scale with Default and Largest text, grid and list. Compare the [factory resource](../../../adapters/shared/src/client/resources/assets/aurora/defaults/3.2.0.json) at Fira Sans and 0.42 opacity with the local configuration inspected for this review at Inter and 1.0. Add a very light and a dark custom accent, short and long translated labels, long identifiers, empty and failing states, Streamer Mode, narration and Reduced Motion. Check snow, foliage, a cave, the menu panorama and a flat fallback. Capture glass outside F2's temporary suppression interval.

For future code, exercise all supported adapters and available graphics backends in disposable game directories. Verify focus after scroll, resize, popup dismissal, reorder and returning from a child. Record allocations, frame time and submitted fills at rest and while scrolling a large library. Confirm the [factory HUD limits](../../OVERHEAD_BUDGET.md) separately. These checks remain for the implementation phase.
