# Custom Hitboxes and Block Overlay submission

On Minecraft 26.4.1 the CPU time to submit a nearby box fell from 612.5 to
171.9 ns. Filling and outlining a cached cube took 151.6 ns, down from
929.7 ns. The measured interval includes the camera subtraction, model
transform and vertex writes. It excludes entity selection, cache construction,
builder setup, mesh finalization, upload, GPU time and the rest of the frame.
These measurements do not predict an FPS multiplier.

## Rotated fill follow-up

Rotated cube fill now takes **28.1 ns**, a **2.84×** speedup against the
original 79.7 ns baseline. The first version of the batch writer took
53.1 ns. All three follow-up runs measured 28.1 ns at both p50 and p95,
with 0.0 heap bytes per shape at the displayed precision.

A fresh six-run comparison used the same harness and run order described
below. Its baseline varied from 92.2 to 98.4 ns for rotated cube fill.
The original baseline gives the more conservative speedup.

| Case | Fresh baseline (ns) | Updated (ns) | Speedup |
|---|---:|---:|---:|
| Rotated cube fill | 95.3 | 28.1 | 3.39× |
| Rotated cube fill and outline | 901.6 | 200.0 | 4.51× |
| Cube fill, identity pose | 53.1 | 21.9 | 2.42× |

For single cuboids, the writer pairs the 24 face vertices by their Y and Z
coordinates. Each pair shares the inner part of JOML's position transform
and keeps the original rounding order, face inflation and vertex order.
Complex shapes still use the general transform. The rotated benchmark
measures a cube. It does not establish a speedup for rotated stairs.

## Initial results at `32e41f05`

Median nanoseconds per shape across three runs of each implementation. The
default 26.4.1 overlay pose is the identity matrix. The last four rows use a
translated and rotated pose to exercise the general transform path.

| Case | Before (ns) | After (ns) | Speedup |
|---|---:|---:|---:|
| Nearby box | 612.5 | 171.9 | 3.56× |
| Nearby box and eye line | 862.5 | 240.6 | 3.58× |
| Distant box and eye line | 365.6 | 81.3 | 4.50× |
| Cube fill and outline | 929.7 | 151.6 | 6.13× |
| Cube fill | 64.1 | 23.4 | 2.74× |
| Cube outline | 807.8 | 126.6 | 6.38× |
| Stair fill and outline | 1326.6 | 212.5 | 6.24× |
| Stair fill | 120.3 | 39.1 | 3.08× |
| Stair outline | 1207.8 | 175.0 | 6.90× |
| Rotated box and eye line | 867.2 | 256.3 | 3.38× |
| Rotated cube fill and outline | 914.1 | 226.6 | 4.03× |
| Rotated cube fill | 79.7 | 53.1 | 1.50× |
| Rotated cube outline | 834.4 | 179.7 | 4.64× |

These measurements exclude Ephemera and wrapped consumers, which keep
their existing writers.

## Method

Windows, Intel Core i7-14700F, Temurin 25.0.4.1. The baseline used the
renderers from `9c27e793` with only the fill and outline loops extracted into
the same two methods the benchmark calls. Baseline classes were placed first
on the test classpath in separate JVMs. Run order was before, after, after,
before, before, after. Each case warmed up for 8,000 batches, then timed 3,000
batches of 64 shapes using preallocated native storage. The table uses the
median of the three batch medians divided by 64. The timed loops reported
0.0 heap bytes per shape at the displayed precision.

To measure the current checkout from PowerShell, run the following in a
fresh shell. The test prints p50, p95 and allocated bytes per shape.
It checks physical mesh vertex counts outside the timing interval.

```powershell
$env:AURORA_OVERLAY_BENCHMARK = '1'
.\gradlew.bat :test --tests '*OverlaySubmissionBenchmark' --rerun --info '-Paurora.minecraft=26.4.1'
```

`OverlayVerticesTest` compares mesh bytes against ordinary consumer calls
with both SDF and plain lines. It masks the unused normal padding byte.
Cases include a stair, a non-unit box, a cube, a slab, a large camera
position, rotation, translation, nonuniform and negative scale, changes
between shapes, mixed ordinary and bulk writes, and backing storage growth.

The 26.4.1 OpenGL check used a temporary probe to rotate the overlay in
a disposable world. Switching between bulk and ordinary writes produced the
same opaque fill coverage across 80,272 visible red pixels above the HUD.
Between captures, 9,337 of those pixels differed by one color level. The
mesh comparison was byte-exact with both the default JOML settings and
`-Djoml.useMathFma=true`.
