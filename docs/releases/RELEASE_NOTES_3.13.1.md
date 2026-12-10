# Aurora Client 3.13.1

## What's new

- Arrange the feature cards in your own order: open Settings, Appearance, Feature Cards, choose **Arrange**, and drag cards in list or grid view. Your order is saved, stays the same when you switch profiles, and **Reset Card Order** puts the default back.
- Clicking Pulsar in Features now opens its dashboard straight away, and a new **Overview** tab shows your accuracy, reach and jump resets at a glance, with trends and your latest recordings.
- Turn Pulsar on, and start or stop a recording, right from the Overview; searching for a Pulsar setting opens the dashboard on the right section.

One JAR per Minecraft version: **26.1.2**, **26.2**, and **26.3**, built from the same
source commit. Install the one matching your Minecraft version with Fabric Loader
and Fabric API. Java 25 is required.

## Details

- **Feature card order.** Arrange mode swaps the search bar for a hint and a **Done** button and
  puts a drag handle on every card; a click never switches a feature while arranging. A dragged
  card lifts with a soft shadow, the others make room on Aurora's reorder spring (a one-slot shift
  lands in about a quarter of a second), the list scrolls when you hold a card near its edge, and
  the dropped card settles into its slot. Shift+arrow keys move the focused card; Escape cancels a
  drag, then leaves the mode. The order is one global preference (like list or grid view), kept
  out of profiles. Features added in later updates appear at the end of a saved order, and
  features that no longer exist are dropped from it. Dragging a card costs about 0.1 ms of screen
  work per frame, the same as an idle Features tab.
- **Pulsar dashboard.** The Pulsar card, its Settings header, the HUD editor and search results
  all open the dashboard; its Settings tab already holds every row the old settings page had, so
  no setting was lost. Overview is the default tab: a status card with one primary action (Turn
  on, Turn back on after a crash quarantine, or Start/End recording), headline cards for accuracy,
  average reach, share within the target window and jump candidates, accuracy and reach trends,
  and the five newest recordings. The tab strip fits six tabs at every supported window size;
  keys 1–6 select tabs.
- **Behind the scenes.** The acceptance probe can press Aurora's own buttons and drive a card
  drag (test tooling only; not in the released JARs).
