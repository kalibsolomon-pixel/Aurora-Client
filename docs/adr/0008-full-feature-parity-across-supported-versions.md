---
status: accepted
date: 2026-11-11
---

# Full feature parity across every supported Minecraft line

On 2026-11-11 the owner superseded ADR 0002's freeze on older versions and chose ongoing feature parity for every supported Minecraft line from 26.1 onward. On 2026-12-21 the owner extended that commitment to **1.21.11**. The published Aurora 3.2.0 release stays immutable. Future releases build a new 1.21.11 JAR alongside the 26.x JARs.

The support window grows as versions are ported. One source tree holds the shared core, ports and Minecraft-facing features. Each build selects its native bindings and produces a version-pinned JAR. For 1.21.11, Loom layers a small set of aliases over Mojang's official mappings and remaps the Java 21 artifact to intermediary. The 26.x builds use unobfuscated names and Java 25.

1.8.9 remains a distant-future target. Its core would be translated from the then-current core, so today's core keeps no Java 8 language constraint.

## Considered options

- **Frozen previous line (ADR 0002).** Rejected by the owner: supported versions must be fully up to date, not merely stable.
- **Main plus scheduled backport trains.** Rejected: older lines lag by a train, and the lag grows with the window.
- **A universal JAR binding to any modern instance.** Still rejected: ~73 mixins and the adapter APIs differ per line; fail-soft (ADR 0004) would silently disable features instead of adapting, and per-line acceptance would lose attribution of breakage.

## Consequences

- Each release tests and builds every line and checks overhead and feature health in an OpenGL world. Releases 3.14.2 and 3.14.3 used this baseline alone. Subsequent releases also require the [pinned mod and backend rows](../MOD_MATRIX.md) for lines affected by compatibility changes since the previous release. Unknown history requires the full matrix. Publication reuses the parallel master builds for the exact commit when available.
- No source preprocessor (Stonecutter or similar) is introduced. Version differences live in native adapters, never in runtime version branches. Common Minecraft-facing behavior lives in `adapters/shared`; native-free policy and interfaces belong in core or ports (ADR 0003).
- An overhead-gate failure on any supported line blocks the entire parity release; gates are never loosened to ship parity. The original 26.3 port failure was resolved by step 5 (see its acceptance evidence); step 5.5 reruns acceptance for every current adapter.
- Prerequisite engineering: the published 26.1 and 26.2 JARs were built from pre-refactor branches. Step 5.5 creates their adapters in the common tree before new feature work; [acceptance](../port/step-5.5.md) records the completed restructure.
- RELEASE_PROCESS and MOD_MATRIX now require per-line release gates, alongside the per-line builds.
