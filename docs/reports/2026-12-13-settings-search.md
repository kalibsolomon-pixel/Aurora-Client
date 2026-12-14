# Search checks in Particles and Sound Volume Mixer

Both settings check for changes during layout, input and drawing. Each
field now keeps its last input and prepared query until the screen closes.
An equivalent spelling reuses the filtered rows. Changing typo tolerance
still refreshes them. The mixer checks the number of recent sounds and
only copies their IDs when rebuilding the unfiltered list. It retains
the existing count-based refresh behavior when recent sounds change.

## Measurement

In a disposable 26.3 Vulkan world on Java 25, invoke each setting's filter
check on the render thread with an unchanged field. Use five warm-up
batches and the median of nine batches of 3,000 calls each. Read allocated
bytes with ThreadMXBean. Seed the mixer with 16 recent IDs. Compare against
`ba0cb111`. The figures cover the filter check alone.

| Setting and input | Before, bytes per call | After, bytes per call |
|---|---:|---:|
| Sound Volume Mixer, empty | 440 | 0 |
| Sound Volume Mixer, portal ambient | 656 | 0 |
| Particles, empty | 72 | 0 |
| Particles, dripping water | 288 | 0 |

All 15 checks returned the same row counts and ordered label hashes,
including misspellings at tolerances 0 and 2. Inspected both detail
screens at 854 x 480 with Fira Sans, grid layout and background opacity
0.42, and 1120 x 840 with Inter, list layout and opacity 1.0.
