# Item Scale search

A qualified item ID goes directly to the registry. Check the returned key
because unknown items can fall back to air. For unqualified input, remember
the first partial path while looking for an exact match in registry order.
Only a miss needs localized names. Resolve each name once for that search
and discard the temporary array afterwards, so language and component
changes are visible on the next search. Fuzzy matching scores identical
normalized paths and names once.

## Verification

Compared the previous lookup from `ba0cb111` and the new method in a
disposable English-language 26.3 Vulkan world. All 3,348 inputs matched at
each of tolerances 0, 2 and 3. They included every registered item by full ID
and path, partial and localized names, typos, blank input and missing IDs.
The unit test compares paired scores with independent scoring for all four
tolerances, including accented and Japanese text.

Java 25 render-thread measurements used six warm-up and nine measured batches
per input at tolerance 2. The table gives median allocated bytes and time per
lookup. Batches contained 80 ID lookups, three to five display-name lookups
or two fuzzy lookups. A method handle invoked the new private method. Small
timing differences include invocation overhead and JVM warm-up effects.

| Search | Bytes before | Bytes after | Time before | Time after |
|---|---:|---:|---:|---:|
| `minecraft:diamond_sword` | 46,856 | 136 | 28.1 µs | 0.25 µs |
| `diamond_sword` | 46,856 | 0 | 28.7 µs | 12.7 µs |
| `sword` | 73,944 | 0 | 62.6 µs | 19.8 µs |
| `stone` | 64 | 0 | 75 ns | 100 ns |
| `grass block` | 90,648 | 23,352 | 96.3 µs | 26.5 µs |
| `diamond sword` | 390,456 | 323,160 | 228 µs | 153 µs |
| `diamnod swrod` | 1,941,656 | 1,176,456 | 2.09 ms | 1.30 ms |
| `zzzzzz` | 1,941,544 | 1,176,344 | 1.59 ms | 1.03 ms |

Inspected the matching item preview with the correct and misspelled name
at 854 x 480 (Fira Sans, grid, opacity 0.42) and 1120 x 840 (Inter, list,
opacity 1.0), respectively.
