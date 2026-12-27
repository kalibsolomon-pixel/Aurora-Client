#version 330

layout(std140) uniform BorealisBakeParams {
    vec4 Timing;
    vec4 Lower;
    vec4 Upper;
    vec4 Geometry;
};

in vec3 Position;

void main() {
    float ndcX = mix(Geometry.z, Geometry.w, Position.x);
    float ndcY = Position.y * 2.0 - 1.0;
    gl_Position = vec4(ndcX, ndcY, 0.0, 1.0);
}
