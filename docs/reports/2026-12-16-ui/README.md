# A more legible Aurora

Design review · 16 December 2026 · Proposals for discussion

**Let people look around without changing their game.** Today, someone searching for a Crosshair setting can switch the whole feature off by clicking its name. The same gesture on a Settings result opens the right place. Make the name open the destination in both cases. For features with settings, give the switch sole responsibility for turning them on or off.

![Features list with descriptions, a separate switch column and a visible settings action](features.png)

I would prototype this list first. The short explanations earn their space when someone is learning Aurora. A returning player who knows their layout can see more at once in the [grid](grid.png). Keep both, including the player's ordering and saved choice. Test the list with new players before considering a default change.

## Where to start

| Order | Change | How to tell it helped |
|---|---|---|
| 1 | Separate opening from switching in search, list and grid. Clarify key capture and move save feedback off the buttons. | Inspect an off feature, back out of rebinding and save a redacted copy without an unintended change or a hidden action. |
| 2 | Give the HUD editor a selection inspector. Add keyboard and click alternatives to dragging. | Move a module precisely, hide it, restore it and undo the move without a mouse drag. |
| 3 | Give compact screens a single level of navigation at a time. Test the new contrast and focus treatments on real terrain. | Largest text leaves room for the current task. Enabled, selected and focused can be identified independently. |
| 4 | Give the map, replay and analytics screens their own layouts. | Navigate to a pin, save a range and inspect a fight while keeping the destination, footage or recording in view. |
| 5 | Rework the title composition and palette after the interaction tests. | Both settings destinations are clear on arrival. The game still feels like Aurora with the accent changed or motion disabled. |

## Try your colors

Open the [theme explorer](preview.html) locally to change background, accent, opacity and blur across the studies. The [customization guide](customization.md) shows how each part inherits its tokens. The [factory JSON](tokens.json) includes the assignments and resolved values. The interactive controls change this study only.

**Try the [straight gem edges](preview.html#bezel).** Compare a flat edge, a plain bevel and a thin faceted rim on the same screen. Select a magnified detail to see how it picks up the current theme. The [placement guide](customization.md#straight-gem-edges) explains where to use it. The gallery below shows the earlier layouts.

## Three reports

- [Screen review](screen-review.md) follows the routes through the client, including all five Settings pages, managers, overlays, Memory and Pulsar. It groups all 52 catalog entries by the decisions players make.
- [Design proposal](design-proposal.md) specifies the controls, compact layouts, palette and trade-offs behind the images. It identifies the changes that would need a new design decision.
- [Evidence and test plan](evidence.md) records source locations, screenshot observations, contrast samples, online guidance and player tasks. It distinguishes existing behavior from the parts that still need testing.

## Concept gallery

Each image opens at full size. These are generated studies with illustrative worlds, numbers, feature states and marks. Use the real Aurora artwork, fonts, data and game rendering in production. The written proposal resolves details where the images differ.

| Enter and configure | Play and review |
|---|---|
| [![Title menu with distinct Aurora and Minecraft destinations](title.png)](title.png) **Title** · Give the landscape the right half. | [![HUD editing with a selected Keystrokes module and position controls](hud.png)](hud.png) **HUD editor** · Inspect one module at a time. |
| [![Grid with switches below centered names](grid.png)](grid.png) **Grid** · Separate focus from enabled state. | [![Map with a selected East village pin and actions](map.png)](map.png) **World Map** · Put Navigate on the selected pin. |
| [![Large text layout with a compact page selector](compact.png)](compact.png) **Small window** · Give height back to settings. | [![Memory timeline with range brackets and Save range](memory.png)](memory.png) **Memory** · Give the footage more space. |
| [![Crosshair controls alongside a terrain sample](crosshair.png)](crosshair.png) **Crosshair** · Judge the result against three scenes. | [![Pulsar overview with one accuracy trend](pulsar.png)](pulsar.png) **Pulsar** · Start with one question and a recording. |
| [![Profiles with explicit control scope and switching](profiles.png)](profiles.png) **Profiles** · Explain what a switch will change. | [![Features list with settings and switches](features.png)](features.png) **Features** · Make the next click predictable. |

The review covers Aurora-owned UI and its additions to Minecraft. It uses source and existing client captures. No live walkthrough, player study or implementation is implied. The [current design language](../../DESIGN_LANGUAGE.md) and [scale decision](../../adr/0011-aurora-menu-scale-separate-from-gui-scale.md) remain in effect.
