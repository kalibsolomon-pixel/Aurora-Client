# How Aurora carries a theme across screens

[Open the theme explorer](preview.html) · [Factory token map](tokens.json) · [Resolver](tokens.js) · [Design studies](README.md)

**Keep the two color pickers. Give the rest of the interface names.** A player picks the window tint and the accent once. The same switch, selected tab, chart line and focus ring then work in every screen. Mint is one example. The client can retain its existing indigo, the player's own colors and the theme stored in each profile.

Open the HTML file locally in this checkout. Select Factory to see a fresh install, Glacier for the original design direction, or Ember for a dark red window and neutral accent. Change either hex field, lower Opacity, or turn off Use custom colors and then turn it back on. Switch between screen examples while keeping the same choices. **Inspect tokens** lists every part in that view, shared parts and all component recipes. **Export JSON** includes all screens, the selected inputs, token values and aliases. Nothing is saved to the game.

These are static layout samples with live theme controls. The game controls pictured inside the scene are illustrations. The explorer uses the bundled font where available, simplified geometry, existing concept landscapes and browser blur. Its presets are examples for review. This proposal requires no new saved settings.

## The Aurora cut

[Open the bezel study](preview.html#bezel) in a local checkout. Start on Pulsar and switch **Edge treatment** between **Flat**, **Plain bevel** and **Aurora cut**. Look at the window from reading distance, then select any enlarged detail to inspect its recipe. Try Factory and Ember to see the same geometry with indigo and neutral accents. These finish choices are for comparison only. The export always includes the proposed facets.

The signature is a single fold of light at the upper left. Its two angled faces echo the wave in the Aurora mark. A dark reflection at the opposite corner gives the frame depth. Keep the square silhouette, the broad flat center and the same light direction across the interface. A player should see the title and the next action before noticing the cut.

| Part | Geometry in host units | How it inherits color |
|---|---|---|
| `shared.frameRim` → `frameBezel` | 2-unit rim. The fold dips 5 units inside the frame and spans the smaller of 64 units or 38% of its width. | `RIM_*` starts from the panel with a trace of the adjusted accent. `CUT_*` supplies the four faces of the fold. The brightest point stays at the upper left. |
| `shared.activeTabRim` → `tabBezel` | A 3-unit underline carries a smaller version of the fold. Keep its lower edge continuous. | The body uses the same `CUE` as the selected tab. The highlight and shade reuse the window cut. |
| `shared.primaryRim` → `actionBezel` | A 1.5-unit bevel around at most one action. On Pulsar, **Review recording** gets it and **Done** stays quiet. | Four `LIP_*` tones come from `ACTION_STRONG`. Keep the center solid and its paired text color intact. |

Leave rows, grid tiles, switches, fields, secondary buttons, in-world markers and HUD content alone. Keep the facets stationary. A glint has no interaction meaning. Preserve the visible keyboard ring, selected label and pressed feedback. At small scales, keep a continuous selection line and drop subpixel detail first.

For a native prototype, adapt [WindowBevel](../../../core/src/main/java/com/aurora/client/theme/WindowBevel.java) and the light direction in [MaterialLighting](../../../core/src/main/java/com/aurora/client/theme/MaterialLighting.java). Keep the window face recessed and the button raised. Resolve opaque facet colors when the theme changes. Apply background opacity only through `WINDOW_FILL`. Draw the rim inside existing bounds, after the glass pass and before labels and focus. Cache the geometry by size and scale. Check for clipping and shimmer over moving terrain at the player's scale and the default scale before adopting it.

## Follow a color from the picker

| Existing control | What it owns | What stays independent |
|---|---|---|
| Background Color | Panel, canvas, raised and pressed faces, wells, borders, neutral card and toolbar surfaces | Accent choice, status meanings, HUD overrides and artwork |
| Accent Color | Primary action plus its foreground, enabled switches, selected segments, cues, focus, links, chart highlights and a subtle world dim tint | The neutral material family and original content colors |
| Background Opacity | Alpha of `WINDOW_FILL` from 0 through 255. A glass surface can inherit that alpha once. | Text, focus, switch tracks, slider parts, fields, color chips and other opaque content |
| Blur Radius | Glass sampling radius, 0–10 GUI pixels | Color and density. At full opacity the window covers the blurred scene. |
| Theme enabled | Whether stored colors apply. Turning it off resolves the fixed red and graphite palette while retaining the chosen density and blur. | Stored picks survive. Turning it back on restores them. |

Factory is the effective [bundled default](../../../adapters/shared/src/client/resources/assets/aurora/defaults/3.2.0.json). Disabling Theme follows a different branch in [ThemeResolver](../../../core/src/main/java/com/aurora/client/theme/ThemeResolver.java#L19). Preserve that distinction.

| Example | Picked background | Picked accent | Window with alpha | Raised control | Primary fill | Text or thumb on primary |
|---|---|---|---|---|---|---|
| Factory | `#16171D` | `#5C6BC0` | `#16171D6B` | `#1D1F27` | `#5564BD` | `#FFFFFF` |
| Glacier | `#101722` | `#80F1DC` | `#101722E0` | `#1E2125` | `#50ECCF` | `#101116` |
| Ember | `#300D0D` | `#656565` | `#300D0DFF` | `#2B2323` | `#606060` | `#FFFFFF` |

The explorer and export use `#RRGGBB` or `#RRGGBBAA`. Java uses packed ARGB. For example, the factory window in Java is `0x6B16171D`. Picker fields take opaque RGB. The resolver also accepts signed packed config colors. Preserve the alpha-zero accent sentinel and the distinct transparent HUD override behavior.

**Why mint changes.** The game preserves the selected hue and bounds action lightness, then chooses a readable foreground. Put the exact chosen color in the picker. Put the resolved pair on controls. The earlier image studies used white thumbs in places. The token pair supersedes those pixels. On the resolved Glacier track, the dark thumb has approximately 12.79:1 contrast. It becomes white automatically on the factory track.

## The lookup every screen uses

Read a screen part, follow its component name, then read the property role. In the JSON, these are separate tables so a common treatment only needs to be defined once.

| Screen part | Component property | Role | Example use |
|---|---|---|---|
| `features.enabled`, `grid.enabled`, `hud.visible` | `toggle.on` / `toggle.onThumb` | `ACTION_STRONG` / `ON_ACCENT` | Same track and thumb in all three |
| `compact.textSize`, `profiles.controlsScope` | `segment.selected` / `segment.selectedText` | `ACTION_STRONG` / `ON_ACTION` | Active choice and legible label |
| `map.navigate`, `memory.saveRange`, `pulsar.review` | `primary.fill` / `primary.text` | `ACTION_STRONG` / `ON_ACTION` | The most important action on each surface |
| `features.features`, `memory.edit`, `pulsar.history` | `tab.indicator` | `CUE` | Active page underline |
| `crosshair.thickness`, `settings.volume` | `slider.progress` | `CUE` | Filled length remains distinct from its well |
| `hud.alignment`, `map.destination` | `guide.line` / `pin.selected` | `FOCUS` | High-contrast framing around player content |
| `memory.selection`, `pulsar.trend` | `range.outline` / `chart.primary` | `CUE` | Visible data on the relevant backing |
| `shared.frame`, `shared.input` | `window.fill` / `field.fill` | `WINDOW_FILL` / `MATERIAL_SUNKEN` | Only the window receives the opacity slider |
| `title.logo`, `crosshair.normal`, `tools.redaction` | `brand.art` / `reticle.ink` / `mask.content` | `asset.mark` / `asset.crosshair` / `asset.mask` | Preserve artwork, gameplay color and actual export pixels |

For example, `screens.features.enabled` names `toggle`. Then `recipes.toggle.onThumb` names `ON_ACCENT` and `values.ON_ACCENT` supplies the color. The ready-to-use equivalent is `components.toggle.onThumb`. All three export levels describe one resolution. An engineer changes the component recipe once. A screen can assign a different recipe only when its action or meaning differs.

### How the registry is organized

- **`inputs`** keeps the stored choices and motion preference. **`values`** contains resolved theme roles, proposed contrast adjustments, type, layout, spacing, strokes, layer order, sizes, timings and content ownership. An `asset.*` value names a provider. Never parse it as a color.
- **`recipes`** defines the common properties for each component. **`components`** expands them for the current theme. **`states`** describes interaction overlays. A base recipe supplies the resting appearance.
- **`shared`** names parts available on all screens. **`screens`** adds the specific parts for each of the ten studies plus Appearance and Tools. Repeated rows and icons share a binding across all instances. Their data supplies the label, glyph and current state.
- **Units** follow the host. Window dimensions use Aurora units. Full-screen HUD, map, title and vanilla-hosted controls use Minecraft GUI units with the existing module scale where applicable. `effect.blur` is GUI pixels. `time.*` is milliseconds. Type scales and preview share are ratios. Weights describe hierarchy within the player's font preference. `layer.*` orders passes. Keep the [existing scale boundary](../../adr/0011-aurora-menu-scale-separate-from-gui-scale.md).
- **Geometry** starts with 4, 8 and 12 units of spacing, 24-unit interactive targets and square frames. The thumb and track keep their own shape. Use the minimum hit size independently of glyph size. Wrap whole words, preserve alignment and grow rows before clipping. Fit actual content with the active font before choosing columns.

### State rules

1. Resolve the base surface and contents. Apply selected or enabled state with a thumb position, underline, check, label or shape. A focused off switch remains off.
2. On hover, use the text or outline treatment. Press uses the component's pressed role or a one-unit inset. Keep the hit region stable. A solid action always keeps its paired foreground. `ACTION_HOVER` remains available for existing code but the proposed hover cue leaves the fill alone.
3. Disabled and pending states prevent duplicate activation. Keep the explanation readable. Show errors at the field and retain invalid input for correction. Armed deletion carries the dangerous verb and a second confirmation.
4. Paint keyboard focus last inside the active layer. Use the closed ring with a dark inner casing. Keep selected state visible underneath it. A drag shows its handle and landing position. With Reduced Motion, switch and reveal durations resolve to zero and status text stays readable.
5. Preserve authored content. Game scenery, pack art, masks, item colors, map pins, replay imagery and player-selected HUD or crosshair colors keep their meaning. Use a contrasting backing or outline around them. Respect privacy filtering before layout and narration.

## Production mapping

Use [ThemeManager](../../../core/src/main/java/com/aurora/client/theme/ThemeManager.java), [UnifiedPalette](../../../core/src/main/java/com/aurora/client/theme/UnifiedPalette.java) and [ThemeToken](../../../core/src/main/java/com/aurora/client/theme/ThemeToken.java) as the native source. The browser resolver mirrors a subset for this study. The JSON is an interchange snapshot, never an extra source of player settings.

| Family | Implementation rule |
|---|---|
| Existing materials | Resolve once on change. Graphite keeps the stock palette. Custom tints use the existing lightness cap, primary-text check and minimum control lightness. Do not save a darkened panel back into the picker. |
| Proposed cues | `CUE` starts from `ACCENT_MARKER`. `FOCUS` also checks the dark casing. `EDGE` starts from the strong material border. Increase lightness until the cue clears 3:1 against the solid faces it crosses. For an action on a similar background, use the contrasting edge to retain its boundary. |
| Proposed supporting text | `LINK`, `QUIET`, `SECONDARY` and `MESSAGE_*` use the same check at 4.5:1. Keep raw semantic roles intact. Status always includes an icon or words. |
| Glass | Follow the existing glass pass before dim and content. Use `WINDOW_FILL` once and keep interactive fields opaque. These samples use solid primary actions. Existing stained surfaces keep the renderer's stained-tint helper. Never multiply the density again. |
| Busy terrain | Solid checks cannot predict glass over snow or a moving scene. Test final composited pixels. Use a local opaque label plate or dark casing when necessary, keeping the user's window alpha unchanged. Do not recolor the world or protected content. |
| Persistence | Reuse the existing [Appearance controls](../../../adapters/shared/src/client/java/com/aurora/client/screen/FeatureRegistry.java#L1592), drag throttling and final commit. Re-resolve on [profile apply](../../../core/src/main/java/com/aurora/client/config/profile/ProfileManager.java#L745), reset and Theme enable changes. Keep menu and text scale machine-scoped. |
| Performance | Resolve aliases into cached native values when the theme changes. Keep string lookups, contrast searches, JSON parsing and layout measurement out of the game render loop. |

## Verification

Run `node docs/reports/2026-12-16-ui/verify-tokens.js` from the repository root. The check verifies bundled defaults, reference coverage, paired foregrounds, reduced motion, seed independence, opacity endpoints, facet ordering and opacity, contrast on solid materials, 1,024 deterministic custom pairs and the generated snapshot. Use `--write` to regenerate [tokens.json](tokens.json) after a deliberate change.

During this review, the preview matched 28 shared color outputs from Java across 330 cases, including disabled customization and extreme inputs, with normalized blur checked separately. The additional contrast roles are proposals. The browser examples exercise composition and naming. They do not prove in-game glass contrast, narration, exact text metrics or GPU cost. Use the [capture and task matrix](evidence.md) when implementing.
