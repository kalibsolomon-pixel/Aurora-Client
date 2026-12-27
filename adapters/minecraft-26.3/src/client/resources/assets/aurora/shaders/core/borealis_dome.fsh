#version 330
#extension GL_ARB_separate_shader_objects : require

#include <minecraft:fog.glsl>
#include <minecraft:dynamictransforms.glsl>

uniform sampler2D SkyDomeA;
uniform sampler2D SkyDomeB;

layout(location = 0) in vec3 skyPosition;
layout(location = 1) in float sphereDistance;
layout(location = 2) in float cylinderDistance;
layout(location = 0) out vec4 fragColor;

void main() {
    vec3 dir = normalize(skyPosition);
    float r = dir.x / max(abs(dir.x) + abs(dir.z), 1e-6);
    float s = 0.25 * (dir.z >= 0.0 ? (1.0 - r) : (3.0 + r));
    vec2 uv = clamp(vec2(s, dir.y), 0.0, 1.0) * TextureMat[3].xy + TextureMat[3].zw;
    vec3 a = textureLod(SkyDomeA, uv, 0.0).rgb;
    float blend = TextureMat[2].w;
    vec3 lights = blend > 0.0 ? mix(a, textureLod(SkyDomeB, uv, 0.0).rgb, blend) : a;
    vec3 sky = mix(ColorModulator.rgb, lights, TextureMat[1].x);
    fragColor = apply_fog(vec4(sky, 1.0), sphereDistance, cylinderDistance, 0.0,
                         FogSkyEnd, FogSkyEnd, FogSkyEnd, FogColor);
}
