#version 330
#extension GL_ARB_separate_shader_objects : require

#include <aurora:borealis.glsl>

layout(std140) uniform BorealisBakeParams {
    vec4 Timing;
    vec4 Lower;
    vec4 Upper;
    vec4 Geometry;
};

layout(location = 0) out vec4 fragColor;

void main() {
    vec2 st = clamp((gl_FragCoord.xy - 0.5) / max(Geometry.xy - 1.0, vec2(1.0)), 0.0, 1.0);
    float s = st.x;
    float y = st.y;
    float r = s <= 0.5 ? (1.0 - 4.0 * s) : (4.0 * s - 3.0);
    float zAbs = 1.0 - abs(r);
    vec2 xz = normalize(vec2(r, s <= 0.5 ? zAbs : -zAbs));
    float cosElev = sqrt(max(0.0, 1.0 - y * y));
    vec3 dir = vec3(xz.x * cosElev, y, xz.y * cosElev);
    vec3 rgb = borealisBake(dir, Timing.x, Timing.y, Timing.w, Timing.z, cosElev, Lower.rgb, Upper.rgb);
    fragColor = vec4(rgb, 1.0);
}
