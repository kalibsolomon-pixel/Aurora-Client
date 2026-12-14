#version 330
#extension GL_ARB_separate_shader_objects : require
layout(std140) uniform DynamicTransforms { mat4 ModelViewMat; mat4 TextureMat; vec4 ColorModulator; vec3 ModelOffset; };
layout(location = 0) in vec2 localPos;
layout(location = 1) in vec4 vertexColor;
layout(location = 2) flat in ivec4 shapeParams;
layout(location = 0) out vec4 fragColor;

float shapeDistance(vec2 p, vec2 size, float radius, bool squircle) {
    vec2 q = abs(p - size * 0.5) - (size * 0.5 - radius);
    vec2 corner = max(q, 0.0);
    float norm;
    if (squircle) {
        vec2 c2 = corner * corner;
        float s = c2.x * c2.x * corner.x + c2.y * c2.y * corner.y;
        norm = s > 0.0 ? pow(s, 0.2) : 0.0;
    } else {
        norm = length(corner);
    }
    return norm + min(max(q.x, q.y), 0.0) - radius;
}
void main() {
    vec2 size = vec2(shapeParams.xy) / 8.0;
    float radius = float(abs(shapeParams.z)) / 16.0;
    float thickness = float(shapeParams.w) / 16.0;
    bool squircle = shapeParams.z < 0;
    float d = shapeDistance(localPos, size, radius, squircle);
    float gradD = max(length(vec2(dFdx(d), dFdy(d))), 0.0001);
    float coverage = clamp(0.5 - d / gradD, 0.0, 1.0);
    if (thickness > 0.0) {
        vec2 innerSize = size - 2.0 * thickness;
        float innerRadius = max(radius - thickness, 0.0);
        float inside = shapeDistance(localPos - thickness, innerSize, innerRadius, squircle);
        float gradInside = max(length(vec2(dFdx(inside), dFdy(inside))), 0.0001);
        coverage *= clamp(0.5 + inside / gradInside, 0.0, 1.0);
    }
    vec4 color = vertexColor * ColorModulator;
    color.a *= coverage;
    if (color.a <= 0.0) discard;
    fragColor = color;
}
