#version 330
#extension GL_ARB_separate_shader_objects : require

#include <minecraft:fog.glsl>
#include <minecraft:dynamictransforms.glsl>
#include <aurora:borealis.glsl>

layout(location = 0) in vec3 skyPosition;
layout(location = 1) in float sphereDistance;
layout(location = 2) in float cylinderDistance;
layout(location = 0) out vec4 fragColor;

void main() {
    vec4 settings = TextureMat[0];
    vec3 lights = borealis(normalize(skyPosition), settings.x, settings.y, settings.z, settings.w);
    vec3 sky = mix(ColorModulator.rgb, lights, TextureMat[1].x);
    fragColor = apply_fog(vec4(sky, 1.0), sphereDistance, cylinderDistance, 0.0,
                         FogSkyEnd, FogSkyEnd, FogSkyEnd, FogColor);
}
