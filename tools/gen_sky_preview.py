"""Render the Custom Skybox preview atlas from the world shader.

Run with Python, ModernGL and Pillow on a machine with OpenGL 3.3.
The game uses the checked-in atlas, so no preview GPU pass is needed in menus.
"""
from pathlib import Path

import moderngl
from PIL import Image

ASSETS = Path(__file__).resolve().parents[1] / "adapters/shared/src/client/resources/assets/aurora"
WIDTH, HEIGHT = 480, 96
VERTEX = """#version 330
out vec2 uv;
void main() {
    uv = vec2(gl_VertexID == 1 ? 2 : 0, gl_VertexID == 2 ? 2 : 0);
    gl_Position = vec4(uv * 2 - 1, 0, 1);
}
"""
FRAGMENT = """
in vec2 uv;
out vec4 color;
uniform vec4 settings;
uniform float span;
void main() {
    float x = (uv.x - 0.5) * span + 1.65;
    float y = uv.y * 0.84 + 0.045;
    vec3 dir = vec3(cos(x) * cos(y), sin(y), sin(x) * cos(y));
    color = vec4(borealis(dir, settings.x, settings.y, settings.z, settings.w), 1);
}
"""


def main():
    ctx = moderngl.create_standalone_context()
    shader = (ASSETS / "shaders/include/borealis.glsl").read_text(encoding="utf-8")
    program = ctx.program(vertex_shader=VERTEX, fragment_shader="#version 330\n" + shader + FRAGMENT)
    program["span"].value = 2.85
    triangle = ctx.vertex_array(program, [])
    target = ctx.simple_framebuffer((WIDTH, HEIGHT))
    target.use()
    rows = []
    # Match AuroraPreviewSetting and the enum order in AuroraConfig.
    for glow in (1, 2):
        for quality in range(3):
            for palette in range(3):
                program["settings"].value = (0, glow, quality, palette)
                triangle.render(vertices=3)
                rows.append(Image.frombytes("RGB", (WIDTH, HEIGHT), target.read(), "raw", "RGB", 0, -1).tobytes())
    atlas = Image.frombytes("RGB", (WIDTH, HEIGHT * len(rows)), b"".join(rows))
    atlas.save(ASSETS / "textures/preview/borealis.png", optimize=True)


if __name__ == "__main__":
    main()
