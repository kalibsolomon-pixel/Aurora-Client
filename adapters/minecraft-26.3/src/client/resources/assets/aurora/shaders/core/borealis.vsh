#version 330
#extension GL_ARB_separate_shader_objects : require

#include <minecraft:fog.glsl>
#include <minecraft:dynamictransforms.glsl>
#include <minecraft:projection.glsl>

layout(location = 0) in vec3 Position;
layout(location = 0) out vec3 skyPosition;
layout(location = 1) out float sphereDistance;
layout(location = 2) out float cylinderDistance;

void main() {
    skyPosition = Position;
    gl_Position = ProjMat * ModelViewMat * vec4(Position, 1.0);
    sphereDistance = fog_spherical_distance(Position);
    cylinderDistance = fog_cylindrical_distance(Position);
}
