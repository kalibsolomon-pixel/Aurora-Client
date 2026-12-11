# Aurora Client 3.13.3

## What's new

- Aurora's menus have their own **Menu Size** (Auto, or 1.5× to 6×) and a new **Text Size**, both under Settings → Appearance, so you can keep a small HUD without Aurora's windows filling the screen.
- Pulsar counts your kills on FFA servers such as stray.gg as wins, saves each round of a best-of match as its own fight, and no longer saves "fights" that were a single punch at a passer-by.
- Steadier Pulsar results: dying to someone else right after a kill no longer turns it into a loss, one stray hit in a brawl no longer splits your fight in two, and ender pearls are no longer mistaken for a respawn.
- Memory's replay controls are simpler: play, pause, skip and speed are always at the top, there are fewer tabs, and every button explains itself when you hover over it.
- Renaming a Memory clip no longer hides its details, and **Leave Clip** is now its own red button.

One JAR per Minecraft version: **26.1.2**, **26.2**, and **26.3**, built from the same
source commit. Install the one matching your Minecraft version with Fabric Loader
and Fabric API. Java 25 is required.

## Details

- **Menu Size and Text Size.** Menu Size scales Aurora's windows (settings, Pulsar, Memory and
  the other windowed screens) on their own; the HUD, the HUD editor, the title screen, the world
  map, the resource pack manager and Minecraft's own screens still follow Minecraft's GUI scale.
  Auto picks a size from your screen's resolution; a size you set applies when you let go of the
  slider. Text Size (Default, Large, Largest) enlarges Aurora's own fonts and is unavailable while
  the vanilla font is in use. Both are saved for this computer, not in profiles.
- **FFA kills.** On servers that respawn a killed player at once, your opponent vanishing within
  1 s of your hit is a win, unless you were the one sent away. A player you kill again later in
  the session is judged again each time.
- **No-exchange fights.** An unannounced fight that ends without a result is not saved when at
  most one hit landed between you, none of your hits landed, or you only punched once or twice
  with an empty hand and got no answer. Fist fights both players take part in, three or more
  landed hits (a sumo combo), manual sessions and announced matches are always kept.
- **Rounds as fights.** On MCPvP, CatPvP, Minemen, PvPHQ, FishFFA and PvPLegacy, each round of a
  best-of match is now a fight of its own in History and in your record against that opponent.
  The deciding round carries the match result. Rounds of one match stay linked, and each round's
  report lists the match's rounds so far. Recordings made before this update are unchanged.
- **Brawls.** While you are trading hits with someone, one hit on a passer-by stays in that fight
  and isn't counted; a second hit on the same player within 3 s switches the fight to them. A
  missed swing never moves the fight to someone else.
- **More accurate endings.** Your death or respawn after your opponent was already out no longer
  decides the fight. A "You Won!" line that arrives at the same moment as the kill now counts. An
  opponent who respawns and hits you first starts a new fight. Leaving a server ends the fight at
  once, keeping any result already seen, and changing worlds ends an unannounced fight.
- **Pearls.** Two players are only treated as reset together if both moved within 0.5 s (was
  1 s), a pearl at full health no longer counts as being healed by a respawn, and pearling onto
  someone before your killing hit no longer hides the kill.
- **MCPvP and PvPLegacy.** MCPvP matches decided in a final round (2–1 and similar) and
  PvPLegacy's "N more rounds" lines are now recognised.
- **Memory viewer.** Previous/Next jump between markers and keyframes of every kind; Clear Keys
  removes speed and time keys in one undo step. The four tabs are Camera, Look, Edit and Export,
  with Undo and Redo beside them. Removed per-kind buttons are still available on the timeline
  (drag, right-click) and through their keys.
