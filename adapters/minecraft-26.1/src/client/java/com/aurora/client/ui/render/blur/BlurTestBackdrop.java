package com.aurora.client.ui.render.blur;

import net.minecraft.client.Minecraft;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.GL30;
import org.lwjgl.opengl.GL33;

/** Per-adapter synthetic backdrop for {@link BlurTestScreen} (26.1: GL FBO + portable fallback). */
final class BlurTestBackdrop {

    private final PortableBlurRenderer.SyntheticBackdrop portable = new PortableBlurRenderer.SyntheticBackdrop();
    private int fbo;
    private int tex;
    private int w = -1, h = -1;
    private int program = -1;
    private int vao = -1;
    private int uMode = -1, uSize = -1, uScale = -1, uSlide = -1, uDetailAmp = -1;

    BlurPanelRenderer.CaptureSource render(boolean stripes, float patternScale, float slideAccum, float slideDetailAmp) {
        Minecraft mc = Minecraft.getInstance();
        float scale = patternScale > 0 ? patternScale : (float) mc.getWindow().getGuiScale();
        if (!com.aurora.client.ui.render.RenderBackend.isOpenGl()) {
            var main = com.aurora.client.adapter.NativeUi.mainTarget(mc);
            return portable.render(main.width, main.height, scale, stripes, slideAccum, slideDetailAmp);
        }
        try {
            BlurPanelRenderer.SavedGlState gl = BlurPanelRenderer.SavedGlState.save();
            try {
                ensureGl(mc);
                GL30.glBindFramebuffer(GL30.GL_FRAMEBUFFER, fbo);
                GL11.glViewport(0, 0, w, h);
                GL11.glDisable(GL11.GL_BLEND);
                GL11.glDisable(GL11.GL_DEPTH_TEST);
                GL11.glDisable(GL11.GL_CULL_FACE);
                GL11.glDisable(GL11.GL_SCISSOR_TEST);
                GL33.glBindSampler(0, 0);
                GL20.glUseProgram(program);
                GL20.glUniform1i(uMode, stripes ? 1 : 0);
                GL20.glUniform2f(uSize, w, h);
                GL20.glUniform1f(uScale, scale);
                if (uSlide >= 0) GL20.glUniform1f(uSlide, slideAccum);
                if (uDetailAmp >= 0) GL20.glUniform1f(uDetailAmp, slideDetailAmp);
                GL30.glBindVertexArray(vao);
                GL11.glDrawArrays(GL11.GL_TRIANGLES, 0, 3);
            } finally {
                gl.restore();
            }
            return new BlurPanelRenderer.CaptureSource(fbo, w, h);
        } catch (Throwable t) {
            com.aurora.client.AuroraClient.LOGGER.error("[BlurTest] synthetic backdrop failed", t);
            return null;
        }
    }

    void close() {
        portable.close();
        if (fbo != 0) { GL30.glDeleteFramebuffers(fbo); fbo = 0; }
        if (tex != 0) { GL11.glDeleteTextures(tex); tex = 0; }
        if (program > 0) { GL20.glDeleteProgram(program); program = -1; }
        if (vao > 0) { GL30.glDeleteVertexArrays(vao); vao = -1; }
        w = -1;
        h = -1;
    }

    private void ensureGl(Minecraft mc) {
        int tw = Math.max(4, com.aurora.client.adapter.NativeUi.mainTarget(mc).width);
        int th = Math.max(4, com.aurora.client.adapter.NativeUi.mainTarget(mc).height);
        if (tw == w && th == h && fbo != 0) return;
        if (fbo != 0) GL30.glDeleteFramebuffers(fbo);
        if (tex != 0) GL11.glDeleteTextures(tex);
        tex = GL11.glGenTextures();
        GL11.glBindTexture(GL11.GL_TEXTURE_2D, tex);
        GL11.glTexImage2D(GL11.GL_TEXTURE_2D, 0, GL11.GL_RGBA8, tw, th, 0,
                GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, (java.nio.ByteBuffer) null);
        GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MIN_FILTER, GL11.GL_LINEAR);
        GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MAG_FILTER, GL11.GL_LINEAR);
        fbo = GL30.glGenFramebuffers();
        GL30.glBindFramebuffer(GL30.GL_FRAMEBUFFER, fbo);
        GL30.glFramebufferTexture2D(GL30.GL_FRAMEBUFFER, GL30.GL_COLOR_ATTACHMENT0,
                GL11.GL_TEXTURE_2D, tex, 0);
        w = tw;
        h = th;
        if (program < 0) {
            String vs = """
                    #version 150
                    out vec2 vUv;
                    void main() {
                        vec2 pos = vec2(float((gl_VertexID << 1) & 2), float(gl_VertexID & 2));
                        vUv = pos;
                        gl_Position = vec4(pos * 2.0 - 1.0, 0.0, 1.0);
                    }
                    """;
            String fs = """
                    #version 150
                    in vec2 vUv;
                    out vec4 fragColor;
                    uniform int uMode;
                    uniform vec2 uSize;
                    uniform float uScale;
                    uniform float uSlide;
                    uniform float uDetailAmp;
                    float detailHash(uint x, uint y) {
                        uint h = (x * 73856093u) ^ (y * 19349663u);
                        h ^= h >> 13;
                        h *= 1274126177u;
                        h ^= h >> 16;
                        return float(h & 255u) / 255.0;
                    }
                    void main() {
                        if (uMode == 0) {
                            fragColor = vec4(0.522, 0.529, 0.549, 1.0);
                        } else {
                            float rc = uSize.y * (1.0 - vUv.y) + uSlide;
                            float band = 1.0 - step(0.5, fract(rc / (16.0 * uScale)));
                            vec3 col = mix(vec3(0.161, 0.173, 0.200),
                                           vec3(0.800, 0.812, 0.839), band);
                            float cc = uSize.x * vUv.x;
                            float accent = 1.0 - step(2.0 / 64.0, fract(cc / (64.0 * uScale)));
                            vec3 outc = mix(col, vec3(0.549, 0.290, 0.314), accent);
                            if (uDetailAmp > 0.0) {
                                float det = detailHash(uint(floor(cc)), uint(floor(rc))) - 0.5;
                                outc = clamp(outc + vec3(det * 2.0 * uDetailAmp), 0.0, 1.0);
                            }
                            fragColor = vec4(outc, 1.0);
                        }
                    }
                    """;
            int v = GL20.glCreateShader(GL20.GL_VERTEX_SHADER);
            GL20.glShaderSource(v, vs);
            GL20.glCompileShader(v);
            int f = GL20.glCreateShader(GL20.GL_FRAGMENT_SHADER);
            GL20.glShaderSource(f, fs);
            GL20.glCompileShader(f);
            int p = GL20.glCreateProgram();
            GL20.glAttachShader(p, v);
            GL20.glAttachShader(p, f);
            GL20.glLinkProgram(p);
            if (GL20.glGetProgrami(p, GL20.GL_LINK_STATUS) == GL11.GL_FALSE) {
                throw new IllegalStateException("synthetic backdrop link failed: "
                        + GL20.glGetProgramInfoLog(p, 4096));
            }
            GL20.glDeleteShader(v);
            GL20.glDeleteShader(f);
            program = p;
            uMode = GL20.glGetUniformLocation(p, "uMode");
            uSize = GL20.glGetUniformLocation(p, "uSize");
            uScale = GL20.glGetUniformLocation(p, "uScale");
            uSlide = GL20.glGetUniformLocation(p, "uSlide");
            uDetailAmp = GL20.glGetUniformLocation(p, "uDetailAmp");
            vao = GL30.glGenVertexArrays();
        }
    }
}
