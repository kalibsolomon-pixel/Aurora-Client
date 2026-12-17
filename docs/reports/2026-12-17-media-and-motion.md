# Media, motion and text checks

Aurora uses its existing custom-font hooks, native window adapters and world post-processing passes.
Design references in Modern UI were [text layout](https://github.com/BloCamLimb/ModernUI-MC/blob/4724428a0be612accbc596025e2620ab3e6522fb/common/src/main/java/icyllis/modernui/mc/text/TextLayoutEngine.java),
[playback](https://github.com/BloCamLimb/ModernUI-MC/blob/4724428a0be612accbc596025e2620ab3e6522fb/common/src/main/java/icyllis/modernui/mc/MusicPlayer.java), the [music screen](https://github.com/BloCamLimb/ModernUI-MC/blob/4724428a0be612accbc596025e2620ab3e6522fb/common/src/main/java/icyllis/modernui/mc/ui/MusicFragment.java)
and [window options](https://github.com/BloCamLimb/ModernUI-MC/blob/4724428a0be612accbc596025e2620ab3e6522fb/common/src/main/java/icyllis/modernui/mc/Config.java). Aurora has no new mod or library dependency.

## Text layout

On Windows 11, Java 25, Minecraft 26.3 OpenGL, the test client measured 16 short labels
500 times each through the custom font width hook. The set included accented Latin,
Arabic, Hebrew and CJK. After two warmup rounds the probe alternated the order of
enabled and disabled pairs, four samples per setting. Median time for 8,000 lookups
fell from 1.853 ms to 0.284 ms. The summed width was 441,000 for every round.
A separate per-label comparison also matched. This measures repeated width requests
only. It does not measure whole-frame FPS, GPU time or unique text streams.

The cache holds up to 512 entries per thread, bypasses strings over 192 UTF-16 units
and never retains prepared draw calls or GPU resources. Changing the font, style,
language or generation invalidates a hit. Disable `perfTextLayoutCache` in the machine
config to repeat the comparison.

## In-game coverage

- Booted 26.1.2, 26.2 and 26.3 in a disposable game folder on the portrait monitor.
  Switched from windowed to a 1440 by 2500 work area, then to 1440 by 2560 borderless
  fullscreen and back. The final position and dimensions matched the initial bounds.
- Exercised WAV play, pause and a seek to 50%, checked for nonzero spectrum levels,
  switched to Ogg Vorbis and returned to the previous track. Checked Media Controls
  and Appearance. The media preview was reviewed at 854 by 480 at full opacity and
  at larger sizes with factory opacity (82%).
- A 1 kHz test tone reached the expected Windows loopback frequency band.
  A separate 26.3 OpenGL world run checked monitor state before permission, after opt-in,
  while the Now Playing module was hidden, on resuming and after revocation.
  Profile tests exercise a supplied desktop permission field and verify that export omits it.
- Exercised directional blur in a 26.3 world on OpenGL and Vulkan at 75% strength
  while turning and stationary. The HUD remained separate from the world pass.
  On Vulkan, before enabling optional features, the factory-default overhead check passed
  all four measured windows after two warmups. CPU mean ranged from 0.088 to 0.109 ms
  per frame and p95 from 0.148 to 0.194 ms.

The native tests used Windows. AIFF, other operating systems, changing playback devices,
and third-party shader or font mods were outside the runtime checks.
