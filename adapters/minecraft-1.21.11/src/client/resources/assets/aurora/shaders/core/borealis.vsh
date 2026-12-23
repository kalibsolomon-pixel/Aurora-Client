#version 330

#moj_import <minecraft:fog.glsl>
#moj_import <minecraft:dynamictransforms.glsl>
#moj_import <minecraft:projection.glsl>

in vec3 Position;
out vec3 skyPosition;
out float sphereDistance;
out float cylinderDistance;

void main() {
    skyPosition = Position;
    gl_Position = ProjMat * ModelViewMat * vec4(Position, 1.0);
    sphereDistance = fog_spherical_distance(Position);
    cylinderDistance = fog_cylindrical_distance(Position);
}
