# Fair play

This guide explains what Aurora Client shows players and which features may matter for server rules.
Check your server's rules before enabling a feature that gives extra information.

<!-- Generated from FeatureCatalog.java by python tools/gen_fair_play_doc.py. -->

## What Aurora never does

- It sends no custom packets and registers no plugin channels.
- It does not change the client's tick rate or the timing of anything sent to the server.
- It collects and sends no telemetry.

Aurora never sends chat messages or triggers extra settings updates.

## Aurora logos

By default, Aurora adds its name to the client brand Minecraft sends the server at login
and shares a badge with nearby players through Minecraft's skin settings. It leaves out
the Aurora version. Both signals are self-reported. Servers can change the skin flag and
other mods can set it, so a logo cannot verify someone's client.

Turn off **Settings → World & HUD → Player Nametags → Share Aurora Logo** to opt out across
profiles. The skin flag updates at the next Minecraft settings sync. Reconnect to change
the login brand too. **Show Aurora Logo** controls only what you see.

## Classes

| Class | Meaning |
|---|---|
| Cosmetic | Changes only how things look or sound on your own screen. |
| Vanilla equivalent | Shows your own state or information the vanilla game already presents, or extends a setting or tool vanilla already has. |
| Information advantage | Shows something about other players or the world that vanilla does not present, or allows a view vanilla does not. Ships off. |
| Local timing | Changes when something happens on your own screen. What the game sends to the server, and when, is unchanged. |

## Off in a fresh install

Aurora checks these defaults as part of its fair-play tests. Other optional features can also
start off. Existing players keep their saved preferences.

### Whole features

- Better Hitreg
- Chat
- Free Look
- Full Bright
- Inventory HUD
- Memory
- No Fog
- Pulsar
- Scoreboard HUD
- Streamer Mode
- Vanilla HUD

### Individual settings

| Feature | Settings that start off |
|---|---|
| Health Indicators | Show Above Entities, Show Players, Show on HUD |
| Minimap | Show Players |
| Pack Tweaks | Underwater clarity, Lava clarity, Override Local Time, Override Local Weather |
| Totem Pop Counter | Show Other Players, Show in Player Nametags |

## On in a fresh install, and worth knowing

- Hitboxes are drawn, as vanilla's F3+B draws them.

## Every feature

| Feature | Class | What it does |
|---|---|---|
| Pulsar | Information advantage | Records locally observed combat, including opponents, and derives fight analytics and offline reports. It never changes attacks or sends packets. |
| Zoom | Vanilla equivalent | Narrows the field of view while a key is held, as the vanilla spyglass does. |
| Full Bright | Vanilla equivalent | Extends the vanilla Brightness setting past its maximum, so unlit areas are visible. Off in a fresh install. |
| No Fog | Vanilla equivalent | Pushes distance fog back, so terrain inside your render distance is visible sooner than in vanilla. Off in a fresh install. |
| Pack Tweaks | Cosmetic | Totem particle size, shield position and status tint, motion blur, colour saturation, custom skies, fire overlay, and hurt camera. Fluid clarity and client-side local time/weather improve visibility and ship off. |
| Health Indicators | Information advantage | Shows the health of nearby mobs and players above them, and your own health to two decimals. Vanilla does not show other players' health. Players have their own switch, also off. |
| Free Look | Information advantage | Lets the camera look around without turning the character, a view vanilla does not allow. |
| Saturation Bar | Vanilla equivalent | Shows your own saturation on the food bar. |
| Block Overlay | Cosmetic | Restyles the outline of the block you are looking at. |
| Sprint & Sneak | Vanilla equivalent | Press-once sprint and sneak, as vanilla's accessibility options offer. |
| Alerts | Vanilla equivalent | Warns about your own armor durability and your own expiring effects, as two HUD modules. |
| Crosshair | Cosmetic | Replaces the crosshair's shape and color. |
| Hitbox | Vanilla equivalent | Draws the hitboxes of the entities the game draws, as vanilla's F3+B does, with custom colors. |
| Better Hitreg | Local timing | Plays your hit's sound, hurt animation and particles on your screen after a delay you choose instead of waiting for the server's copy. It does not change what the game sends for movement or combat, or when, and it sends nothing of its own. The feature is off in a fresh install. |
| Hit Color | Cosmetic | Recolors the flash on an entity that takes damage and sets how long it shows. |
| Glint Color | Cosmetic | Recolors the enchantment glint. |
| Info HUD | Vanilla equivalent | Shows FPS, coordinates, time, biome and similar readouts that the F3 screen also has. |
| CPS | Vanilla equivalent | Counts your own clicks. |
| Armor HUD | Vanilla equivalent | Shows your own armor, hands and their durability. |
| Inventory HUD | Vanilla equivalent | Shows your own inventory slots on the HUD. Off in a fresh install. |
| Reach Display | Vanilla equivalent | Shows the distance of your own last hit. |
| Potion HUD | Vanilla equivalent | Lists your own active effects, as the vanilla effect icons do. |
| Ping | Vanilla equivalent | Shows latency as numbers: your own, and other players' as the tab list already reports it. |
| Totem Pop Counter | Vanilla equivalent | Counts your own totem pops. Counting other players' pops, on the HUD or on their nametags, is an information advantage and ships off. |
| Waypoints | Vanilla equivalent | Marks positions you chose, and where you died, from your own coordinates. |
| Container Preview | Vanilla equivalent | Shows a shulker box's contents as a grid instead of vanilla's text list, and your ender chest as you last saw it. |
| Item Physics | Cosmetic | Changes how dropped items lie and tumble on your screen. |
| Particles | Cosmetic | Hides, resizes or recolors particle types on your screen. |
| Item Scale | Cosmetic | Changes the size and position of the item in your hand. |
| Held Item Seam Fix | Cosmetic | Hides texture seams on the item in your hand. |
| Animations | Cosmetic | Changes how your own hands, items, camera bob and damage tilt are drawn, your own sneaking pose and the way player models walk backwards, eat, drink, block, shoot, read maps, row, climb and crawl. Use timing, attacks and what is sent to the server are unchanged. |
| Keystrokes | Vanilla equivalent | Shows your own key and mouse presses. |
| Minimap | Vanilla equivalent | A map of terrain your client has loaded, with your waypoints and dots for nearby mobs. Dots for other players are an information advantage and ship off. |
| Scoreboard HUD | Vanilla equivalent | Replaces the vanilla scoreboard sidebar with a movable, resizable module that shows the same rows and scores as vanilla. Off in a fresh install. |
| Vanilla HUD | Vanilla equivalent | Moves, scales or hides vanilla's boss bar, action bar, titles, subtitles, toasts and advancement pop-ups without adding new information. Off in a fresh install. |
| World Map | Vanilla equivalent | A full-screen map of terrain you have already visited. |
| Resource Pack Manager | Cosmetic | Organizes resource packs, downloads them from Modrinth and optionally keeps the interface usable during reloads. |
| Chat | Vanilla equivalent | Reformats incoming chat locally (compacting duplicates, adding local timestamps and online player heads, searching, copying, peeking, and keeping longer per-server history). Off in a fresh install; never sends messages or packets. |
| Memory | Information advantage | Keeps the last minutes of what the server sent you and saves them as clips on your computer. Clips can be rewatched with a free camera, a view vanilla does not allow; watching one leaves the world you are in. It only reads incoming packets and never sends any. |
| Media Controls | Cosmetic | Plays local music or controls desktop media. The optional visualizer analyzes local tracks or, with separate permission, Windows playback audio. |
| Decoupled Input | Local timing | Applies mouse movement at the start of each frame instead of later in it. What is sent to the server, and when, is unchanged. |
| Tab List | Cosmetic | Hides the server header, footer or player heads, highlights your own row and sets background opacity. Shows shared Aurora logos beside names when the player is loaded. |
| Nametags | Cosmetic | Nametag styling and your own tag in third person. Show and share the Aurora logo using Minecraft's skin settings. Both switches start on and can be turned off separately. |
| Text Editing | Vanilla equivalent | Adds optional Unicode navigation and undo and redo in single-line text fields, including chat drafts. |
| Per-Sound Volume | Cosmetic | Lowers or mutes individual sounds (0–100% attenuation only); nothing is made louder than vanilla. |
| Streamer Mode | Cosmetic | Masks your own name, skin, coordinates and server address on your screen, and can replace other players' names with labels. It hides information; it never adds any. |
| Server List | Vanilla equivalent | Reorders the Multiplayer server list by dragging, as vanilla's move buttons do. |
| Custom Title | Cosmetic | Aurora's title screen and menu styling. |
| Text & Fonts | Cosmetic | Changes the font. |
| Theme | Cosmetic | Changes the colors of Aurora's own screens. |
| Performance | Local timing | Caches, skips or reschedules work your own client does to load, draw and play sound. A new singleplayer world's loading screen closes half a second sooner; what is sent to a multiplayer server, and when, is unchanged. |
| Gradient Dithering | Cosmetic | Adds a fixed pattern of less than half a color step to the sky, fog, clouds and terrain, so smooth gradients do not show bands. Average colors stay the same and nothing becomes easier to see. |
| Smooth Fog | Cosmetic | Replaces Minecraft's linear fog ramp with a smooth S-curve across the exact same fog start and end distances, removing harsh fog rings on distant terrain, sky, clouds and entities. |
