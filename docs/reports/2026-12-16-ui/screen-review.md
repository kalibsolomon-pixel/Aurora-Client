# Screen review · Where players lose their place

[Gallery and priorities](README.md) · [Design proposal](design-proposal.md) · [Evidence](evidence.md)

The strongest parts of Aurora already respect the player's context. Search finds an individual setting. The waypoint editor can save and start navigation together. Pulsar restores a chart after a recording closes. Use those three patterns elsewhere. Show the destination, make the action explicit and remember where the player came from.

The following is a design critique. Captures and source establish the behaviors. The suggested improvements are hypotheses. The [catalog](../../../core/src/main/java/com/aurora/client/feature/FeatureCatalog.java) includes 39 feature entries and 13 settings entries. Some are conditional or reached through other screens. The sections below cover those entries and the surfaces around them.

## Getting in

**Custom Title and vanilla title.** Today the prominent Settings button on the custom title opens Minecraft options. Aurora has its own icon near fullscreen and quit. On the vanilla title, the text button already says Aurora Settings. Use that clarity in both places. In the [title study](title.png) the main play choices share a strong left edge. Aurora settings and Minecraft options sit together, one step lower in emphasis. Leave room for Mods only when Mod Menu is available. Keep the fullscreen shortcut, version and legal information accessible in the corners. Put the account model inside the account view so the landscape and entry choices hold attention. Preserve the account switcher integration and explain unavailable online play beside its disabled action.

**While playing.** Right Shift currently leads to HUD placement, then a button opens settings. This is a costly introduction for someone looking for Zoom. Offer a labelled Aurora settings action on the pause menu and a separately bindable shortcut, initially unassigned. Keep Right Shift and the HUD editor button working. If another mod occupies the pause menu, the existing route must still work. Show the actual bound key when giving directions.

**Other Minecraft screens.** Keep vanilla layout and focus order on world selection, multiplayer, controls and ordinary option screens. Check themed text fields, disabled actions and confirmation buttons in long translated rows. In the Server List, retain vanilla move buttons alongside dragging, show the insertion point and keep the moved server selected. Reserve a stable column for numeric Ping so a slow response cannot shift the name. Distinguish pending, unavailable and measured latency. Preserve modifier hints in Controls.

**Recovery.** The crash notice already supports keyboard navigation, dismissal and recovery actions. Lead with what was turned off and for how long. Use “Keep off” where that accurately describes the result of dismissal. Place “Turn back on” after the explanation, and label any action that opens a file outside the game. Make persistent feature-health details reachable from Support after a transient notice disappears. Preserve local-only diagnostics and never include sensitive text in a toast.

## Finding and changing a feature

**Features, search and Arrange.** One card currently has up to three meaningful regions. Its body toggles, the chevron opens details and a matched setting line can jump to a row. A Settings result looks similar and navigates. A user can change state by missing the second line. Replace this with one large destination and a separate switch. In search, show the matched path, such as “Crosshair › Shape › Gap”, in place of the generic description. Settings results have no switch. Preserve typo tolerance, instant typing, the active query, original scroll position and direct jumps into Pulsar. A failed search should offer Clear search, with the entered text still editable.

Use the [list](features.png) for explanation and the [grid](grid.png) for spatial memory. Never move an enabled item to the top automatically. In Arrange, replace switches with handles, offer Move earlier and Move later, and keep Shift + arrows. Show a short “Reordering features” heading and Done. Make Escape cancel a move before it leaves Arrange. Keep Reset order apart from Done.

**Feature details.** Today Reset, Done, small reset symbols, collapsible sections and conditional rows share a limited window. Keep the feature name and the controlling switch visible while scrolling. Show the current value next to each slider. Put a parent setting and its dependent rows together. A disabled group needs a short reason, such as “Turn on Reach Indicator to edit its shape.” Preserve a searched-for row, even when disabled. Let a section heading summarize its state when collapsed. Label whole-feature reset with the feature name in the confirmation. Reserve Apply and Cancel for staged edits.

**Five Settings pages.** Keep this useful grouping. At large text sizes replace the second navigation strip with the current page name and a list of five destinations. Preserve the independent scroll offsets.

| Page | Specific recommendations |
|---|---|
| General | Group HUD Editor Key, portability and conflicts together. Tell players what Instant Search focuses and use a live example for typo tolerance. Give Per-Sound Volume a Recent filter with a stable result count, a mute action and a clear 100% baseline. Surface Server List ordering and a preview of what Streamer Mode masks. |
| Appearance | Put Menu Size, Text Size and Reduced Motion first. Explain when Minecraft's own font prevents text resizing. Let Theme and Text & Fonts preview the same sample row, key, number and long label. Put Custom Title beside a miniature title sample and Feature Cards beside a shortcut to Arrange. |
| World & HUD | Preview Tab List and Nametags with fictitious names and a long scoreboard value. For Gradient Dithering and Smooth Fog, use the same horizon sample so the difference can be judged. When Ephemera owns these controls, name it on the destination and retain the return path. |
| Performance | For Decoupled Input, debug-screen updates and map refresh, pair each choice with the visible trade-off. Spell out who manages a setting if a compatibility rule hands it to another mod. Avoid promising an FPS gain. Keep machine-specific settings outside profiles. |
| Tools | Let Screenshots, Resource Pack Manager and Support read like destinations. Separate the resource-pack folder preference from opening the manager. Use “Run and copy diagnostics” with a five-second estimate and “Copy changes” with a note that it compares the last two completed runs. Explain that copying uses the clipboard. |

**Editors and input.** The inline color picker opens by keyboard but value changes rely on the pointer. The standalone picker already has a hex field. Bring a validated field, channel steppers and a before/current pair to the inline version. Label alpha and channel order wherever accepted. An inline change is live, so provide Revert. The standalone dialog should retain Apply and Cancel. Reuse icon search's arrow navigation and filtered-selection rule in other grids. Display icon names on focus and give an empty icon search a clear exit. Keep lists of items, effects, sounds and particles stable while adjusting rows. Reserve space for the selection count, a changed-only filter and a clearly scoped reset.

**Bindings.** Escape currently clears a key during capture, including profile hotkeys. Elsewhere it backs out. Prefer “Press a key · Esc cancels · Backspace clears” with a visible Clear action, the previous binding retained on cancel and conflicts described inline. Apply the same instructions at every Aurora capture point. Keep Minecraft's native behavior in its own controls screen. Tell returning users about the change before they rebind.

## Feature detail families

Several features share controls but need different evidence of success. The previews here would use local samples and leave gameplay unchanged.

| Features | What the player should see while editing |
|---|---|
| Zoom, Free Look, Sprint & Sneak | Lead with the actual binding, hold or toggle behavior, and the release action. Show sprint and sneak states together when their readout is combined. Explain Free Look's extra view before enabling. |
| Full Bright, No Fog, Pack Tweaks | Use one scene with a dark opening and a distant ridge. Group visibility, color, camera motion and local time or weather separately. Mark local overrides and server-sensitive options at their individual switches. |
| Crosshair, Block Overlay, Hitbox, Hit Color, Glint Color | Put the result next to the control. Compare light and dark terrain, keep normal and in-reach samples at the same scale and show a stable outline against moving scenery. Let players step through a flash or glint without looping it. |
| Better Hitreg | Explain that the delay changes local feedback. Show delay in milliseconds and the actual enabled state. Avoid implying an improvement in server hit detection. |
| Item Physics, Item Scale, Held Item Seam Fix, Animations | Distinguish dropped items, held items and camera changes. Show which hand and item a change affects. Offer a still pose and a deliberate Play once action for movement. Keep per-item reset separate from the global one. |
| Particles, Alerts | Let players preview one changed effect at a time. For alerts, show threshold, resulting text, destination module and sound together. Make sound preview intentional and cancelable. |
| Health Indicators, Totem Pop Counter | Separate self, mobs and other players wherever applicable. Explicitly distinguish text on the HUD from text over entities. A parent switch must never silently opt into another player's information. |
| Container Preview | Show whether the contents are current or last seen. Position the expanded tooltip beside the slot, flip at edges and keep keyboard selection readable. |

The [Crosshair study](crosshair.png) makes the preview large enough to judge. The current small preview has a strength worth keeping. It compares Normal and In reach at identical magnification. Keep that comparison available, add an actual-size option and show a cursor with coordinates in the custom pixel canvas. Arrow keys move the cursor, Space paints, and an explicit erase tool removes a pixel. A size change that would discard pixels needs a preview and undo.

## Profiles and files

**Profiles, profile options and icons.** The current cards combine switching, settings, hotkeys and an active state. “Separate controls” describes a preference without naming the effect of the next switch. In the [profile study](profiles.png) each row shows Active or Switch, with a distinct edit action. Use “Controls · Shared / Per profile” and explain the consequence before switching. Count server rules, since one wildcard can match many hosts. Keep the actual address hidden in Streamer Mode, including tooltips, narration and the current-server action. Show why an automatic switch occurred without printing the address. Keep duplicate, rename, hotkey and server rules in the editor. Validate the name in place. Preserve protection for the default and active profiles.

**Screenshots.** In the 854 × 480 capture the “Saved …” toast covers the middle actions. Put the result on the metadata line under the image and announce it once. Name the output file and provide a persistent Open copy action. In redaction mode show “Editing a copy”, selected mask number and the existing keyboard controls. Extend those controls to crop edges, with numeric bounds for precision. Include a click-only way to move or resize a selection. Keep the original available, require confirmation for deletion and restore the same grid position on Back.

**Resource packs.** The manager already distinguishes available and selected packs, with folders, order changes and search. Make priority explicit above the selected list and preview the landing position for drag or button moves. Keep a breadcrumb when a folder is filtered. Show which pack will take priority before applying changes. In the Modrinth browser, keep version incompatibility, connection failure, downloading, installed and enabled distinct. Keep the reason on the result after the toast disappears. Offer Retry for a failed request and Show in Resource Packs for an installed file. Never silently enable a download.

## Playing and arranging the HUD

The [HUD editor study](hud.png) moves the main action away from the crosshair. Show handles for the selected module only. Use a list of modules to recover small, hidden, overlapping and temporarily empty readouts. Show three separate concepts in words. **Visible** controls this module, **Locked** protects its position and size, and **Disable feature** affects gameplay and possibly several modules. Move that last action away from corner resize targets. Keep right-click and Shift gestures as shortcuts.

Provide X and Y steppers, scale, alignment guides and session undo. An inspector that covers its selection should move to the opposite edge or collapse. Escape during a drag cancels it. Done preserves the layout. Reset positions retains the existing second press and affects geometry only. Use sample content only during editing and identify it as a sample.

| HUD family | Layout recommendation and stress case |
|---|---|
| Info HUD, CPS, Reach Display, Ping, Keystrokes | Use stable digit widths and align baselines. Keep the module anchored as values grow or expire. Test a four-digit FPS value, an unbound key and a long modifier chord. |
| Armor HUD, Inventory HUD, Potion HUD, Saturation Bar | Preview full inventory, empty armor slots, long effect names, final seconds and simultaneous low durability. Protect vanilla hearts, food, experience and hotbar spacing. Show urgency with a symbol and time or value. |
| Alerts, Health Indicators, Totem Pop Counter, Sprint & Sneak | Keep counters separate from warnings. Prioritize a time-critical alert over track metadata. Keep the centers of play and the chat entry area clear. Collapse long repeated notices into one updated count. |
| Scoreboard HUD, Vanilla HUD, Media Controls | Preview boss bars, large titles, subtitles, advancement toasts and sidebar together. Keep subtitles visible. Clip artwork and shorten track text before moving other HUD items. Explain unavailable desktop media integration without a permanent empty module. |
| Chat | Make search visually distinct from the outgoing message field. Keep the draft while finding a match. Announce match position and copied state. Test Ctrl+F, Escape, duplicate counts, scrolling history, clickable messages and Streamer Mode together. |

**World Map, Minimap and Waypoints.** Current map tips teach Shift-click to navigate and right-click to add. The [map study](map.png) makes the selected marker actionable. Click a pin to inspect it, then Navigate, Stop, Edit or Copy coordinates. Keep Shift-click fast and retain P, D and zoom keys. Offer a keyboard-reachable pin list, pan buttons and Add at center. This costs one extra click to edit a pin, so test it against opening the editor directly. Use the same marker shape, name and distance on the map, minimap and world label. When labels collide, retain the destination first. Do not imply a traversable route across unknown terrain.

In the waypoint manager, keep search, sort, group and dimension when returning from an edit. Clarify what hiding a group does to the destination. Keep Save & navigate, flag an invalid coordinate at the field and link to the hidden group when navigation is blocked. For Mapping Data show source world, destination dimension and item count when known. Retain the copy-only model, report what was copied and keep originals untouched.

## Memory and Pulsar

**Memory capture and library.** The pause panel combines a rolling buffer, recording controls and saved clips. State the available duration before offering Save last 30 s. Give a full recording its own clock and distinguish Paused from Buffering. Show whether a marker belongs to the recording or the selectable range. In Memories, lead each row with a readable title, duration, marker count and resume time. Keep the file timestamp searchable. Group Watch or Resume with replay actions, move Delete away and preserve confirmation. Keep a version mismatch on the row. Give an incomplete scan a retry that retains filters. Explain when watching will leave the current world before confirming it.

**Playback, editing and export.** In compact captures, repeated transport, tabs, timeline, options and edit rows obscure much of the clip. Use the [Memory study](memory.png) as the editing state. Watching needs just transport and a scrubber. Editing adds a range and the selected tool. Keep keyboard shortcuts for precise work, numeric in/out entry, time and speed keys, zoom, marker search and undo. Keep destructive Clear actions in the relevant tool. Do not make them neighbors of Save range.

The player picker should distinguish Follow, View through and Hide. Preserve the current target through paging. Speed and sky panels should state when a key overrides a value and whether the effect reaches export. Retain the current frame during name input and marker selection. Keep recovery, load progress, unsaved edits and retry decisions attached to the file. For export, summarize duration, format, resolution, frame rate, audio, interface visibility and destination before starting. Explain when chat or scoreboard text could appear. Keep installation of FFmpeg explicit. Distinguish Hide from Cancel download and surface completion after the panel closes.

**Pulsar.** Overview currently gives similar visual weight to six metrics, with different actions available on them. In the [study](pulsar.png), one trend leads. Let a player choose accuracy or reach, keep the recording range visible and label the selected point with date and value. Make Review recording refer to that point. Keep the latest recording, results, jump candidates and remaining metrics below. Preserve read-only counts, gaps for missing samples and access to history while capture is off.

- **Reach and Aim** should show sample count and eligibility next to the headline. Separate the target from observed values and keep uncertain and blocked attempts intelligible. Give charts an adjacent text equivalent and retain keyboard inspection.
- **Jump Resets** should identify whether a count represents jumps or incoming hits. Show the timing window and flag incomplete observations. Avoid claims of success from timing alone.
- **History and detail** should keep opponent, result and replay filters visible with a result count. Anchor actions to the selected recording. Distinguish partial footage, incompatible versions, unavailable clips and interrupted results. Preserve the current search on a round trip through Memory.
- **Settings** should show active recording state across the five sections. Use one section selector on compact screens. Separate capture and retention, analysis thresholds, appearance, export privacy and control resets. Give anonymization a sample before export.
- **Offline report** should keep its scope selectors, reduced motion and keyboard tooltips. Change the hit chart to one tab stop with arrow navigation, a visible selected-hit readout and stable focus after selection. Offer a list of hits as an alternative to selecting small marks.

[Read the proposed interaction and visual rules](design-proposal.md) or [check the supporting evidence](evidence.md).
