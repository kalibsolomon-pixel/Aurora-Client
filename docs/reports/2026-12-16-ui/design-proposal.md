# Design proposal · Give the world more room

[Gallery](README.md) · [Screen review](screen-review.md) · [Evidence and tests](evidence.md)

Let the world provide most of Aurora's color. Keep the folded wave, the square silhouette and the sense of looking through one dark pane. Move the brightest color to the thing the player is operating. A lit tile, a selected tab and a moving focus ring should each have their own shape.

The boldest change belongs on the [title screen](title.png). A still, expansive valley and a single sweep of northern light give Aurora a recognizable opening. Once a world is loaded, that world takes over. No decorative wallpaper inside a settings window, no animated scenery competing with text. The game should look good without a shader pack. Build any final title scene from original project artwork or an approved in-game capture.

## One decision per action

Imagine a player about to join a server. They search for “show players” to check what Minimap reveals. Opening the match must never activate the feature. They should land on the exact switch, read its state and get back to the same results with one Back action.

| Target | Pointer | Keyboard and narration |
|---|---|---|
| Feature with settings | Name, icon, description and chevron share a destination. Keep right-click as an alias. | Enter opens. Keep Shift + Enter as an alias. Announce “Minimap, off. Enter for settings. Space to turn on.” |
| Switch | One click changes state once. The thumb moves and the name stays still. | Space toggles the focused feature outside text entry. Announce the new state once. |
| Feature without details | No chevron. Label and switch form one clearly labelled toggle. | Space or Enter toggles. Announce “switch” and state, with no Open hint. |
| Settings match | Entire result goes to the named row. No feature switch. | Enter reveals the row. Announce the page and the matched setting. |
| Unavailable feature | Keep the reason and troubleshooting route accessible. Disable only the unavailable action. | Read the reason on focus. Never announce an unavailable toggle as merely off. |
| Arranging | A handle replaces the switch. Show earlier and later actions for click-only input. | Shift + arrows move the selection. Announce its position. Escape cancels the current move first. |

Use one roving selection for a grid or list, with the existing arrow directions. Make the two actions available to the semantic control host. Tab must leave the collection without traversing 78 stops. The [list study](features.png) shows focus on the open action. In production, ring the complete open region, with an unambiguous gap before the switch. On the [grid](grid.png), keep the ring outside the tile and the state inside it. Avoid two adjacent outlines. Keep disabled features inspectable and preserve all fair-play gates.

This changes a learned left-click behavior. Test frequent toggle users as well as newcomers. If the switches prove hard to acquire, widen their hit column and test again. A lower-risk first release would change only matched-setting results to full-row navigation and add a permanent settings cue elsewhere. Mixing conventions long term would undermine the benefit.

## Make the space work

Keep the [current scale model](../../adr/0011-aurora-menu-scale-separate-from-gui-scale.md). The imagery is enlarged to show hierarchy. Do not infer a new fixed window fraction from it. Start at 460 × 308 Aurora units. The following are **prototype budgets**. Font measurements and actual content determine when they need to grow.

| Space | Initial allocation | When content no longer fits |
|---|---|---|
| Features | Two 28-unit rows for header and search, 12-unit outer insets, 8-unit gaps. This leaves 212 units for items. Six 34-unit list rows fit with 8 units spare. | Drop generic help text first. Keep matched setting names. Let longer rows grow and scroll them into full view. |
| Grid | Four columns with 6-unit gutters in a 436-unit inner width give about 104 units per column before scrollbar allowance. Try two full rows with a dedicated switch band. | Measure the longest labels and reserve scrollbar space before choosing columns. Step down to three or two columns. Retain the user's grid choice and order. |
| Details | Allocate about 55% to controls and 45% to preview after insets and gap. Show a split only when the measured label, current value, control and preview all fit. | Stack controls under labels, then switch to a single column with an expandable preview. Keep the edited control visible. |
| Settings | When page names fit, show all five. At 480 × 360 the existing capture spends roughly the first 160 device pixels on framing and navigation. | Show Back, the named page selector and Done on one row. If necessary, move the selector to its own row before shrinking type. Back returns to the previous level. Done exits the window. |
| Full-screen tools | Anchor to world or clip bounds. Put context actions on the free edge. | Move, collapse or hide the inspector during a drag. Offer a full-width selection sheet when side space would obscure the target. |

The [compact study](compact.png) promotes Reduced motion beside size. Keep Auto and all scale steps accessible through the value control. Preserve release-to-apply on a dragged Menu Size slider. If a configured size cannot fit, disclose the effective size beside the saved choice. Keep the header stable when changing pages. A compact selector costs a click, so use it only when the always-visible row competes with actual settings.

**Sizing rules.** Start with a 4-unit spacing rhythm, 8 between related controls and 12 around content. Give frequent actions a 24 × 24 Aurora-unit hit area where the window permits. At 1.5× that is 36 × 36 device pixels. This is a design starting point, independent of web CSS sizing. When two targets compete, stack them. Never let invisible hit padding cross into a neighbor. HUD and map coordinates remain Minecraft GUI units. Measure their targets separately.

**Typography.** Keep Fira Sans Medium as the first prototype face. Compare Inter at the same measured glyph height. Use the existing title, heading and body roles. Try a title at roughly 1.35 times body height, headings at 1.15 and help at body size in a quieter color. Give multi-line text at least one quarter line of extra leading as a starting point. Use steady digit columns for times, coordinates, scale and percentages. Do not reduce essential numbers to fit a decorative icon. Wrap whole words using the real column and active font. Keep centered text centered. For one unbreakable name, use bounded ellipsis and expose the full value through focus, narration and a detail view.

## Material and state

The [customization guide](customization.md) and [token registry](tokens.json) define how the player's settings carry through every concept. Their resolved control pairs take precedence over the illustrative swatches below.

The proposed dark palette is an experiment. Keep the custom accent and test the same layouts in Aurora's existing indigo. A switch that only works in mint has failed.

| Role | Study color | Intended use |
|---|---|---|
| Ink | `#101722` | Window base and dark foreground on bright controls |
| Slate | `#1B2939` | Opaque controls, selected tool surfaces |
| Snow | `#F4F8FF` | Main labels and important symbols |
| Mist | `#B8C8DC` | Descriptions, inactive navigation, timestamps |
| Ice | `#80F1DC` | Active control, selection rule and focus cue |
| Amber | `#FFB780` | Warning and marker, backed by a symbol or label |

Use Aurora's semantic colors, including error and success, for their existing purposes. Keep glass on the container, minimize repeated glass on rows and retain opaque switches, sliders, text inputs and color surfaces. Use one restrained edge for elevation. Preserve the single opacity source in `WINDOW_FILL`, the distinct glass and content passes, the panel's own blur region, and a solid fallback when glass declines. Do not add an independent alpha control to achieve the dark look in the studies.

- **Enabled** has a right-hand thumb and contrasting track. **Off** has a left-hand thumb and neutral track. **Unavailable** adds a reason. Never rely on the tint of a feature icon.
- **Selected** has a persistent underline, checkmark or explicit label. **Focused** has a closed high-contrast ring. **Hovered** uses an existing text or outline cue. Avoid tint changes on hover and keep targets stationary.
- **Feedback** belongs beside the object. A copy operation can use a temporary acknowledgement. A failed download or invalid field needs persistent recovery text. Reserve a status line before displaying a message. Never cover the control the player will use next.
- **Motion** should confirm input. Try 100–150 ms for a switch or panel reveal, interrupt immediately on input and remove movement with Reduced Motion. Skip decorative loops, moving gradients and repeated row entrances. Keep one activation sound per action. Narrate state changes without reading the entire screen again.

## What to take from each concept

| Image | Keep | Revise before implementation |
|---|---|---|
| [Title](title.png) | Asymmetric play column, labelled settings, one landscape | Use the real mark and retain conditional Mods, account, fullscreen, version and legal affordances. Test busy panoramas. |
| [List](features.png) and [grid](grid.png) | Dedicated switch, text navigation, visible focus | Use the grid's dark thumb on bright tracks in both. Add a settings glyph for tiles that can open. Keep one order across both views. |
| [Compact](compact.png) | One current-page selector | Preserve reset, Auto and help. The large example needs real fitting tests. |
| [Crosshair](crosshair.png) | Stable scene beside controls | Keep equal-scale comparison, alpha and custom canvas. Use cached samples. The sample crosshair is illustrative. |
| [Profiles](profiles.png) | Active label and controls scope | Label wildcard counts as rules. Retain hotkeys, folder access and keyboard edit actions. |
| [HUD editor](hud.png) | Selected handles, alignment guides and inspector | Add click-only position controls, module list, reset and a disabled reason for locked edits. Only show guides while aligning. |
| [Map](map.png) | Direct navigation and coordinate actions | Preserve archive and dimension context, privacy masking and previously explored terrain boundaries. |
| [Memory](memory.png) | Range handles, visible duration, one main action | Restore playback speed, zoom, advanced tools and accurate subsecond time. Derive all positions from one timeline. |
| [Pulsar](pulsar.png) | One selected trend and an explicit review action | Label the time axis, selected date and denominator. Use actual data and existing ranges. Show missing samples as gaps. |

## Implementation order and limits

1. **Low-risk repairs.** Move screenshot feedback, preserve chart focus, add inline color entry and improve accessible action names. These fixes stand on their own.
2. **Interaction prototype.** Test a single search-to-detail path, then list and grid. Test the HUD inspector independently. Leave the saved view, feature settings, profile scope, audit classifications and key formats intact.
3. **Visual system.** Validate real fonts, contrast and density before rolling out the new chrome. Measure list, grid and map costs. Only then extend to Memory, Pulsar and managers.
4. **Identity.** Trial the still title composition after the everyday controls are strong. Keep the existing art available while comparing.

Text navigation, changing card activation, larger grid cells, preview splits and moving the title menu are deliberate departures from earlier choices. Record any accepted changes in the [design language](../../DESIGN_LANGUAGE.md) and amend the relevant decision before implementing. No new renderer, feature defaults or telemetry are needed for this review.

Use the existing [shader path](../../adr/0006-shader-drawn-shapes-no-own-ui-renderer.md) and [font fallback](../../adr/0010-opt-in-sdf-text-with-vanilla-layout.md). Reuse measured row geometry for drawing, hit testing and keyboard reveal. Cache shaped labels and immutable preview samples by real inputs, reconcile only visible widgets against a set, and release retired textures at a safe frame boundary. Never render a second live world for a settings preview. Measure fills and allocations separately from elapsed time. Keep the existing [world overhead budget](../../OVERHEAD_BUDGET.md) distinct from open-menu measurements.
