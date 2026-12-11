# Aurora Client 3.13.2

## What's new

- Pulsar works out more wins and losses on servers it doesn't know (a switch to spectator, a death right after your hit, being sent back to spawn), and you can change a fight's result yourself from its details.
- History shows your record against each opponent, and **Watch in Memory** opens a fight's saved Memory clip just before it starts, following you.
- Critical hits and combos are counted again, on the Overview, in each fight's details and in fight reports, which now also show a timeline of your hits.
- After a fight against a player, Pulsar can ask in chat whether to save it as a Memory clip, from just before the fight to a second after it ended.
- Fairer jump resets: a hit taken while you're already in the air no longer counts as a missed reset. Memory camera paths can now cut between shots with **Hold**.

One JAR per Minecraft version: **26.1.2**, **26.2**, and **26.3**, built from the same
source commit. Install the one matching your Minecraft version with Fabric Loader
and Fabric API. Java 25 is required.

## Details

- **Results on unknown servers.** Without a server's own result message, Pulsar now infers one
  from the last exchange, as Minecraft credits a kill: your opponent dying or switching to
  spectator within 3 s of your confirmed hit is a win, your switch to spectator is a loss, and
  both players teleporting at once (or you alone, at full health) right after an exchange names
  whoever took the last hit as the loser. An ender pearl names no one. Every server message,
  including a kill by someone else, outranks these guesses; configured servers are unchanged.
- **Change result.** A fight's details have a Change result menu (Win, Loss, Draw, No result, or
  back to Pulsar's result). Your choice is saved beside the recordings, never in them; the details
  and reports still say what Pulsar decided.
- **Opponents.** History's Opponent menu narrows the list to one player and states your wins and
  losses against them.
- **Watch in Memory.** Opens the saved clip that shows most of the fight, 3 s before it starts,
  with the camera following you. It works whether or not Memory is recording now.
- **Crits and combos.** A crit is a confirmed hit with the server's critical-hit animation on your
  opponent. A combo is two or more of your hits in a row that the opponent didn't answer; a hit
  back, a same-tick trade or 3 s without a hit ends it. Fights recorded before this show them as
  unavailable, not zero. Fight reports (format 10; stored reports are re-exported once) add a
  Crits and combos section with a hit timeline, mark each hit in the attack table, and show a
  result you set beside Pulsar's own.
- **Save fights to Memory.** *Offer to save fights in Memory* (Pulsar Settings → Capture, on by
  default) works while Memory is on, for fights against players and manual sessions. The clip is
  cut when the fight ends, so saving later still keeps the whole fight. Clicking Save stays on
  your computer: nothing is sent to the server.
- **Jump resets.** A hit taken in the air with no jump near it is shown as *In the air* and not
  judged, since you can't jump until you land.
- **Memory camera.** Hold joins Smooth, Linear and Spline: the camera stays on a keyframe, then
  cuts to the next one. A Spline never bends across a cut, the camera snaps instead of gliding
  over the frame, and the drawn path breaks at the cut.
