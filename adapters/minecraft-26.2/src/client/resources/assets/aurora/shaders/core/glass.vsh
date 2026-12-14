#version 150
in vec3 Position;
out vec2 vUv;
void main() {
    // Native OpenGL and Vulkan render targets share bottom-up attachment UVs (V=1 at top).
    vUv = Position.xy * 0.5 + 0.5;
    gl_Position = vec4(Position, 1.0);
}
