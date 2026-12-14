# Initial texture uploads

On 26.1.2, 26.2 and 26.3, constructing a DynamicTexture from a populated
NativeImage calls upload once. Registering the texture only associates it
with an ID. The constructor is sufficient for the initial pixels in a map
tile, canvas, cached UI layer, pack icon, Material icon or glass rim mask.
Keep the explicit upload after editing an existing texture. The test
DynamicTextureUploadTest checks this constructor in each adapter's Minecraft
jar so a future port must reevaluate the assumption if the call changes.

## Measurement

A temporary render-thread probe counted DynamicTexture.upload calls and
summed RGBA image sizes at entry in a disposable 26.3 Vulkan client. It
reported constructor calls separately from explicit uploads. The figures
describe submitted image data. They exclude driver overhead and do not
measure physical bus traffic.

| First use | Uploads before | Uploads after | Bytes avoided |
|---|---:|---:|---:|
| 512 x 512 region | 2 | 1 | 1,048,576 |
| 64 x 64 overview | 2 | 1 | 16,384 |
| 128 x 128 pixel canvas | 2 | 1 | 65,536 |
| 256 x 128 UI layer | 2 | 1 | 131,072 |
| 48 x 48 local PNG through the pack icon loader | 2 | 1 | 9,216 |
| Open Features and the profile icon picker, 98 icons and 13 UI layers | 222 | 111 | 1,917,072 |

Clean map tiles issued zero uploads on repeated checks. Repainting the
region, overview, canvas and layer still issued one upload each. The
Features grid and icon picker measurement used 854 x 480, Fira Sans and
opacity 0.42.

A second 26.3 run on OpenGL confirmed one initial upload per texture and
one per repaint. A 320 x 160 rim mask uploaded once and the second lookup
reused it. The OpenGL fixture also had a live minimap, whose in-place
repaints are separate from the initial uploads above. Both backends
showed the feature grid and list, profile icons, minimap, world map and
zoomed-out overview. The larger view used 1120 x 840, Inter and opacity 1.0.
