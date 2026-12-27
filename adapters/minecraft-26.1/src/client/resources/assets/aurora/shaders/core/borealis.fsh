#version 330

#moj_import <minecraft:fog.glsl>
#moj_import <minecraft:dynamictransforms.glsl>
#moj_import <aurora:borealis.glsl>

in vec3 skyPosition;
in float sphereDistance;
in float cylinderDistance;
out vec4 fragColor;

void main() {
    vec4 settings = TextureMat[0];
    vec3 lights = borealisLit(normalize(skyPosition), settings.x, settings.y, settings.z,
                              TextureMat[1].yzw, TextureMat[2].xyz);
    vec3 sky = mix(ColorModulator.rgb, lights, TextureMat[1].x);
    fragColor = apply_fog(vec4(sky, 1.0), sphereDistance, cylinderDistance, 0.0,
                         FogSkyEnd, FogSkyEnd, FogSkyEnd, FogColor);
}
