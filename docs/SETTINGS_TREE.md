# Aurora Client: settings and features tree

A guide to the feature list, settings pages and controls in Aurora, updated 2026-12-23.

## How to edit this file

- **Move anything anywhere.** Cut a line or a whole block and paste it under a different heading. Indentation shows what is inside what.
- **Rename freely.** Change the bold label to the name you want shown in game.
- **Keep the `{tags}`.** Each item ends with a tag such as `{zoomLevel}` or `{card:zoom}`. That is how I find the real setting in the code when you hand the file back. If you rename or move an item, leave its tag on it. A new item you want added can have no tag; write `{new}`.
- **Leave notes inline** with `>>` at the start of a line, e.g. `>> merge this with Hit Color`. Delete an item by striking it through (`~~like this~~`) rather than removing the line, so I know it was deliberate.
- Each item reads: **Label**: control type · default · what it does. `slider 1–8` gives the range; `toggle` is on/off; `dropdown` lists its choices; `color` is a color picker with opacity; `key` is a keybind; `button` runs an action.

---

## 1. Ways to open Aurora

- **Title screen → Aurora Settings** opens Aurora. Minecraft Options opens the game settings. Mods appears when Mod Menu is installed. Singleplayer, Multiplayer, Realms, credits and Quit stay on the title screen. Use the menu icon next to **Fullscreen** to switch to vanilla menus. Select **Aurora Style** next to **Aurora Settings** to switch back. `{entry:title}`
- **Vanilla title screen → "Aurora Settings" button**: when Custom Title is off, the button is added to the vanilla menu instead. `{entry:vanillaTitle}`
- **In game → HUD Editor (Right Shift) → "Aurora Settings" button**: there is no direct in-game key for the main screen; this is the path. `{entry:hudEditor}`
- **Mod Menu**: support exists but is dormant until a compatible Mod Menu release. `{entry:modmenu}`

---

## 2. Always on (no switch)

These run without a setting of their own, or are part of how Aurora works rather than features.

- **Fail-soft startup**: if one of Aurora's hooks cannot attach (usually a mod conflict), only the feature that needs it turns off for the session and Aurora says which; the game still starts. `{always:mixinHealth}`
- **Glass material**: the blurred-glass look of Aurora's windows and buttons. Rectangular surfaces have square corners. Background Opacity and Blur Radius control the glass. Paused for a moment when you take an F2 screenshot. `{always:glass}`
- **Aurora styling on vanilla buttons and text fields**: themed buttons on world select, multiplayer and other vanilla screens (tied to Custom Title's hook). `{always:vanillaButtonStyle}`
- **Flat item icons in Aurora screens**: item icons in Aurora's own lists are drawn flat. `{always:flatItemIcons}`
- **Numeric ping in the server list**: part of the Ping feature's hook; shows ping as a number in Multiplayer. `{always:serverListPing}`
- **Per-world cache clearing**: forgets per-entity data (health seen, pops counted) when you change worlds. `{always:worldJoinReset}`
- **Map refresh on block change**: keeps the minimap and world map current when blocks change. `{always:mapBlockRefresh}`
- **Aurora Launcher activity report**: only when started by Aurora Launcher; tells the launcher which world or server you are in so it can show Discord status. The mod itself has no Discord code. `{always:launcherBridge}`
- **Playtime tracking**: counts time in worlds for the Info HUD's Playtime row, whether or not the row is shown. `{always:playtime}`
- **Diagnostics report**: produced on demand from Settings → Diagnostics → Get support → Copy report. Nothing is sent anywhere. `{always:diagnostics}`

---

## 3. HUD items

### 3.1 HUD Editor (Right Shift, in game) `{hudEditorKey}`

- **Drag a module** to move it. Hold Alt to reach widgets under the editor buttons. `{hud:drag}`
- In Settings > World & HUD > HUD Editor, **Alignment Guides** marks nearby edges and centers on the screen and other visible modules. **Snapping** aligns a module within three GUI pixels of a match. Hold Shift after starting a drag to move freely. Both options start off and stay with this installation. `{hudEditorAlignmentGuides}` `{hudEditorSnapping}`
- **Drag a corner**: resize it (scale). `{hud:resize}`
- **Shift + left-click**: open that module's Aurora settings. `{hud:openSettings}`
- **Right-click**: hide or show the module in the editor. `{hud:visibility}`
- **Shift + right-click**: lock or unlock its position and size. `{hud:lock}`
- **X badge**: turn the module's feature off. `{hud:disable}`
- **Ctrl+Z** undoes a change. **Ctrl+Y** or **Ctrl+Shift+Z** redoes it. One drag or resize counts as one change. Up to 64 changes stay available in the current editor session.
- **Ctrl+click** selects unlocked widgets. Select at least three and press **Ctrl+X** for equal horizontal gaps or **Ctrl+V** for equal vertical gaps. The two outer edges stay fixed. Click empty space to clear the selection.
- **Ctrl+R** copies the current layout for this exact GUI width and height. The saved size follows the profile. Changing the window or GUI scale selects a matching layout if one exists, otherwise the shared layout. **Ctrl+R** again removes this size's copy and restores the shared layout. Switching sizes clears editor history.
- Press **H** in the HUD Editor to hide or show the shortcut guide. It stays out of the way while dragging or when it would cover a widget. Aurora remembers your choice across profiles and restarts. `{hudEditorGuideHidden}`
- **Reset Positions** button: clears all saved positions. `{hud:resetPositions}`
- **Aurora Settings** button: opens the main Aurora screen. `{hud:openAurora}`
- **Esc**: save the layout and leave. `{hud:exit}`

### 3.2 HUD modules

Each one is drawn only when its feature (in the Features tab) is on. Its settings live in that feature's detail screen.

| HUD module | Default position | Turned on by | Settings in |
|---|---|---|---|
| Info readout `{hud:info}` | top left | Info HUD card (off) | Mods → Info HUD |
| Performance `{hud:info_performance}` | top left | Separate Panels and Show Performance | Info HUD |
| Position `{hud:info_position}` | top center | Separate Panels and Show Position | Info HUD |
| World `{hud:info_world}` | middle left | Separate Panels and Show World | Info HUD |
| CPS counter `{hud:cps}` | middle left | CPS card (off) | Mods → CPS |
| Armor `{hud:armor}` | bottom right, by the hotbar | Armor HUD card (on) | Mods → Armor HUD |
| Reach `{hud:reach}` | top left | Reach Display card (off) | Mods → Reach Display |
| Potion effects `{hud:potion}` | top right | Potion HUD card (on) | Mods → Potion HUD |
| Ping `{hud:ping}` | top left (hidden in editor by default) | Ping card → Show Ping HUD (off) | Mods → Ping |
| Your health `{hud:health}` | bottom centre, above the armor row | Health Indicators → Show on HUD (off) | Mods → Health Indicators |
| Totem pops `{hud:totem_pop}` | top left | Totem Pop Counter card (off) | Mods → Totem Pop Counter |
| Toggle Sprint/Sneak status, combined `{hud:toggle_sprint_sneak}` | top left | Sprint & Sneak card (off) + Show Status HUD | Mods → Sprint & Sneak |
| Toggle Sprint status, separate `{hud:toggle_sprint}` | top left | HUD Display Mode = Individual | Mods → Sprint & Sneak |
| Toggle Sneak status, separate `{hud:toggle_sneak}` | top left | HUD Display Mode = Individual | Mods → Sprint & Sneak |
| Keystrokes `{hud:keystrokes}` | top left | Keystrokes card (on) | Mods → Keystrokes |
| Minimap `{hud:minimap}` | bottom right | Minimap card (off) | Mods → Minimap |

Other things drawn on the HUD that are not movable modules:

- **Crosshair** (Mods → Crosshair). `{hud:crosshair}`
- **Saturation on the food bar** (Mods → Saturation Bar). `{hud:saturation}`
- **Alert popups** (Mods → Alerts). `{hud:alerts}`
- **Hotbar bounce** on pickup (Mods → Animations → Using & Switching Items). `{hud:hotbarBounce}`

---

## 4. Aurora Settings screen

### 4.1 Screen layout

- **Features** lists the controls for each feature. Choose a name to open it or use its switch to turn it on or off. `{ui:tabMods}` `{ui:card}`
- **Settings** opens General on the first visit and remembers the most recent page until the menu closes. `{ui:tabSettings}`
- **Profiles** opens the profile manager. `{ui:profiles}`
- **Search all** opens suggestions beside the field when you type. Use Ctrl+K from any Aurora tab. In Profiles, ordinary typing searches only your profiles. Each suggestion shows a name, destination and type. Use the arrows and Enter or click a result. Returning restores the originating search. Escape closes suggestions first, then clears the text. `{ui:search}`
- Search **No Fog** for Overlays, **Hurt Cam** for Animations or **F3** for Info HUD. **CPS** finds both CPS and Keystrokes. **Ping** finds Ping, Tab List and Nametags. Related switches edit the same saved choice. Settings that depend on another switch appear when that switch is on. `{ui:aliases}`
- **Feature Categories** groups the list under eight headings. Fold one heading or use the arrows to fold or expand them all. Choose Arrange, then drag a feature or press Ctrl+Up or Ctrl+Down. Moving switches to a flat list. The Groups control can restore categories. Reset order keeps your other settings. Finish with the checkmark. `{moduleCategories}`
- **Detail pane** keeps the feature switch beside its title. Click a section to open or close it. Closed sections show examples of their controls when space allows. **Reset** restores feature defaults after confirmation. **Done** closes the menu. `{ui:detail}`

### 4.2 Feature groups and controls

| Group | Features |
|---|---|
| View & Motion | Zoom, Free Look, Sprint & Sneak, Animations |
| World | Full Bright, Overlays, Visual Effects, Block Overlay, Particles, Nametags |
| Combat | Health Indicators, Crosshair, Hitbox, Better Hitreg, Hit Color, Pulsar |
| HUD | Saturation Bar, Alerts, Armor HUD, Inventory HUD, Potion HUD, Scoreboard HUD, Vanilla HUD |
| Trackers | Info HUD, CPS, Reach Display, Ping, Totem Pop Counter, Keystrokes |
| Maps | Waypoints, Minimap, World Map |
| Items | Glint Color, Container Preview, Item Physics, Item Scale, Held Item Seam Fix |
| Chat & Media | Streamer Mode, Chat, Media Controls, Memory |

HUD previews use your current display choices and sample items or values. Change the scene to check visibility against different backgrounds. You can preview a feature while it is off.

The default shown after each card title is its card toggle in a fresh install. A card marked *combined* is on when any of its parts is on, and switching it flips every part together.

#### Zoom · on `{card:zoom}`
Narrow your view while a key is held, like a spyglass.
- **Hold Key**: key · C · hold to zoom. `{zoomKey}`
- **Zoom Level**: slider 1.5–25 (step 0.5) · 4× · how far it magnifies. `{zoomLevel}`
- **Smoothness**: slider 0–2 (step 0.1) · 0.2 · how gradually it eases in and out. `{zoomSmoothness}`
- *(Scroll wheel adjusts zoom while held; no setting.)* `{always:zoomScroll}`

#### Full Bright · off `{card:full_bright}`
Brightness past the vanilla maximum.
- **Brightness**: slider 100–1500 · 500%. `{fullBrightGamma}`

#### Visual Effects · off `{card:visual_effects}`
The master switch pauses both effects and keeps your values. `{visualEffectsEnabled}`
- **Motion Blur** blurs the world only, from off to 85%. `{motionBlurStrength}`
- **Blur Type** controls how movement looks. Changing it keeps your strength setting. `{motionBlurType}`
  - **Classic** (default) leaves fading trails. Higher intensity makes them last longer.
  - **Directional** blurs only camera turns. Higher intensity spreads the blur farther along each turn.
  - **Frame Blend** mixes in more of the previous frame as intensity rises. At 85% the two frames have equal weight.
  - **Natural** smooths motion over a longer interval at higher intensity. Trails fade faster at high-contrast edges.
  - **Hybrid** widens the blur on turns and lengthens trails as intensity rises. Trails stay shorter than Classic.
- **Keep Hands Sharp** (off by default) excludes both first-person hands and held items from all five blur types. Color Saturation still applies to them. `{motionBlurKeepHandsSharp}`
- **Color Saturation** ranges from grayscale to double saturation. `{colorSaturation}`

#### Overlays · off `{card:overlays}`
Pause all overrides without resetting them. `{overlaysEnabled}`
- *Fire Overlay*
  - **Hide Fire** hides first-person flames. `{fireOverlayHide}`
  - **Fire Height** moves the flames up or down. `{fireOverlayHeight}`
  - **Fire Opacity** adjusts how much you can see through the flames. `{fireOverlayOpacity}`
- *Shields*
  - **Custom Shield Position**: toggle · off · moves your first-person shield. `{shieldTweaksEnabled}`
  - **Shield Style**: dropdown Vanilla / Lowered / Side / Compact · Side. `{shieldStyle}`
  - **Shield Status Tint**: toggle · off · shows the held shield’s actual cooldown in first and third person. Banner designs stay visible. `{shieldStatusEnabled}`
  - **Fade to Ready** · on · blends both color and opacity as the cooldown runs out. Turn off for two fixed colors. `{shieldStatusFade}`
  - **Highlight Rim** · on · keeps the wood grain visible with a lighter tint inside the rim. `{shieldStatusHighlightRim}`
  - **Other Players’ Shields** · off · assumes ready unless a nearby shield disable sound can be matched to the player. The five-second estimate can be wrong if sounds are missing or the server changes cooldowns. `{shieldStatusShowOthers}`
  - **Available Color**: color · green, 40% opacity. `{shieldStatusAvailableColor}`
  - **Disabled Color**: color · red, 40% opacity · shown after an axe disables your shield. `{shieldStatusDisabledColor}`
- *Fog & Clarity*
  - **Distance Fog** lets you adjust how far away fog starts. `{noFogEnabled}`
  - **Fog Distance** ranges from 1× to 20× within your render distance. `{fogDistanceMultiplier}`
  - **Underwater Clarity** enables a custom underwater fog distance. It starts off. `{underwaterClarityEnabled}`
  - **Underwater View Distance**: slider 1–20 (step 1) · 8×. `{underwaterFogMultiplier}`
  - **Lava Clarity** enables a custom lava fog distance. It starts off. `{lavaClarityEnabled}`
  - **Lava View Distance**: slider 1–50 (step 1) · 8×. `{lavaFogMultiplier}`
- *Time & Weather*
  - **Custom Time** and **Time of Day** change the time you see locally. `{localTimeEnabled}` `{localTimeTicks}`
  - **Custom Weather** and **Weather** change the weather you see locally. `{localWeatherEnabled}` `{localWeatherMode}`
- *Sky & Weather* opens from Overlays or World & HUD. The Night preview shows your selected aurora even when Overlays is off. Turning on Overlays also activates your saved fire, shield, clarity and time overrides.
  - **Sky Style** offers Vanilla, Clear Day, Sunset, Aurora Sky and Custom Color. **Custom Sky Color** appears for Custom Color. Search for **Skybox** or **Northern Lights** to jump here. `{customSkyMode}` `{customSkyColor}`
  - **Aurora Sky** previews the lights at night. **Night Only** follows dusk and dawn, including Custom Time. Turn it off for a permanent night sky without changing world lighting. Existing Aurora Night presets keep the all-day schedule. `{customSkyNightOnly}`
  - **Palette** offers Boreal, Glacier and Violet. **Sky Quality** draws one curtain on Low, two with fine rays on High (default), or three with extra detail on Ultra. Aurora Sky caches the moving curtains in a sky dome and crossfades them smoothly over time, keeping higher quality crisp without re-evaluating every screen pixel. Active Iris shader packs keep control of the sky. `{customSkyPalette}` `{customSkyQuality}`
  - **Aurora Glow** and **Drift Speed** run from 0 to 200%. Zero speed or Reduced Motion freezes the lights. `{customSkyBrightness}` `{customSkySpeed}`
- *Sun, Moon & Stars*
  - **Show Sun**, **Show Moon** and **Show Stars** work independently. `{customSkyShowSun}` `{customSkyShowMoon}` `{customSkyShowStars}`
  - **Star Brightness** adjusts the intensity of stars. `{customSkyStarBrightness}`
  - **Hide Dark Void** hides the dark lower sky. `{customSkyHideVoid}`

#### Health Indicators · off · combined `{card:player_health}`
Health shown above mobs (and optionally players), and your own on the HUD; each part has its own switch. Named Entity Health until 2026-11-18.
- *Above Entities*
  - **Show Above Entities**: toggle · off. `{playerHealthIndicators}`
  - **Display Mode**: dropdown Number / Hearts · Number · Hearts is vanilla's heart bar: its sprites, containers, absorption, damage blink and low-health jiggle. `{playerHealthDisplayMode}`
  - **Only Attacked**: toggle · off · only entities you have hit. `{playerHealthOnlyAttacked}`
  - **Show Players**: toggle · off · include other players. `{playerHealthShowPlayers}`
- *Your Health HUD*
  - **Show on HUD**: toggle · off · your health to two decimals (20.00), absorption added to the same number (28.00 after a golden apple), a draggable HUD module; works without the labels above entities. `{playerHealthHudEnabled}`
  - **Text Color**: color · HUD default. `{playerHealthHudTextColor}`
  - **Background**: dropdown None / Solid · None. `{playerHealthHudBgMode}`
  - **Background Color**: color · 50% black. `{playerHealthHudBgColor}`

#### Free Look · off `{card:free_look}`
Look around without turning your character.
- **Hold Key**: key · X. `{freeLookKey}`
- **Camera Sensitivity**: slider 0.1–3 · 1.0. `{freeLookSensitivity}`

#### Saturation Bar · on `{card:saturation_bar}`
Shows hidden saturation on the food bar. No other settings.

#### Block Overlay · on `{card:block_overlay}`
Restyles the outline of the block you are looking at.
- **Show Outline**: toggle · on. `{blockOverlayOutlineEnabled}`
- **Outline Color**: color · black. `{blockOverlayOutlineColor}`
- **Outline Width**: slider 1–6 · 2. `{blockOverlayLineWidth}`
- **Show Fill**: toggle · off. `{blockOverlayFillEnabled}`
- **Fill Color**: color · white, 25% opacity. `{blockOverlayFillColor}`
- **Color Mode**: dropdown Solid / Rainbow · Solid. `{blockOverlayMode}`
- **Rainbow Speed**: slider 0.25–10 (step 0.25) · 1. `{blockOverlayRainbowSpeed}`

#### Sprint & Sneak · off `{card:toggle_sprint_sneak}`
Press once to sprint or sneak instead of holding. The sprint toggle, this card's or vanilla's Sprint: Toggle (which works with the card off), is remembered across worlds, servers, respawns and restarts.
- **Text Color**: color · white · HUD text. `{toggleSprintSneakTextColor}`
- **Toggle Sprint Key**: key · Left Ctrl. `{toggleSprintKey}`
- **Toggle Sneak Key**: key · unbound. `{toggleSneakKey}`
- **Show Status HUD**: toggle · on. `{toggleSprintSneakHudEnabled}`
- **Display Mode**: dropdown Both / Individual / Bracketed Text · Both. `{toggleSprintSneakDisplayMode}`
- **Background**: dropdown None / Solid · None. `{sprintHudBgMode}` *(VANILLA folded to Solid; see Armor HUD.)*
- **Background Color**: color · black, 50%. `{sprintHudBgColor}`

#### Alerts · off · combined `{card:alerts}`
Warnings for expiring effects and low durability, shown as two HUD modules (Armor Alert, Potion Alert) instead of a shared popup.
- *Triggers*
  - **Armor Durability Alert**: toggle · off. `{armorAlertEnabled}`
  - **Include Held Tools**: toggle · off. `{toolDurabilityAlertEnabled}`
  - **Armor Alert Below**: slider 1–100 · 10%. `{armorAlertThresholdPct}`
  - **Effect Expiry Alert**: toggle · off · master for this section. `{effectExpiryAlertEnabled}`
  - **Warn Before Expiry**: slider 1–60 · 10. `{effectExpiryThresholdSeconds}`
- *Tracked Effects*
  - **Effect list**: search and add the effects that should alert · empty. `{effectExpiryIncludedEffects}`
- *HUD Appearance*
  - **Show Armor Alert HUD**: toggle · off · the Armor Alert row in the HUD editor, one row per latched low-durability item. `{armorAlertHudEnabled}`
  - **Armor Background**: dropdown None / Solid · None. `{armorAlertBgMode}`
  - **Armor Background Color**: color · black, 50%. `{armorAlertBgColor}`
  - **Armor Text Color**: color · HUD default. `{armorAlertTextColor}`
  - **Show Potion Alert HUD**: toggle · off · the Potion Alert row in the HUD editor, one row per latched effect with its sprite, name and seconds left. `{effectExpiryHudEnabled}`
  - **Potion Background**: dropdown None / Solid · None. `{effectExpiryBgMode}`
  - **Potion Background Color**: color · black, 50%. `{effectExpiryBgColor}`
  - **Potion Text Color**: color · HUD default. `{effectExpiryTextColor}`
- *Sound*
  - **Play Sound**: toggle · on. `{armorAlertSound}`
  - **Sound Choice**: dropdown Pling / Experience Orb / Bell / Armor Equip / Anvil Land / Note Bass · Pling. `{armorAlertSoundChoice}`
  - **Test Sound**: button · plays the chosen sound. `{action:alertTestSound}`

#### Crosshair · on `{card:crosshair}`
Replaces the crosshair. **Edit** (Normal crosshair / Reach Indicator) picks which one the preview shows and the rows below change; it is not saved. *Both crosshairs* stays in place. Items joined with ` | ` share one row, half the width each (a narrow card stacks them).
- *Normal crosshair*
  - **Style**: choices Cross / Dot / Circle / Square / Custom · Dot. `{crosshairStyle}`
  - **Color**: color · white. `{crosshairColor}`
  - **Size**: slider 1–20 · 2. `{crosshairSize}`
  - **Thickness**: slider 1–6 · 1 · hidden for Custom. `{crosshairThickness}` | **Gap**: slider 0–10 · 0 · hidden for Custom. `{crosshairGap}`
  - **Normal pattern**: pixel editor, shown only for Custom · vanilla 15×15 cross. `{crosshairCustomPixels}`
- *Reach Indicator* (disabled while its switch is off)
  - **Reach Indicator**: toggle · off · replaces the crosshair when a target is in reach. `{crosshairIndicatorEnabled}`
  - **Style**: choices (same five) · Custom. `{crosshairIndicatorStyle}`
  - **Color**: color · red, about 50%. `{crosshairIndicatorColor}`
  - **Size**: slider 1–20 · 4. `{crosshairIndicatorSize}`
  - **Thickness**: slider 1–6 · 1 · hidden for Custom. `{crosshairIndicatorThickness}` | **Gap**: slider 0–10 · 0 · hidden for Custom. `{crosshairIndicatorGap}`
  - **Reach Indicator pattern**: pixel editor, shown only for Custom while the switch is on. `{crosshairIndicatorCustomPixels}`
- *Both crosshairs*
  - **Vanilla Blending**: toggle · off · inverts what is behind the crosshair, like vanilla's. `{crosshairVanillaBlend}`
  - **Attack Cooldown**: toggle · on · vanilla's attack cooldown under the crosshair. `{crosshairAttackIndicatorEnabled}`
  - **Cooldown Size**: slider 25–300 · 100% · shown while Attack Cooldown is on. `{crosshairAttackIndicatorSize}`

#### Hitbox · on · combined `{card:hitbox}`
Choose an entity group to edit its Normal and Targeted styles. Press **B** to toggle all hitboxes without changing the group settings.

- **Show normally** controls whether untargeted entities have a hitbox.
- **Target style** can use a custom style, reuse Normal or hide the entity Minecraft picks under your crosshair.
- Each style has an outline color, line width, eye-level line, look direction and look length.
- **Fill** is off by default. **Fill color** sets its color and opacity independently of the outline.
- **Change in reach** switches to **In-reach color** when the nearest point of the box is within your attack range, even if you're aiming elsewhere. This measures distance only. It doesn't check for obstacles. The selected style controls both colors.

To highlight nearby players only, set Normal fill opacity to zero, enable **Change in reach**, choose a visible **In-reach color**, and set **Target style** to **Use normal**.

#### Better Hitreg · off `{card:better_hitreg}`
Plays your hit feedback after a latency you choose. Original project by Jass.
- *Hitreg*
  - **Predict hit feedback**: toggle · on · the original mod's master switch. `{hitregCustomHitreg}`
  - **Feedback delay**: slider 0–300 · 0. `{hitregDelayMs}`
  - **Safe Regs Only**: toggle · on · only when the hit very likely registers. `{hitregSafeRegsOnly}`
  - **Ignore Shield Holders**: toggle · off. `{hitregIgnoreShieldHolders}`

#### Hit Color · on `{card:hit_color}`
Recolors the damage flash.
- **Flash Color**: color · red, 40%. `{hitColor}`
- **Flash Length**: slider · 10 (1–10). `{hitColorFlashTicks}`
- **Tint Armor**: toggle · on. `{hitColorTintArmor}`
- **Tint Armor Trims**: toggle · on · needs Tint Armor. `{hitColorTintArmorTrims}`

#### Glint Color · on `{card:glint_color}`
Recolors the enchantment glint.
- **Glint Color**: color · black. `{glintColor}`
- **Alternative Glint**: toggle · on · lets dark colors show as moving shadow. `{glintColorAlternative}`
- **Intensity**: slider 0–100 · 67%. `{glintColorIntensity}`
- **Tint Armor**: toggle · on. `{glintColorTintArmor}`

#### Info HUD · off `{card:info_module}`
Use the main switch to pause all panels. **Separate Panels** lets you move and resize each group in the HUD Editor. Turn it off for one readout in the original position. Group switches keep your row selections. `{infoEnabled}` `{infoSplit}`

- **Apply Preset** selects readings while keeping your layout, colors and row order. Default shows FPS. PvP adds frame time and direction. Survival includes position and world readings. Performance shows hardware and frame data. Debug selects all readings. Manual changes can show Custom.
- **Info HUD Key** toggles the display and starts unbound. Assign a key to reveal **Hold to Show**, which displays an enabled Info HUD only while the key is down. `{infoKey}` `{infoHold}`
- **Compact Labels** shortens the labels in all three groups. `{infoCompact}`
- **Row order** lets you drag readings, use their up and down buttons or press Ctrl+Up or Ctrl+Down. Hidden readings keep their place. **Move to Top** remains a shortcut. Reset restores that entire group's original order. `{infoPerformanceOrder}` `{infoPositionOrder}` `{infoWorldOrder}`
- **Panel Colors** appears in split mode. Turn it on to replace the shared appearance with individual text colors, background modes and fills. `{infoPanelStyles}`
  - Performance uses `{infoPerformanceColor}` `{infoPerformanceBgMode}` `{infoPerformanceBgColor}`.
  - Position uses `{infoPositionColor}` `{infoPositionBgMode}` `{infoPositionBgColor}`.
  - World uses `{infoWorldColor}` `{infoWorldBgMode}` `{infoWorldBgColor}`.
- **Performance** groups frame and hardware readings. `{infoPerformance}`
  - **Frames** shows FPS, average frame time and a graph of the last 60 frames. `{showFps}` `{infoShowFrameTime}` `{infoFrameGraph}`
  - **Hardware** shows CPU usage, GPU frame time and Java heap memory. `{infoShowCpu}` `{infoShowGpu}` `{infoShowMemory}`
- **Position** groups location and chunks. Streamer Mode hides coordinates in both layouts. `{infoPosition}`
  - **Location** shows XYZ, facing with yaw and height relative to sea level. `{showCoords}` `{infoShowFacing}` `{infoShowYRelSea}`
  - **Chunks** shows chunk coordinates and your block position inside that chunk. `{infoShowChunkCoords}` `{infoShowChunkLocal}`
- **World** groups environmental readings and time played. `{infoWorld}`
  - **Environment** shows biome, light and dimension. `{infoShowBiome}` `{infoShowLightAtFeet}` `{infoShowDimension}`
  - **Playtime** offers Off, World and Total. `{infoShowPlaytime}` `{infoPlaytimePerWorld}`

- *Appearance*
  - **Text Color**: color · orange. `{infoModuleTextColor}`
  - **Background**: dropdown None / Solid · None. `{infoBgMode}` *(VANILLA folded to Solid; see Armor HUD.)*
  - **Background Color**: color · black, 50%. `{infoBgColor}`

#### CPS · off `{card:cps}`
The main switch controls the standalone counter. **CPS in Keystrokes** edits the same choice as Keystrokes.
- **Text Color**: color · HUD default. `{cpsTextColor}`
- **Background**: dropdown · None. `{cpsBgMode}`
- **Background Color**: color · black, 50%. `{cpsBgColor}`

#### Armor HUD · on `{card:armor_hud}`
Your armor — and optionally your hands — and its durability. Slots are always square: a readout too wide for its slot is drawn smaller. It grows away from the screen centre along its layout (beside the hotbar, extra pieces extend outward); its position places a full four-piece set.
- **Text Color**: color · white. `{armorHudTextColor}`
- **Durability Format**: dropdown Remaining / Remaining of Max / Percentage / None · Remaining. `{armorDurabilityFormat}`
- **Durability Bars**: toggle · on (since 2026-11-14). `{armorShowDurabilityBars}`
- **Horizontal Layout**: toggle · on. `{armorHorizontal}`
- **Show Main Hand**: toggle · off · the main hand in the strip when it holds something. `{armorHudShowMainHand}`
- **Show Off Hand**: toggle · off · the off hand in the strip when it holds something. `{armorHudShowOffHand}`
- **Background**: dropdown None / Solid / Vanilla · Vanilla. The Vanilla strip sits behind the items only. Durability numbers use the HUD text shadow without a separate background. `{armorHudBgMode}`
- **Background Color**: color · black, 50%. `{armorHudBgColor}`

#### Inventory HUD · off `{card:inventory_hud}`
- *Display & Layout* lets you include the hotbar, use compact spacing, show stack counts and hide an empty inventory. **Open HUD Editor** lets you place the panel.
- *Appearance* controls the background and its color.

#### Reach Display · off `{card:reach_display}`
Distance of your last hit.
- **Text Color**: color · HUD default. `{reachDisplayTextColor}`
- **Background**: dropdown · None. `{reachBgMode}`
- **Background Color**: color · black, 50%. `{reachBgColor}`

#### Potion HUD · on `{card:potion_hud}`
Active effects with timers (replaces vanilla's effect icons). It grows from the screen edge toward the centre, the first effect nearest the edge, and wraps into a new line nearer the centre (a new row when Condensed, a new column otherwise).
- **Text Color**: color · white. `{potionHudTextColor}`
- **Background**: dropdown · Vanilla (vanilla's status-effect container behind each icon; VANILLA is offered only here and on Armor HUD). `{potionBgMode}`
- **Vanilla Layout**: segmented Standard / Condensed · Standard; Vanilla background only. Standard lists names and timers beside the icons; Condensed is a vanilla-style row with the time in each container's corner (4m, then 59s). `{potionVanillaLayout}`
- **Effects per Line**: slider 1–12 · 6 · effects before the list wraps; also capped to what fits on screen. `{potionMaxPerLine}`
- **Background Color**: color · black, 50%. `{potionBgColor}`

#### Nametags · on `{card:nametags}`

The switch controls local nametag styling, player details and logo display. Turning it off keeps your choices and leaves Streamer Mode and logo sharing alone. Reset restores local defaults. Reset sharing on its own row. `{nametagsEnabled}`

- **Appearance** includes Show Own Nametag in third person, Text Shadow and Custom Background, all off by default. Background Opacity starts at 25% and Nametag Scale at 1×. `{nametagStyleShowSelf}` `{nametagStyleTextShadow}` `{nametagStyleCustomBackground}` `{nametagStyleBgOpacity}` `{nametagStyleScale}`
- **Ping on Nametags** and **Show Totem Pops** add details to other players' names. Both start off and work independently of the HUD counters. `{nametagPingEnabled}` `{nametagTotemPopsEnabled}`
- **Show Aurora Logo** displays shared logos beside nametags and in the tab list. On by default. Only players loaded in your world have badge data. Streamer Mode hides the logo when it masks a name. `{nametagAuroraLogo}`
- **Share Aurora Logo** identifies Aurora to the server at login and shares a badge through skin settings. On by default across profiles. The badge updates at the next Minecraft settings sync. Reconnect to update the login brand too. `{shareAuroraLogo}`

#### Streamer Mode · off `{card:streamer_mode}`

Hide identifying details on your screen. Your privacy choices stay local when sharing profiles. `{streamerModeEnabled}`

- **Your Privacy** includes Hide Own Name, Own Alias, Hide Own Skin, Hide Server Address and Hide Coordinates.
- **Other Players** includes Hide Opponent Names, Opponent Nametag, Number Opponents, Custom Opponent Color and Opponent Tag Color.

#### Ping · off · combined `{card:ping}`
The main switch controls the standalone HUD. **Ping on Nametags** and **Ping in Tab List** are independent and stay synchronized with Nametags and Tab List.
- **Text Color**: color · follows latency (green, yellow, red) until set. `{pingHudTextColor}`
- **Background**: dropdown None / Solid · None. `{pingHudBgMode}`
- **Background Color**: color · 50% black. `{pingHudBgColor}`
- **Ping HUD**: card switch · off. `{pingHudEnabled}`
- **Ping in Tab List**: toggle · off. `{tabPingEnabled}`

#### Totem Pop Counter · off `{card:totem_pop}`
Counts totem pops.
- **Text Color**: color · HUD default. `{totemPopTextColor}`
- **Reset Counter Key**: key · K. `{totemResetKey}`
- **Show Other Players**: toggle · off. `{totemShowOthers}`
- **Max Other Players**: slider 1–10 · 3. `{totemTopOthers}`
- **Reset on Death**: toggle · on. `{totemResetOnDeath}`
- **Background**: dropdown · None. `{totemPopBgMode}`
- **Background Color**: color · black, 50%. `{totemPopBgColor}`
- **Reset Now**: button · clears all counts. `{action:totemResetNow}`

#### Waypoints · off `{card:waypoints}`
Markers in the world, plus automatic death waypoints.
- *Actions & Keybinds*
  - **Manage Waypoints…**: button · opens the Waypoint Manager. `{action:waypointManager}`
    - *Waypoint Manager screen* — Drop Waypoint marks your position. Ctrl+F searches by name, group, dimension or description. Escape cancels an inline rename first, then clears the search, clears group and dimension filters, and finally closes the manager. Each row has Copy, Edit and Delete. In Edit, Enter in a field saves, while Enter on a button activates it. Resizing keeps your draft, even with incomplete coordinates. `{screen:waypointManager}`
    - Select a folder to narrow the list. **Hide on all maps** and **Show on all maps** change visibility across worlds. **Rename folder** shows the affected counts. Choose **This world** or **All worlds** before confirming. Existing folders cannot be merged. Assign a folder in the waypoint editor.
  - **Drop at Current Position**: button. `{action:waypointDrop}`
  - **Drop Key**: key · unbound. `{waypointDropKey}`
  - **Open Manager Key**: key · unbound. `{waypointManagerKey}`
- *Display & Limits*
  - **Display Style**: dropdown Beam / Block / Both · Beam. `{waypointDisplay}`
  - **Beam Width**: slider 0.1–1 · 0.3. `{waypointBeamWidth}`
  - **Block Highlight Radius**: slider 0–4 · 0. `{waypointBlockRadius}`
  - **Block Outline** sets one outline color. Reset to follow each waypoint. `{waypointBlockOutlineColorOverride}`
  - **Show Label**: toggle · on. `{waypointShowLabel}`
  - **Label Scale**: slider 0.5–2.5 · 1. `{waypointLabelScale}`
  - **Visible Marker Limit**: slider 8–128 · 64. `{waypointMaxVisible}`
  - **World Beam Limit**: slider 1–64 · 16. `{waypointWorldMarkerLimit}`
  - **In-World Range**: slider 64–30000 · 10000. `{waypointMaxDistance}`
- *Death Waypoints*
  - **Death Waypoint**: toggle · on. `{deathWaypointEnabled}`
  - **Replace Previous Death**: toggle · on. `{deathWaypointReplacesPrevious}`
  - **Max Death Waypoints**: slider 1–20 · 3. `{deathWaypointMaxCount}`
    - With replacement off, the next death removes the oldest death markers beyond the limit.
      Manually placed waypoints stay where they are. If a removed marker was your destination,
      navigation stops in that world.
  - **Death Waypoint Color**: color · red. `{deathWaypointColor}`

#### Container Preview · on `{card:container_preview}`
Preview container items as a grid. **Other Containers** shows data stored on carried blocks with up to six rows. `{containerPreviewOtherBlocks}`
- **Shulker Boxes**: toggle · on. `{containerPreviewShulker}`
- **Ender Chest**: toggle · on. `{containerPreviewEnderChest}`
- **Show Stack Counts**: toggle · on. `{containerPreviewShowCounts}`

#### Item Physics · on `{card:item_physics}`
Dropped items lie flat and tumble.
- **Lie Flat on Ground**: toggle · on. `{itemPhysicsFlatOnGround}`
- **Air Tumble Strength**: slider 0–2 · 1. `{itemPhysicsTumbleStrength}`

#### Particles · on `{card:particles}`
Search by particle name. **Totem of Undying** now owns the whole particle scale. Older settings combine once on load. If Particles was disabled, the migrated size takes effect when enabled.
- **Particle list**: one card per vanilla particle type: name, a summary line (Vanilla look / Size 75% / Tinted / Hidden), an On/Off switch for visibility and a chevron. Defaults: Enchanted Hit hidden and 22%; Crit 75%. `{particleVisibility}`
  - *Card → particle screen*: **Visible** toggle, **Scale** 0–150%, **Color Overlay**; Reset clears only that particle. `{particleScale}` `{particleColor}`

#### Item Scale · off `{card:item_scale}`
Size, rotation and position of held items.
- **Main-Hand Default Scale**: slider 50–150% · 100%. `{mainHandDefaultScale}`
- **Off-Hand Default Scale**: slider 50–150% · 100%. `{offHandDefaultScale}`
- **Per-item overrides**: search an item, "+" to add; each has scale, X/Y/Z position, pitch, yaw, roll. Defaults: Golden Apple 80%, Totem of Undying 75%. `{itemScales}`

#### Held Item Seam Fix · on `{card:held_item_seams}`
Hides hairline seams on held items.
- **Fix Strength**: slider 0–50 (thousandths) · 1. `{heldItemInflation}`

#### Animations · on `{card:animations}`
These controls change only how the game looks. The factory settings match **Vanilla**.

- **Player preview** shows an isolated model. Move the pointer across it to turn the model. Choose a movement or item action and compare **Current** settings with the full **Preview** pose. Try **Eat food**, **Drink**, **Eat stew**, **Brush** or **Goat horn** to see the item motions. In a world the model can also show held items. Previewing never changes a setting.
- **Preset** applies Vanilla, Classic PvP or Immersive. Classic PvP uses a legacy swing arc, compact eating, shorter hand motion, classic blocking and camera changes. Immersive adds detailed first-person meals, brushing and goat horn use, and enables the third-person options. Manual edits show **Custom** when no preset matches. Profiles store the individual settings.

- *Hands & Hotbar*
  - **Swing Style** selects Vanilla or Classic 1.8 independently of timing. `{swingStyle}`
  - **Swing Curve** defaults to Linear. Quick Strike accelerates early and eases back to rest. Heavy Strike builds up to a late strike. Sine, Smoothstep, Quartic, Quintic, Cubic Out and Quartic Out are also available. Curves affect first-person visuals only. `{swingAnimationCurve}`
  - **Hand Sway**: slider 0–100% · 100%. View-lag sway kept when turning. `{animHandSway}`
  - **Block Pose**: segmented Vanilla / Classic · Vanilla. Non-shield items in a blocking use. `{animBlockStyle}`
  - **Block-Hit Swing**: toggle · off. `{animBlockHitSwing}`
  - **Skip Hand Dip**: toggle group After Use / On Cooldown · both off. `{animNoUseDip}` `{animNoCooldownDip}`
  - **Re-equip On**: segmented Item Change / Slot Change · Item Change. `{animReequip}`
  - **Hotbar Bounce**: toggle · off. `{hotbarBounceEnabled}`
- *Eating & Item Use*: each view has its own control. First person is what you see in your own hands. Third person covers other players and your own model in third person.
  - **First-Person Eating**: segmented Vanilla / Compact / Detailed · Vanilla. Compact keeps food and drinks low with a gentle bob. Detailed draws food inward and up for each bite, with separate motions for drinks and bowls. `{animEatStyle}`
  - **Third-Person Eating**: segmented Vanilla / Classic / Detailed · Vanilla. Classic raises food to the mouth. Detailed adds bite and sip motion and supports bowls with a free hand. `{animConsumePose}` `{animDetailedConsume}`
  - **Brushing** and **Goat Horn**: toggle groups First person / Third person · all off. When Not Enough Animations handles third person, only first person is editable. `{animFirstPersonBrush}` `{animBrush}` `{animFirstPersonGoatHorn}` `{animGoatHorn}`
- *Camera & Body*
  - **View Bob Amplitude**: slider 0–200% · 100%. `{viewBobAmplitude}`
  - **Classic Damage Tilt**: toggle · off · the hurt roll always rolls one way, as in 1.8. `{damageTiltEnabled}`
  - **Damage Tilt Strength**: slider 0–100% · 100% · overrides Minecraft's Damage Tilt slider while Animations and Classic Damage Tilt are on, even if Minecraft's slider is at zero. `{damageTiltStrength}`
  - **Player Models**: toggle group 1.8 Backwards Walk (every player) / 1.8 Sneak (your own model) · both off. `{animRetroBackwardsWalk}` `{animClassicSneak}`
- *Third Person* — Aurora includes these poses and credits [Not Enough Animations](https://github.com/tr7zw/NotEnoughAnimations) for inspiration below the toggles. If you install that mod separately, it takes over the poses and Aurora hides the preview.
  - **Sprinting**, **Swimming** and **Elytra Gliding** are off by default. Try the Immersive preset or enable them individually. `{animSprint}` `{animSwim}` `{animGlide}`
  - **Bow & Crossbow** · off. Track draw and charge progress in either hand. `{animArchery}`
  - **Map Reading** · off. Hold a map with both hands when the other hand is empty. `{animMapReading}`
  - **Boat Rowing** · off. The driver follows the two paddles independently. `{animRowing}`
  - **Ladder Climbing** · off. Move hands and feet with vertical travel. `{animLadder}`
  - **Shield Tracking** · off. Raised shields follow the player's gaze farther to the side. The blocking angle stays the same. `{animShieldTracking}`
  - **Crawling** · off. Alternate arms and legs on dry land. Swimming in water stays the same. `{animCrawl}`

#### Keystrokes · on `{card:keystrokes}`
Shows your key and mouse presses.
- **Key Style**: dropdown · Flat (default: the legend on a flat coloured face, no outline or depth, the colour swaps to the accent while pressed) or 3D Keycap (sculpted Cherry profile). Saved Translucent values load as Flat. `{keystrokesKeyStyle}`
- **Text Color**: color · theme text color. `{keystrokesTextColor}`
- **Show WASD Keys**: toggle · on. `{keystrokesShowMovement}`
- **Show Mouse Buttons**: toggle · on. `{keystrokesShowMouse}`
- **Show Middle Mouse**: toggle · off. `{keystrokesShowMiddleMouse}`
- **CPS in Keystrokes**: toggle · off. `{keystrokesShowCps}`
- **Show Spacebar**: toggle · on. `{keystrokesShowSpacebar}`
- **Show Sneak/Sprint**: toggle · off. `{keystrokesShowExtra}`
- **Extra Keys**: key list · none · "+ Add Key". `{keystrokesExtraKeys}`
- **Accent Color**: color · color of a pressed key. `{keystrokesAccentColor}`
- **Panel Opacity**: slider 0–100% · 0%. `{keystrokesBgOpacity}`
- **Scale**: slider · about 1.29 (same as resizing in the HUD Editor). `{hud:keystrokes.scale}`
- **Background**: dropdown · Solid. `{keystrokesBgMode}`
- **Background Color**: color · near-black. `{keystrokesBgColor}`

#### Minimap · off `{card:minimap}`
Top-down map in a HUD corner.
- *Map & Size*
  - **Toggle Key**: key · unbound · show/hide the minimap. `{minimapToggleKey}`
  - **Size**: slider 64–256 · 128. `{minimapSize}`
  - **Zoom (blocks across)**: slider 16–256 · 100. `{minimapZoom}`
  - **Circular**: toggle · off. `{minimapCircular}`
  - **Rotate with Player**: toggle · off. `{minimapRotateWithPlayer}`
- *Overlays & Entities*
  - **Show Waypoints**: toggle · on. `{minimapShowWaypoints}`
  - **Waypoint Distance**: toggle · off. `{minimapShowWaypointDistance}`
  - **Show Entities**: toggle · off. `{minimapShowEntities}`
  - **Show Hostile Mobs**: toggle · off. `{minimapShowHostiles}`
  - **Show Passive Mobs**: toggle · off. `{minimapShowPassives}`
  - **Show Players**: toggle · off. `{minimapShowPlayers}`
  - **Show Self Arrow**: toggle · on. `{minimapShowSelfArrow}`
  - **Show Compass**: toggle · on. `{minimapShowCompass}`
  - **Show Coordinates**: toggle · on. `{minimapShowCoords}`
  - **Show Biome**: toggle · off. `{minimapShowBiome}`
- *Terrain & Colors*
  - **Show Terrain**: toggle · on. `{minimapShowTerrain}`
  - **Map Backdrop** keeps a dark background when terrain is hidden. `{minimapBgMode}`
  - **Terrain Opacity**: slider 0–100% · 100%. `{minimapTerrainAlpha}`
  - **Border Color**: color · follows theme accent. `{minimapBorderColor}`
  - **Coordinate Text Color**: color · white. `{minimapCoordColor}`

#### Scoreboard HUD · off `{card:scoreboard}`
- *Appearance & Layout* lets you set the scale, text color and background of the scoreboard sidebar. Choose **Open HUD Editor** to move it.

#### Vanilla HUD · off `{card:vanilla_hud}`
- *Visibility* controls the boss bar, action bar, titles, subtitles, toasts and advancements.
- *Layout* opens the HUD Editor to reposition supported elements.

#### World Map · off `{card:world_map}`
Full-screen map of explored terrain.
- *Map*
  - **Open World Map**: button · needs a world loaded and the feature on. `{action:openWorldMap}`
    - *World Map screen* supports dragging to pan, scrolling to zoom and switching dimensions. Only markers in view count toward the limit. Click a marker to edit it. `{screen:worldMap}`
    - Enter X and Z to jump to a location. Resizing keeps your draft. Outside the text field, press the World Map shortcut again to close the map.
  - **Waypoint Names**: toggle · on. `{worldMapShowWaypointNames}`
  - **Open Key**: key · Y. `{worldMapKey}`
  - **Minimap Settings**: link to the Minimap detail screen. `{link:minimap}`
  - **Waypoint Settings**: link to the Waypoints detail screen. `{link:waypoints}`
- *Performance & Data*
  - **Capture Speed**: slider 1–8 · 2 chunks per tick. `{worldMapCaptureBudget}`
  - **Region Cache**: slider 8–192 · 64 tiles. `{worldMapCacheRegions}`
  - **Import Old Map Data**: opens "Mapping data": copy legacy terrain / copy legacy waypoints. `{screen:mappingData}`

#### Chat · off `{card:chat}`
- *Formatting* groups Compact Duplicates, timestamps and player heads.
- *Search, Copy & Peek* controls in-chat search, copying messages and the key to peek at chat while moving.
- *History* sets the line limit and how much chat to keep locally for each server.

#### Media Controls (off) `{card:media_controls}`

- **Playback Source** selects Desktop or Local files. Switching back to Desktop stops local playback. `{mediaLocalMusic}`
  - **Music Folder** opens the game directory's `music` folder. Put mono or stereo Ogg Vorbis, WAV or AIFF files there. Name files `Artist - Title` to show both fields.
  - **Play / Pause** loads the folder in filename order on first play. **Next Track**, **Previous Track** and **Seek** control playback. The preview shows the current song and elapsed time.
  - **Local Volume** starts at 35% and leaves the system volume alone. `{mediaLocalVolume}`
- **Show Now Playing HUD** shows local music or the current Windows media session. `{mediaNowPlayingHudEnabled}`
  - **Live Spectrum** draws 16 bands with a 50 ms rise and 150 ms fall. Reduced Motion smooths the attack and holds titles still. Otherwise long titles pause for 1.2 seconds, scroll continuously and freeze when playback pauses. In Reduced Motion the full title wraps in Media Controls. `{mediaHudSpectrum}`
  - **Desktop Audio** appears on Windows with Desktop selected and Live Spectrum on. It requires separate permission on this machine, off by default. The spectrum uses the full selected playback mix, including games, calls and other apps. Aurora never opens the microphone, saves audio or sends samples anywhere. Closing the preview and hiding the HUD stops analysis. `{mediaDesktopSpectrum}`

  - **Next Output** switches playback devices for this session. Use the device Spotify plays through. Live Spectrum shows signal status while visible.

In a world, Resource Packs blurs and dims the game behind the two pack lists. From the title screen the background stays opaque.

#### Memory · off `{card:memory}`

Memory separates recent footage, full recording and voice status. The pause menu offers both the capture panel and Memory Library. Browse clips, projects and trash in the library. Undo a deletion or choose a different name when restoring a clip whose name is in use. Review the destination, audio and format before export.

- **Last Pulsar Fight** opens the newest saved fight, skipping manual sessions. Choose **Compare previous fight** to see both results. Select an attack to inspect its timing and accuracy. When a matching Memory clip covers confirmed hits, **Prepare hit highlights** opens the export window paused at the first scene. Nearby hits share a scene. Check the preview, names and chat before exporting. Watching a clip asks before leaving a live world.
- **Memory Library**, **Latest Clip**, **Memories Folder** and storage are available even with capture off.
- *Save recent play* lets you set the save key, clip length and RAM limit here. Under sustained memory pressure, clips can become shorter. If compression falls too far behind while recording, Memory stops and tries to save the footage already queued.
- *Record from now* groups the record, pause and marker keys with automatic recording and the recording indicator.
- *Voice & Privacy* opens **Voice Recording**, where you choose the microphone and check its level. **Record Microphone** and **Record Voice Chat** are both off to begin with. Voice chat needs the Simple Voice Chat mod. `{memoryMicrophone}` `{memoryVoiceChat}`
- *Export Defaults* sets the format, resolution, frame rate, quality, game audio and interface that the export window starts with. The window has the rest. Manage the FFmpeg download here.

#### Pulsar · off `{card:pulsar}`
Open the [Pulsar dashboard](PULSAR.md) to review fights. Its Settings pages control capture, recording, reports and appearance. The Appearance shortcut opens Aurora's theme and font controls. Escape returns to Pulsar.

#### Resourcepack Browser: removed `{card:resourcepack_browser}`
No longer a card (2026-12-07). The Modrinth browser opens from global search or the Resource Pack Manager's **Modrinth** footer button (Options → Resource Packs, or Settings → Tools → Resource Packs → Open Pack Manager…), and its switch was retired. The catalog keeps the id as the unlisted Resource Pack Manager.

The Modrinth browser uses the same window and sidebar dimensions as Settings. Filter by category on the left and search above the results on the right. Each pack has its own row with an Install button. Select the rest of the row to see its details.

#### Display Settings: split `{card:miscellaneous}`
Nametags and Streamer Mode now have their own cards in Features. Decoupled Input, Tab List, Per-Sound Volume and Server List remain on the Settings pages below.

### 4.3 Settings pages

Choose a page from the sidebar. Each page remembers its scroll position until the menu closes. Expand a section to change its settings. An **Enabled** switch inside a section turns that feature on or off.

Simple config-backed setting rows here and on module detail pages show a small reset icon after their label only when the value differs from its factory default. Hover or keyboard narration names the setting and its displayed default. Click, Enter or Space restores that one value immediately and saves; it needs no confirmation. Long labels wrap by whole words. Controls can move below their labels when a column is narrow. Whole-feature Reset still requires a second press. In Item Scale, reset scale, position and rotation separately. Removing an override returns the item to its hand default. Keybind labels also show their descriptions on hover.

#### Page: General `{subtab:general}`

- *Quick Start* offers PvP, SMP, Recording and Performance. Review the included features, create an inactive profile, then choose **Switch now** or keep your current settings. Check server rules and review Streamer Mode, logo sharing and compatibility before playing or posting a clip.
- The **Features** filter offers All features, Enabled, Recently changed and Changed from defaults. The shortcuts `@enabled`, `@recent` and `@modified` set the filter and leave the rest of the query in the field. Global suggestions still include disabled features. Choose All features to clear a filter. Recently changed keeps ten edits. Changed from defaults includes particle overrides, item transforms, tracked effects and extra keys.
- *Search*
  - **Ctrl+K** opens global search in Aurora menus. Find features, individual controls, settings pages and profiles. Choose a control to jump to it. Search for the Resource Pack Manager, Modrinth Pack Browser, Screenshot Manager, Profile Manager, Waypoint Manager or Memory Library to open it directly. In a world, search waypoints by name, group, dimension or description. Select a waypoint to edit it. Escape returns to the search.
  - **Instant Search**: toggle · on · focuses the search bar when the menu opens or you return to the Features tab. Global, not per profile. `{searchInstant}`
  - **Typo Tolerance**: segmented Exact / 1 / 2 / 3 · 2 · maximum typos per search word. Words of 1–3 letters allow none, 4–6 allow one, 7–9 allow two and 10 or more allow three, up to the chosen limit. Global. `{searchTypoTolerance}`
- *Text Editing* `{card:text_editing}`
  - **Unicode Navigation** keeps combined letters and emoji together when moving, selecting or deleting. Word shortcuts and double-click use Unicode word boundaries except in slash commands. Off by default. `{textEditingUnicode}`
  - **Undo in Minecraft Fields** extends Ctrl+Z and Ctrl+Y or Ctrl+Shift+Z to single-line fields including chat. Each field keeps up to 100 edits in memory. Off by default. `{textEditingUndo}`
  - Both preferences apply across profiles. Modern UI takes over both controls when installed.
- *Per-Sound Volume* `{card:sound_volumes}`
  - **Enabled**: toggle · on; **Open Sound Volume Mixer…**: button; **Reset All Sound Overrides**: button. `{soundVolumesEnabled}`
- *Startup Chime*
  - **Play Startup Chime** plays once when the main menu is ready. Direct world joins skip it. Off by default. `{startupChime}`
  - **Chime Sound** selects one of six sounds, initially Pling. **Test Chime** previews it even when the chime is off. Both preferences apply across profiles and are independent of Alerts. `{startupChimeSound}`

#### Page: Keybinds `{subtab:keybinds}`

- *Aurora Keys*
  - **HUD Editor Key**: key · Right Shift. Also in vanilla Controls. `{hudEditorKey}`
  - **Key Portability** checks bindings for compatibility across supported Minecraft versions.
- *Movement & Chat*, *Combat*, *Maps*, *Media Controls* and *Memory* edit the same shortcuts as their feature pages. Choose a binding and press a key or combination. Escape clears a binding during capture. Conflict warnings identify other actions using the key. See [Keybinds at a glance](#5-keybinds-at-a-glance).

#### Page: Appearance `{subtab:appearance}`

- *Theme* `{card:theme}`
  - Fresh installs and explicit resets use the colors below. Select **Default** in either picker to adopt that color alone. Saved colors stay intact. Text Size reflows menu labels within the same window, independently of Menu Size, HUD scale and Minecraft GUI scale.
  - **Enabled**: toggle · on (off = fixed factory palette instead of your colors). `{themeEnabled}`
  - **Accent Color**: picker · pale green (#B5E3BE). `{theme.accent}`
  - **Background Color**: picker · grey-blue (#283540). `{theme.background}`
- *Display* includes Menu Size and the glass controls.
  - **Background Opacity**: slider 0–100% (step 5%) · 82% (new installs) · the tint's density only. `{theme.backgroundOpacity}`
  - **Blur Radius**: slider Off–10 px (GUI pixels, step 1 px) · 10 px (new installs; capped from 32) · how blurred the backdrop behind glass is. `{theme.blurRadius}`
- *Text & Fonts* · no switch `{card:text_fonts}` · font, weight, modifiers and case apply wherever the Text Renderer does
  - **Text Renderer**: dropdown Off / Aurora UI Only / All Text · All Text · Aurora UI Only styles text on Aurora's own windows (Pulsar's dashboard included), never the in-game HUD or vanilla screens; All Text adds the HUD and every vanilla string. `{textRendererMode}`
  - **Font** previews Inter, JetBrains Mono, Roboto, Poppins, DM Sans, Public Sans, Nunito, Figtree and Fira Sans (default) in their own typefaces. To use Minecraft text, switch Text Renderer off. `{activeFont}`
  - **Weight** offers Regular, Medium (default), SemiBold and Bold. `{textWeight}`
  - **Modifiers** adds native Italic and Underline, both off by default. `{textItalic}` `{textUnderline}`
  - **Case**: segmented Aa / AA / aa · Aa. `{textCase}`
  - **HUD Text Shadow**: segmented Off / Normal / Full · Normal (Off before 2026-11-14) · in-world HUD only (Normal = Minecraft's drop shadow, Full = outline); menus never shadow text. `{textHudShadow}`
  - **Preview**: one sample line in the current options, with the HUD shadow.
- *Motion*
  - **Transition Speed** adjusts window, page and timed control animations. Choose Relaxed, Normal (default), Quick or Instant. `{transitionSpeed}`
  - **Reduced Motion**: toggle · off · skips overlay fades and makes keyboard focus scrolling instant. `{reducedMotion}`

- *Feature Order*
  - **Arrange Features** opens the reorder controls in Features. **Reset Feature Order** restores the original order and keeps the current category preference.
  - **Feature Categories** shows preset groups by default. Turn it off to keep a single list. Arranging a feature also selects the flat list. Switching back to categories keeps your order. `{moduleCategories}`
- *Custom Title* `{card:custom_title}`
  - **Enabled**: toggle · on · The title screen button changes this same setting immediately. It also controls the world and server menus, the backdrop and how the Memory buttons look on the pause menu. `{customTitleScreen}`
  - **Backdrop** offers Aurora (default), Resource Pack and Gradient. Aurora picks one scene at random per Minecraft launch from Polar Ocean, Frozen Inlet, Cherry Grove, Violet Mesa, Starlit Shore, Alpine Ridge, Rose Savanna and Coral Dunes. Minecraft's panorama camera continues across the main menu, world and server lists, settings and connection screens. Backing out or disconnecting keeps the same scenery. Settings opened while playing keep the world behind them. Resource Pack uses the active pack or Minecraft’s own panorama. Reduced Motion or zero Screen Effects stops panning. `{customTitleBackdrop}`
- *Game Window* (this session)
  - **Borderless Fullscreen** fills the current monitor. **Borderless Maximized** leaves the taskbar visible.
  - **Windowed** restores the original position and size. Use it first to leave native fullscreen.

#### Page: World & HUD `{subtab:world}`

Builds advertising Ephemera world shader ownership show one *World Visuals* entry that opens Ephemera's Visuals tab instead of the two entries below.

- *Gradient Dithering* `{card:gradient_dither}`
  - **Enabled**: toggle · on. `{gradientDither}`
- *Smooth Fog* `{card:smooth_fog}`
  - **Enabled**: toggle · off. `{smoothFog}`
- *HUD Editor* lets you turn Alignment Guides and Snapping on or off.
- *Tab List* `{card:tab_list}`
  - **Hide Server Header** / **Hide Server Footer** / **Hide Player Heads** / **Highlight Own Row**: toggles · off. `{tabListHideHeader}` `{tabListHideFooter}` `{tabListHideHeads}` `{tabListHighlightSelf}`
  - **Custom Background**: toggle · off; **Background Opacity**: slider · 50%. `{tabListCustomBackground}` `{tabListBgOpacity}`

- *Multiplayer lists* `{card:server_list}`
  - **Drag to reorder servers** · on · use the arrows or drag a row. The server's row lifts on a glazed card and the others part to open its gap (2026-12-07). `{serverListDragReorder}`

#### Page: Performance `{subtab:performance}`

Frame pacing, frame rate limiting and low-latency rendering were removed from Aurora on 2026-11-23 (handled by Ephemera).

- *Decoupled Input* `{card:decoupled_input}`
  - **Enabled**: toggle · off · applies mouse movement at the top of each frame. `{inputSamplingDecoupled}`

Machine settings below (ADR 0009): kept out of profiles and out of the defaults resource.

- *Debug Screen (F3)*
  - **Update F3 at Tick Rate**: toggle · on. Shows the owner when Ephemera manages F3. `{perfDebugEntryCache}`
- *Minimap*
  - **Cap Minimap Redraws**: toggle · on. `{perfMinimapRefreshCap}`

- *Ephemera Engine* and the groups below it appear when Ephemera shares settings. Switches update Ephemera directly. Restart labels and requirements appear beside the affected options.

#### Page: Diagnostics `{subtab:diagnostics}`

Feature Tick Costs also reports average CPU microseconds per HUD, world and menu callback during the sample. Menu coverage includes feature settings and manager lists. A dash means no calls were observed. Time spent on the GPU is excluded.

- *Hardware Intelligence* shows game CPU usage, GPU frame time and Java heap use.
  - **Performance Target** compares the last measurement with Quality (60 FPS), Balanced (120 FPS, default), Competitive (240 FPS) or Custom (30 to 1,000 FPS). The goal stays on this machine. Changing it reevaluates the last test without changing Minecraft settings or frame pacing. `{perfTarget}` `{perfCustomFps}`
  - Choose **Measure** in a world and play with the game focused for ten seconds. After a two-second warmup, Aurora measures eight seconds of frame times. It reports average FPS and 1% lows, checks recent one-second samples against earlier ones and suggests one change to try. The estimate applies only to similar play at the same settings. Unstable, interrupted or temporarily throttled runs do not produce a prediction. Measurements stay local.
  - **FPS goal** reports a sustained result when average FPS is within 2% of the goal or higher and the 95th percentile frame time is no more than 5% over budget. **Likely limit** considers the configured cap, sustained client-thread, process, GPU and heap load, frame stability and VSync. Missing counters provide no evidence. Try the suggested setting and measure again in the same scene.
- *Test Results* shows frame times, the likely limit and a recommendation.
  - **50 ms or longer** counts slow frames and shows which occurred near garbage collection, chunk loads or resource reloads. Counts can overlap. Timing alone cannot identify the cause. Interrupted tests can show spikes but do not enter history.
- *Trial Settings* lets you test one change at a time. Repeat the route before choosing Keep or Undo. Changing worlds undoes the trial. Local tests lists up to ten successful runs with their settings.
  - **Trial change** previews a single adjustment and its trade-off. **Apply** tries it. Choose **Retest** and follow the same route. Keep resolution, VSync and other settings unchanged. Aurora checks the world and settings but cannot check that you followed the same route. **Change from baseline** shows changes in average FPS, 1% low FPS and p95 frame time. Changes of at least 5% in opposite directions give a mixed result. **Keep** becomes available after a comparable retest. **Revert**, changing worlds or closing the game normally restores the previous setting unless you changed it yourself. Some advice calls for manual changes.
  - **Browse Local Tests** cycles through ten saved runs. The display shows average FPS, 1% low FPS and 95th percentile frame time. **Latest vs earlier** subtracts the selected run from the newest run, using the previous run when the newest is selected. Lower frame times are better. Different resolutions are flagged.
- *Compatibility* shows the renderer, the Ephemera connection and installed mods that take over Aurora features.
- *Optimization Owners* lets you search all performance options, including disabled options and ones unavailable on the current version.
- *Fix a problem* checks feature availability and key conflicts, then offers to restore a backup as a new profile.
- *Get support*
  - **Copy report**: button · 5-second measurement, report copied to clipboard. `{action:copyDiagnostics}`
  - **Copy changes** compares local measurements.

#### Page: Tools `{subtab:tools}`

- *Screenshots*
  - **Open Screenshot Manager**: browse, search, rename and copy screenshots. Crop or add opaque masks and choose **Save copy**. Check the selected copy before sharing. Permanent deletion requires confirmation. `{action:openScreenshots}`
- *Resource Packs*
  - **Open Pack Manager…** opens the pack list. **Resource Pack Folders** is on by default. `{resourcepackFoldersEnabled}`
  - **Background Reloads** · off. Keep playing or using menus while resource packs reload. A thin bar at the top shows progress. Startup and error recovery keep the loading screen. RRLS takes over when installed. `{resourcepackBackgroundReload}`
  - **Restore Packs on Failure** is on by default. After Minecraft clears a failed selection, Aurora retries the available packs from the last successful load in this session once, in order. A second failure leaves Minecraft's fallback in place. `{resourcepackRestore}`
  - **Automatic Pack Updates** is off by default and local to this installation. Turn it on to check once at startup or use **Update Packs Now** for a single check. Checks send SHA-512 hashes of top-level resource pack ZIPs up to 512 MiB to Modrinth. Aurora checks for newer compatible releases and verifies downloads. It keeps active originals until the new selection loads and archives replaced ZIPs under `config/aurora-pack-backups`. Failed updates keep the originals. `{resourcepackAutoUpdate}`
- *Compare Profiles* previews another profile before switching. The count includes changes to game controls and resource pack order when those settings belong to the profile. Check for missing packs and shared keyboard bindings before choosing **Switch**. Preview again if either profile, its controls or pack order, or the Separate controls or Separate packs setting changes. Menu preferences, performance options and sharing preferences stay on the device.
- *Local Profile History* keeps up to eight snapshots per profile and 32 total on this device. Browse the active profile's versions with **Next**. **Restore** creates a separate copy with its settings, controls and packs. Deleting the original profile removes its history. Snapshots can include private locations.
- **Sharing Scope** limits both Copy and Import to HUD layouts, appearance, gameplay or everything portable. Unselected settings come from your current profile. Appearance and Gameplay include each feature's colors with its other options. Appearance includes Reduced Motion and Transition Speed. Gameplay includes Vanilla HUD, Inventory HUD and Resource Packs settings. Streamer Mode, Share Aurora Logo and your choices about recording across servers, showing the recording indicator and including audio or the HUD in exports stay local.
- *Profiles* in Settings > Tools lets you **Copy** the active profile and **Import** a copy from the clipboard. Import creates a new, inactive profile with a unique name. It copies feature switches, numeric settings, preset choices, custom crosshairs, theme and HUD positions from the shared text. Other values come from your current profile. The shared text omits controls, server addresses, waypoints, pack names, custom lists, Memory and Pulsar enablement, automatic recording and Pulsar history. Review unfamiliar settings before playing online.

### 4.4 Profiles `{ui:profiles}`

Choose **Share** beside **Folder** to go directly to the import and export controls in Tools. Escape returns to Profiles.

Choose **Create PvP**, **Create SMP** or **Create Minimal** in the sidebar to add an editable
[starter profile](STARTER_PROFILES.md) with your current bindings and pack order. Select its
card to switch. Select your current card again to finish an inline edit and cancel a switch while it loads.
If Aurora cannot read a profile or its backup, it keeps your current settings and shows a notice.
Reusing a name creates a separate copy.

A profile is a full snapshot of almost every setting: feature on/offs, all values, keybinds, theme, HUD positions, particle and item-scale lists, waypoints. It also keeps its own icon, hotkey and, since 2026-11-12, the game's (vanilla) key bindings. The active profile, Separate controls, Separate packs and playtime totals stay with the installation. After an interrupted shutdown, Aurora recovers newer settings and waypoints saved for the active profile.

- *Header*
  - **Search**: filters cards by name or server address. Editing a profile's server list updates the results when you return. `{profile:search}`
  - **Separate packs** starts off. Turn it on to restore each profile's installed resource packs in their saved order. An older profile without a saved selection keeps your current packs. An empty selection clears optional packs. When Aurora updates a ZIP, profiles follow its replacement in the same position. Reinstalling the original gives it priority if the profile still names it. A missing pack without an installed replacement leaves the current selection intact. Aurora never downloads a pack on a profile switch. `{profilesOwnPacks}`
  - **Separate controls**: chip, on by default. On: each profile keeps its own key bindings, Aurora's and Minecraft's, and switching applies them. Off: bindings stay the same whichever profile is active. `{profilesOwnControls}`
  - **Folder**: opens the profiles folder in the file manager. `{profile:openFolder}`
- **Share**, **Compare Profiles** and **History** open the corresponding Tools sections. **Choose a Playstyle** leads to the same chooser as Quick Start.
- **New profile**: the first card opens a name field for up to 64 characters. Press Enter or Create to save, or Esc to cancel. `{profile:create}`
- **Profile cards**: icon, name and hotkey; the active card has the thin selected edge. Click a card to switch to it. `{profile:switch}`
  - **Rename**: inline, on the name. `{profile:rename}`
  - **Hotkey chip**: click, then press the key that switches to this profile in game; Esc or Backspace clears it. Hold Ctrl, Shift or Alt first and the chip waits for a second key ("Ctrl + P"); releasing the modifier alone binds just that key. A combo fires only with exactly its modifiers held, so P and Ctrl + P can switch to different profiles. One binding belongs to one profile. `{profile:hotkey}`
  - **Settings glyph**: opens Profile options. `{profile:options}`
- *Profile options* `{ui:profileOptions}`
  - **Change icon**: opens the icon browser, every Material Symbols icon with search. `{profile:icon}`
  - **Name**, **Hotkey**: as on the card.
  - **Duplicate**: copies the settings and icon, including your latest changes to the active profile. The copy gets a unique name ending in “Copy” or “Copy 2”, and so on. Its hotkey and server list start empty. `{profile:duplicate}`
  - **Delete**: press twice; hidden for the active profile and `default`. `{profile:delete}`
- **Done**: back. `{profile:done}`

---

## 5. Keybinds at a glance

All are also listed in vanilla Options → Controls under Aurora. Reset there and in Aurora uses
the same keys as a fresh install. Open Pulsar and Reset Totem Pops share K by default. If you
use both, you can assign a different key or combo to either one.

**Combos (2026-11-12).** Every keybind — Aurora's, Minecraft's own in Options → Controls, and profile hotkeys — can be a single key or a combo of Ctrl, Shift and/or Alt with a key. While a binding waits for a key, holding a modifier shows "Ctrl + …" and waits for the second key; releasing the modifier alone binds just that key; Esc still clears. The most specific binding wins: a plain key keeps working while an unrelated modifier is held (zoom on C while sprinting with Ctrl), and gives way only to a combo on the same key whose modifiers are all held (C vs Ctrl + C). A modifier that some combo uses waits (2026-11-22): with Sprint on Ctrl and a Ctrl + Right binding, pressing Ctrl does nothing until it is let go, and only taps Sprint if no combo was pressed meanwhile; held for 200 ms without a combo, hold bindings (hold-to-sprint or sneak) take it as held, while one-shot and toggle bindings still wait for the release. Minecraft's own shortcuts, such as F2 and drop, respect combos too. options.txt keeps Minecraft's plain key; Aurora saves the modifiers (`vanillaKeyModifiers`), so removing Aurora leaves working plain bindings. Fn cannot be used: the keyboard handles it and the game never sees it.

| Key | Default | Where set |
|---|---|---|
| Open Pulsar `{pulsarKey}` | K | Pulsar |
| Zoom (hold) `{zoomKey}` | C | Zoom |
| Free Look (hold) `{freeLookKey}` | X | Free Look |
| Toggle Sprint `{toggleSprintKey}` | Left Ctrl | Sprint & Sneak |
| Toggle Sneak `{toggleSneakKey}` | unbound | Sprint & Sneak |
| HUD Editor `{hudEditorKey}` | Right Shift | Settings → Keybinds → Aurora Keys |
| Hitbox toggle `{hitboxToggleKey}` | B | Hitbox |
| Totem reset `{totemResetKey}` | K | Totem Pop Counter |
| Waypoint drop `{waypointDropKey}` | unbound | Waypoints |
| Waypoint manager `{waypointManagerKey}` | unbound | Waypoints |
| World map `{worldMapKey}` | Y | World Map |
| Minimap toggle `{minimapToggleKey}` | unbound | Minimap |
| Blur test `{blurTestKey}` | unbound | **only in vanilla Controls** (developer tool) |
| Chat Peek `{chatPeekKey}` | unbound | Chat |
| Media Play / Pause `{mediaPlayPauseKey}` | unbound | Media Controls |
| Media Next Track `{mediaNextKey}` | unbound | Media Controls |
| Media Previous Track `{mediaPrevKey}` | unbound | Media Controls |
| Media Volume Up `{mediaVolUpKey}` | unbound | Media Controls |
| Media Volume Down `{mediaVolDownKey}` | unbound | Media Controls |
| Save Memory Clip `{memoryClipKey}` | unbound | Memory |
| Start or Stop Memory Recording `{memoryRecordKey}` | unbound | Memory |
| Pause or Resume Memory Recording `{memoryPauseKey}` | unbound | Memory |
| Add Memory Marker `{memoryMarkerKey}` | unbound | Memory |

---

## 6. Hidden settings (saved in the config, no control on any screen)

Listed so you can decide whether any should get a control, or be removed.

- **Theme Mode** (Dark / Light) · Dark. Production is Dark only. `{theme.mode}`
- The Minimap and World Map share terrain automatically. Older profiles retain `{minimapUseWorldMapCache}` for compatibility.

- **Global HUD color** · 0 (theme). Fallback for each HUD's Text Color. `{hudColor}`

- Internal bookkeeping, not settings: active profile, keybind format version, migration markers, playtime totals, per-world waypoint storage, the old effect-exclusion list.

---

## 7. Things I noticed that you may want to decide on

- ~~**The Alerts card text mentions low hunger**; there is no hunger alert.~~ *(Done: the card text no longer mentions hunger.)*
- ~~**The HUD Editor key has no row in Aurora.**~~ *(Done: Settings → Keybinds → Aurora Keys.)*
- **Some features have one card toggle covering several switches** (Alerts, Hitbox, Ping, Health Indicators). Check which parts turn on together when reviewing their settings.
- ~~**Display Settings is a "for now" grouping**: five unrelated sections plus Support.~~ *(Done: split across Display, Controls and General.)*
- **Keystrokes** and **Scoreboard HUD** both have Scale sliders. The HUD Editor also supports resizing by dragging.

## Profile safety

Tools → Profiles previews clipboard changes before creating a separate copy. Chat Suite activation, per-server history, media controls, local music and Now Playing activation stay local. Imported scalar controls are checked against UI ranges. An empty or unrecognized profile is treated as unreadable. On launch, changed prior backups enter bounded local profile history, where Restore creates an inactive copy.

The incoming server's indexed Memory preference gates configuration capture. Auto-Record and chat history wait for the current connection's profile to finish loading. A failed switch suppresses both. Diagnostics records a pending trial before changing vanilla options. On the next launch it restores the original value only if the option still matches the trial.

## Memory Storage

In Tools, select Check Storage to see usage by clips, unfinished recordings, exports and trash. Storage Budget cycles through free-space checks alone or 5, 10, 25, 50 and 100 GiB. The budget applies when starting a recording, clip save or export. During recording and export, Aurora checks disk space every second, reserving 256 MiB plus room to finish an active recording. Low space ends the recording or cancels the unfinished export. Select **Storage** from Memory Library to reach the same controls. After moving a clip to Trash, choose **Undo** or search for it later under **Trash**. **Restore** recovers the clip with its edits and thumbnail. If the name is taken, enter a different name. Use Open Memory Folder to manage exports and permanently remove unwanted trash.

## Setup, recovery and comparisons

- General → Quick Start offers a goal, a setup hint and creation of an inactive profile. PvP and SMP use the existing starters. Recording enables manual capture. Performance shows FPS on a minimal HUD and keeps machine options unchanged.
- Tools → Profiles can assign the current server to the active profile for future joins. Existing matches stay in place. Edit rules in Profiles. Each profile owns HUD and recording preferences. Separate Packs controls pack switching.
- Profiles → Compare Profiles and Tools → Compare Profiles open the same controls. The comparison lets you browse and include individual differences. Save Combined Profile creates an inactive copy. Pack lists, vanilla controls and pixel canvases are each kept together.
- Profiles → History opens Local Profile History in Tools. It keeps up to eight checkpoints per profile and 32 total, including feature toggles and committed feature detail edits. Browsing skips the current settings. Use Saved Version switches to a recovered copy so you can return to the original. Restore as New Profile leaves that copy inactive.
- Diagnostics → Recovery Center checks affected features and profile shortcuts. Browse Profile Backups can restore a readable launch backup of an inactive profile, too.
- Diagnostics → Feature Tick Costs samples 200 client ticks on request while playing with menus closed. The three displayed values are average microseconds spent per tick in Aurora feature handlers. They exclude rendering, other mods and vanilla work.

Feature Tick Costs reports HUD and world CPU time per callback, including idle callbacks. Menu covers manager lists and feature details. These averages exclude glass and GPU work and do not represent a frame total.
