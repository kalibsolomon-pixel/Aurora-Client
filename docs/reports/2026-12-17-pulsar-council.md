# Pulsar dashboard review, December 17

Reviewers compared Minecraft 26.3 OpenGL captures with the Aurora Crosshair editor. The test client used a disposable single-player world and eight synthetic recordings. Identical values in the charts were intentional. The exercise covered visual layout and readability. It did not measure capture accuracy or frame time.

Two initial rounds led to the sidebar, larger metric values, grouped settings, aligned sliders, a separate scroll cue and actions below the History table. The subsequent council used three different models with the same images per round.

| Pass | Gemini 4 Neon | Claude Opus 5.5 | GPT-6.2 Sol |
| --- | --- | --- | --- |
| Populated Overview, Settings, History, Jump Resets and scrolled charts | 7.5 | 8 | 8 clarity, 8 polish, 9 cohesion |
| After fixing the chart gap, selection summary, outcome colours and table alignment | 9 | 8.5 | 9 |
| Compact History and Overview recheck after the fade and icon changes | 9 | 8.5 | 9 |

All three reviewers found no material issue in the last set. Opus noted that the Replays filter shares a row with two actions. This keeps the search field and the other filters readable at the smallest width. The folder control opens a choice of two destinations.

## Reproduction

1. At 1232 by 890 with default text, open Overview with eight recordings. Verify that both trend charts and their axes appear below Results when they fit. Scroll down to Recent recordings and return to the top.
2. At 854 by 480, open History. Select the newest recording and scroll until it leaves the table. The column labels stay in place, the first complete row remains readable and the timestamp and player appear above the actions. Click the header to return to the selection.
3. Repeat with Largest text. Less essential columns may disappear. Check that the search field, filters, actions and selection summary stay separate.
4. Open Jump Resets with an incoming hit. Check the column alignment and the Review recording button. Open Settings and compare Capture and Combat at both widths.

The captured settings included 82% and 100% window opacity, Fira Sans at default size and Public Sans at Largest. Cross-version compilation and automated tests are separate from the visual review.
