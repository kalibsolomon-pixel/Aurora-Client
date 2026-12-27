package com.aurora.client.render;

import org.joml.Matrix4f;
import org.junit.jupiter.api.Test;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL33;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.FloatBuffer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.*;
import static org.lwjgl.opengl.GL33.*;

/**
 * GPU verification and opt-in paired hardware timer benchmark ({@code AURORA_SKY_BENCH=1})
 * for the Aurora Sky cached dome and direct fallback shaders on the active Minecraft line.
 */
class AuroraSkyShaderGpuTest {

    /** Unmodified Pass 0 baseline borealis.glsl for drift-free paired A/B GPU benchmarking & PSNR checks. */
    private static final String BASELINE_BOREALIS_GLSL = """
            float auroraNoise(float x) {
                vec2 i = mod(floor(x) + vec2(0.0, 1.0), 1024.0);
                vec2 h = fract(i * 0.1031);
                h *= h + 33.33;
                h *= h + h;
                float f = fract(x);
                return mix(fract(h.x), fract(h.y), f * f * (3.0 - 2.0 * f));
            }
            vec3 curtain(float a, float y, float time, float layer, float quality, vec3 lower, vec3 upper) {
                float x = a + layer * 2.3;
                float bend = sin(3.0 * x + time) + 0.46 * cos(7.0 * x - 2.0 * time);
                float u = x + 0.13 * bend + 0.035 * sin(11.0 * x + time + bend)
                          + y * (0.10 * cos(2.0 * x) - 0.07);
                float fold = sin(13.0 * u - time) + 0.42 * sin(27.0 * u + 2.0 * time);
                float base = 0.29 + 0.10 * sin(4.0 * u + time) + 0.05 * bend + 0.041 * fold + 0.006 * sin(73.0 * u + 2.0 * fold);
                base += layer == 1.0 ? 0.23 : (layer == 2.0 ? -0.10 : 0.0);
                float d = y - base;
                float width = 0.18 + 0.07 * sin(6.0 * u + 2.0 * time + fold);
                float h = max(0.0, d) / width;
                float mantle = smoothstep(-0.03, 0.022, d) * exp(-1.8 * h);
                float halo = exp(-abs(d) * 9.0);
                float edge = exp(-abs(d - 0.012) * 67.0);
                float flux = 0.57 + 0.30 * sin(9.0 * u + time + bend) + 0.17 * cos(21.0 * u - time);
                float rays = 0.75 + 0.50 * sin(54.0 * u + fold + 3.0 * time) * sin(31.0 * u - time);
                if (quality > 0.5) {
                    float texel = u * (1024.0 / 6.28318530718) + 3.0 * sin(17.0 * u + time);
                    vec2 delta = abs(vec2(dFdx(texel), dFdy(texel)));
                    float footprint = length(min(delta, abs(1024.0 - delta)));
                    rays *= 1.0 + (auroraNoise(texel) - 0.5) * (1.0 - smoothstep(0.5, 1.6, footprint));
                    if (quality > 1.5) {
                        rays *= 1.0 + (auroraNoise(texel * 3.0) - 0.5) * (1.0 - smoothstep(0.2, 0.65, footprint));
                    }
                }
                vec3 column = mix(lower, upper, smoothstep(0.15, 1.3, h));
                return flux * (column * (mantle * (0.45 + 0.85 * rays) + 0.24 * halo)
                             + lower * (0.48 * edge + 0.09 * halo)
                             + upper * smoothstep(0.25, 1.1, h) * exp(-0.83 * h) * rays * 0.68);
            }
            vec3 borealis(vec3 dir, float time, float glow, float quality, float palette) {
                float y = dir.y;
                float a = atan(dir.z, dir.x == 0.0 ? 0.000001 : dir.x);
                vec3 lower = vec3(0.18, 1.0, 0.49);
                vec3 upper = vec3(0.55, 0.26, 1.0);
                if (palette == 1.0) {
                    lower = vec3(0.08, 0.89, 1.0);
                    upper = vec3(0.26, 0.40, 1.0);
                } else if (palette == 2.0) {
                    lower = vec3(0.61, 0.34, 1.0);
                    upper = vec3(1.0, 0.25, 0.61);
                }
                vec3 light = curtain(a, y, time, 0.0, quality, lower, upper);
                if (quality > 0.5) light += 0.65 * curtain(a, y, -time, 1.0, quality, mix(lower, upper, 0.38), upper);
                if (quality > 1.5) light += 0.48 * curtain(a, y, time, 2.0, quality, lower, upper);
                vec3 night = mix(vec3(0.052, 0.15, 0.24), vec3(0.012, 0.019, 0.076), smoothstep(0.0, 0.73, y));
                light *= smoothstep(0.02, 0.19, y) * (1.0 - smoothstep(0.75, 0.995, y));
                return night + (1.0 - night) * (1.0 - exp(-light * glow * 2.05));
            }
            """;

    private static String auroraSource(String path) throws IOException {
        try (var stream = AuroraSkyShaderGpuTest.class.getResourceAsStream("/assets/aurora/shaders/" + path)) {
            assertNotNull(stream, path);
            return new String(stream.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8);
        }
    }

    private static String expandMinecraft(String source, Set<String> seen) {
        Matcher m = Pattern.compile("(?m)^[ \\t]*#(?:include|moj_import)[ \\t]*<minecraft:([^>]+)>[ \\t]*$").matcher(source);
        StringBuilder out = new StringBuilder();
        while (m.find()) {
            String body = seen.add(m.group(1))
                    ? expandMinecraft(GradientDitherTest.vanilla("shaders/include/" + m.group(1)), seen).replaceAll("(?m)^#version.*$", "")
                    : "";
            m.appendReplacement(out, Matcher.quoteReplacement(body));
        }
        m.appendTail(out);
        return out.toString();
    }

    private static String injectDefine(String source, String defineLine) {
        int line = source.indexOf('\n') + 1;
        return source.substring(0, line) + defineLine + "\n" + source.substring(line);
    }

    private static String expandDirectFragment(int quality) throws IOException {
        String base = expandMinecraft(auroraSource("core/borealis.fsh"), new HashSet<>())
                .replaceAll("(?m)^#(?:include|moj_import) <aurora:borealis[.]glsl>\\r?$",
                        Matcher.quoteReplacement(auroraSource("include/borealis.glsl")));
        return quality < 0 ? base : injectDefine(base, "#define AURORA_QUALITY " + quality);
    }

    private static String expandBaselineFragment() throws IOException {
        return expandMinecraft(auroraSource("core/borealis.fsh"), new HashSet<>())
                .replaceAll("(?m)^#(?:include|moj_import) <aurora:borealis[.]glsl>\\r?$",
                        Matcher.quoteReplacement(BASELINE_BOREALIS_GLSL))
                .replace("borealisLit(normalize(skyPosition), settings.x, settings.y, settings.z,\n                              TextureMat[1].yzw, TextureMat[2].xyz)",
                        "borealis(normalize(skyPosition), settings.x, settings.y, settings.z, settings.w)");
    }

    private static String expandBakeFragment(int quality) throws IOException {
        String base = auroraSource("core/borealis_bake.fsh")
                .replaceAll("(?m)^#(?:include|moj_import) <aurora:borealis[.]glsl>\\r?$",
                        Matcher.quoteReplacement(auroraSource("include/borealis.glsl")));
        return injectDefine(base, "#define AURORA_QUALITY " + quality);
    }

    private static String expandDomeFragment() throws IOException {
        return expandMinecraft(auroraSource("core/borealis_dome.fsh"), new HashSet<>());
    }

    private static String expandBorealisVertex() throws IOException {
        return expandMinecraft(auroraSource("core/borealis.vsh"), new HashSet<>());
    }

    private static int compile(int type, String source) {
        int s = glCreateShader(type);
        glShaderSource(s, source);
        glCompileShader(s);
        assertEquals(GL_TRUE, glGetShaderi(s, GL_COMPILE_STATUS), glGetShaderInfoLog(s));
        return s;
    }

    private static int link(String vs, String fs) {
        int v = compile(GL_VERTEX_SHADER, vs);
        int f = compile(GL_FRAGMENT_SHADER, fs);
        int p = glCreateProgram();
        glAttachShader(p, v);
        glAttachShader(p, f);
        glLinkProgram(p);
        glDeleteShader(v);
        glDeleteShader(f);
        assertEquals(GL_TRUE, glGetProgrami(p, GL_LINK_STATUS), glGetProgramInfoLog(p));
        return p;
    }

    private static final class Ubo {
        final int buffer;
        final ByteBuffer data;
        final int program;

        Ubo(int program, String blockName, int binding) {
            this.program = program;
            int idx = glGetUniformBlockIndex(program, blockName);
            if (idx == GL_INVALID_INDEX) {
                this.buffer = 0;
                this.data = null;
                return;
            }
            int size = glGetActiveUniformBlocki(program, idx, GL_UNIFORM_BLOCK_DATA_SIZE);
            this.data = BufferUtils.createByteBuffer(size);
            this.buffer = glGenBuffers();
            glBindBuffer(GL_UNIFORM_BUFFER, buffer);
            glBufferData(GL_UNIFORM_BUFFER, size, GL_DYNAMIC_DRAW);
            glBindBufferBase(GL_UNIFORM_BUFFER, binding, buffer);
            glUniformBlockBinding(program, idx, binding);
        }

        void set(String name, float... vals) {
            if (buffer == 0) return;
            int u = glGetUniformIndices(program, name);
            if (u == GL_INVALID_INDEX) return;
            int off = glGetActiveUniformsi(program, u, GL_UNIFORM_OFFSET);
            for (int i = 0; i < vals.length; i++) data.putFloat(off + i * 4, vals[i]);
        }

        void setMatrix(String name, Matrix4f m) {
            if (buffer == 0) return;
            float[] arr = new float[16];
            m.get(arr);
            set(name, arr);
        }

        void upload() {
            if (buffer == 0) return;
            data.position(0);
            glBindBuffer(GL_UNIFORM_BUFFER, buffer);
            glBufferSubData(GL_UNIFORM_BUFFER, 0, data);
        }

        void bind(int binding) {
            if (buffer != 0) glBindBufferBase(GL_UNIFORM_BUFFER, binding, buffer);
        }

        void close() {
            if (buffer != 0) glDeleteBuffers(buffer);
        }
    }

    private static int[] buildSkyDiscVao() {
        FloatBuffer verts = BufferUtils.createFloatBuffer(10 * 3);
        verts.put(0f).put(16f).put(0f);
        for (int deg = -180; deg <= 180; deg += 45) {
            double rad = Math.toRadians(deg);
            verts.put((float) (512.0 * Math.cos(rad)))
                    .put(16f)
                    .put((float) (512.0 * Math.sin(rad)));
        }
        verts.flip();
        int vao = glGenVertexArrays();
        int vbo = glGenBuffers();
        glBindVertexArray(vao);
        glBindBuffer(GL_ARRAY_BUFFER, vbo);
        glBufferData(GL_ARRAY_BUFFER, verts, GL_STATIC_DRAW);
        glEnableVertexAttribArray(0);
        glVertexAttribPointer(0, 3, GL_FLOAT, false, 12, 0L);
        glBindVertexArray(0);
        return new int[]{vao, vbo};
    }

    private static int[] buildUnitQuadVao() {
        FloatBuffer verts = BufferUtils.createFloatBuffer(6 * 3);
        verts.put(0f).put(0f).put(0f);
        verts.put(1f).put(0f).put(0f);
        verts.put(1f).put(1f).put(0f);
        verts.put(0f).put(0f).put(0f);
        verts.put(1f).put(1f).put(0f);
        verts.put(0f).put(1f).put(0f);
        verts.flip();
        int vao = glGenVertexArrays();
        int vbo = glGenBuffers();
        glBindVertexArray(vao);
        glBindBuffer(GL_ARRAY_BUFFER, vbo);
        glBufferData(GL_ARRAY_BUFFER, verts, GL_STATIC_DRAW);
        glEnableVertexAttribArray(0);
        glVertexAttribPointer(0, 3, GL_FLOAT, false, 12, 0L);
        glBindVertexArray(0);
        return new int[]{vao, vbo};
    }

    private static int[] makeFbo(int w, int h, boolean linear) {
        int tex = glGenTextures();
        glBindTexture(GL_TEXTURE_2D, tex);
        glTexImage2D(GL_TEXTURE_2D, 0, GL_RGBA8, w, h, 0, GL_RGBA, GL_UNSIGNED_BYTE, (ByteBuffer) null);
        int filter = linear ? GL_LINEAR : GL_NEAREST;
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MIN_FILTER, filter);
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MAG_FILTER, filter);
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_S, GL_CLAMP_TO_EDGE);
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_T, GL_CLAMP_TO_EDGE);
        int fbo = glGenFramebuffers();
        glBindFramebuffer(GL_FRAMEBUFFER, fbo);
        glFramebufferTexture2D(GL_FRAMEBUFFER, GL_COLOR_ATTACHMENT0, GL_TEXTURE_2D, tex, 0);
        assertEquals(GL_FRAMEBUFFER_COMPLETE, glCheckFramebufferStatus(GL_FRAMEBUFFER));
        return new int[]{fbo, tex};
    }

    private static Matrix4f viewMatrix(float yawDeg, float pitchDeg) {
        return new Matrix4f()
                .rotateX((float) Math.toRadians(pitchDeg))
                .rotateY((float) Math.toRadians(yawDeg));
    }

    private static Matrix4f projMatrix(int w, int h, float fovDeg) {
        return new Matrix4f().perspective((float) Math.toRadians(fovDeg), (float) w / h, 0.05f, 1024f);
    }

    private static float[] paletteLower(int palette) {
        return switch (palette) {
            case 1 -> new float[]{0.08f, 0.89f, 1.0f};
            case 2 -> new float[]{0.61f, 0.34f, 1.0f};
            default -> new float[]{0.18f, 1.0f, 0.49f};
        };
    }

    private static float[] paletteUpper(int palette) {
        return switch (palette) {
            case 1 -> new float[]{0.26f, 0.40f, 1.0f};
            case 2 -> new float[]{1.0f, 0.25f, 0.61f};
            default -> new float[]{0.55f, 0.26f, 1.0f};
        };
    }

    /** Unified TextureMat layout matching AuroraSky.parameters(blend, w, h). */
    private static Matrix4f unifiedParams(float phase, float glow, int quality, int palette,
                                          float fade, float blend, int width, int height) {
        float[] lo = paletteLower(palette);
        float[] up = paletteUpper(palette);
        float sx = width > 0 ? (width - 1f) / width : 1f;
        float sy = height > 0 ? (height - 1f) / height : 1f;
        float ox = width > 0 ? 0.5f / width : 0f;
        float oy = height > 0 ? 0.5f / height : 0f;
        return new Matrix4f()
                .m00(phase).m01(glow).m02(quality).m03(palette)
                .m10(fade).m11(lo[0]).m12(lo[1]).m13(lo[2])
                .m20(up[0]).m21(up[1]).m22(up[2]).m23(blend)
                .m30(sx).m31(sy).m32(ox).m33(oy);
    }

    private static void setupSkyUniforms(Ubo fog, Ubo proj, Ubo dyn, Matrix4f pMat, Matrix4f mvMat, Matrix4f texMat) {
        fog.set("FogColor", 0.03f, 0.05f, 0.11f, 1.0f);
        fog.set("FogEnvironmentalStart", 1e9f);
        fog.set("FogEnvironmentalEnd", 1e9f);
        fog.set("FogRenderDistanceStart", 1e9f);
        fog.set("FogRenderDistanceEnd", 1e9f);
        fog.set("FogSkyEnd", 2000f);
        fog.set("FogCloudsEnd", 1e9f);
        fog.upload();

        proj.setMatrix("ProjMat", pMat);
        proj.upload();

        dyn.setMatrix("ModelViewMat", mvMat);
        dyn.setMatrix("TextureMat", texMat);
        dyn.set("ColorModulator", 0.05f, 0.08f, 0.18f, 1.0f);
        dyn.set("ModelOffset", 0f, 0f, 0f);
        dyn.upload();
    }

    private static void bakeDomeSlice(int bakeProg, Ubo bakeUbo, int quadVao, int domeFbo,
                                      int domeW, int domeH, int colStart, int colEnd,
                                      float phase, float glow, int quality, int palette, float pixelRad) {
        float[] lo = paletteLower(palette);
        float[] up = paletteUpper(palette);
        float ndcX0 = (colStart * 2.0f) / domeW - 1.0f;
        float ndcX1 = (colEnd * 2.0f) / domeW - 1.0f;
        glBindFramebuffer(GL_FRAMEBUFFER, domeFbo);
        glViewport(0, 0, domeW, domeH);
        glUseProgram(bakeProg);
        bakeUbo.bind(0);
        bakeUbo.set("Timing", phase, glow, pixelRad, (float) quality);
        bakeUbo.set("Lower", lo[0], lo[1], lo[2], 0f);
        bakeUbo.set("Upper", up[0], up[1], up[2], 0f);
        bakeUbo.set("Geometry", (float) domeW, (float) domeH, ndcX0, ndcX1);
        bakeUbo.upload();
        glBindVertexArray(quadVao);
        glDrawArrays(GL_TRIANGLES, 0, 6);
    }

    private static byte[] readPixels(int w, int h) {
        ByteBuffer buf = BufferUtils.createByteBuffer(w * h * 4);
        glReadPixels(0, 0, w, h, GL_RGBA, GL_UNSIGNED_BYTE, buf);
        byte[] out = new byte[w * h * 4];
        buf.get(out);
        return out;
    }

    private static void savePng(Path path, byte[] rgba, int w, int h) throws IOException {
        Files.createDirectories(path.getParent());
        BufferedImage img = new BufferedImage(w, h, BufferedImage.TYPE_INT_RGB);
        for (int y = 0; y < h; y++) {
            int srcY = h - 1 - y;
            for (int x = 0; x < w; x++) {
                int i = (srcY * w + x) * 4;
                img.setRGB(x, y, ((rgba[i] & 0xFF) << 16) | ((rgba[i + 1] & 0xFF) << 8) | (rgba[i + 2] & 0xFF));
            }
        }
        ImageIO.write(img, "png", path.toFile());
    }

    private static double[] compareBuffers(byte[] got, byte[] ref, Path diffPath, int w, int h) throws IOException {
        BufferedImage diffImg = diffPath != null ? new BufferedImage(w, h, BufferedImage.TYPE_INT_RGB) : null;
        double sumAbs = 0, sumSq = 0;
        int maxDiff = 0;
        int[] hist = new int[256];
        int total = w * h * 3;
        for (int y = 0; y < h; y++) {
            int srcY = h - 1 - y;
            for (int x = 0; x < w; x++) {
                int i = (srcY * w + x) * 4;
                int dr = Math.abs((got[i] & 0xFF) - (ref[i] & 0xFF));
                int dg = Math.abs((got[i + 1] & 0xFF) - (ref[i + 1] & 0xFF));
                int db = Math.abs((got[i + 2] & 0xFF) - (ref[i + 2] & 0xFF));
                sumAbs += dr + dg + db;
                sumSq += dr * dr + dg * dg + db * db;
                maxDiff = Math.max(maxDiff, Math.max(dr, Math.max(dg, db)));
                hist[dr]++; hist[dg]++; hist[db]++;
                if (diffImg != null) {
                    diffImg.setRGB(x, y, (Math.min(255, dr * 10) << 16) | (Math.min(255, dg * 10) << 8) | Math.min(255, db * 10));
                }
            }
        }
        if (diffPath != null) {
            Files.createDirectories(diffPath.getParent());
            ImageIO.write(diffImg, "png", diffPath.toFile());
        }
        int p99Threshold = (int) Math.ceil(total * 0.99);
        int seen = 0, p99 = 0;
        for (int d = 0; d < 256; d++) {
            seen += hist[d];
            if (seen >= p99Threshold) { p99 = d; break; }
        }
        double mae = sumAbs / total;
        double rmse = Math.sqrt(sumSq / total);
        double psnr = rmse == 0 ? 99.0 : 20.0 * Math.log10(255.0 / rmse);
        return new double[]{mae, rmse, psnr, p99, maxDiff};
    }

    @Test
    void domeAndDirectShadersMatchBaselineAcrossAllTiersSeamsSlicesAndFlip() throws IOException {
        try (var ignored = HiddenGlContext.open("Aurora sky dome verification")) {
            int w = 480, h = 270;
            int[] targetFbo = makeFbo(w, h, false);
            int[] disc = buildSkyDiscVao();
            int[] quad = buildUnitQuadVao();

            String skyVs = expandBorealisVertex();
            String bakeVs = auroraSource("core/borealis_bake.vsh");
            // Flipped-Y vertex shader simulates VulkanMod's negative-height viewport orientation
            String flippedBakeVs = bakeVs.replace("float ndcY = Position.y * 2.0 - 1.0;",
                    "float ndcY = 1.0 - Position.y * 2.0;");

            int baselineProg = link(skyVs, expandBaselineFragment());
            int domeProg = link(skyVs, expandDomeFragment());
            glUseProgram(domeProg);
            glUniform1i(glGetUniformLocation(domeProg, "SkyDomeA"), 0);
            glUniform1i(glGetUniformLocation(domeProg, "SkyDomeB"), 1);

            int[] bakeProgs = {
                    link(bakeVs, expandBakeFragment(0)),
                    link(bakeVs, expandBakeFragment(1)),
                    link(bakeVs, expandBakeFragment(2))
            };
            int flippedBakeProg = link(flippedBakeVs, expandBakeFragment(1));
            int[] directProgs = {
                    link(skyVs, expandDirectFragment(0)),
                    link(skyVs, expandDirectFragment(1)),
                    link(skyVs, expandDirectFragment(2))
            };
            // Verify unspecialized preview path compiles cleanly
            glDeleteProgram(link(skyVs, expandDirectFragment(-1)));

            Ubo baseFog = new Ubo(baselineProg, "Fog", 0);
            Ubo baseProj = new Ubo(baselineProg, "Projection", 1);
            Ubo baseDyn = new Ubo(baselineProg, "DynamicTransforms", 2);
            Ubo domeFog = new Ubo(domeProg, "Fog", 0);
            Ubo domeProj = new Ubo(domeProg, "Projection", 1);
            Ubo domeDyn = new Ubo(domeProg, "DynamicTransforms", 2);
            Ubo flippedBakeUbo = new Ubo(flippedBakeProg, "BorealisBakeParams", 0);
            Ubo[] bakeUbos = new Ubo[3], dirFog = new Ubo[3], dirProj = new Ubo[3], dirDyn = new Ubo[3];
            for (int q = 0; q < 3; q++) {
                bakeUbos[q] = new Ubo(bakeProgs[q], "BorealisBakeParams", 0);
                dirFog[q] = new Ubo(directProgs[q], "Fog", 0);
                dirProj[q] = new Ubo(directProgs[q], "Projection", 1);
                dirDyn[q] = new Ubo(directProgs[q], "DynamicTransforms", 2);
            }

            glDisable(GL_DEPTH_TEST);
            glDisable(GL_CULL_FACE);

            float pixelRad = (float) (2.0 * Math.tan(Math.toRadians(75.0) * 0.5) / h);
            Matrix4f p75 = projMatrix(w, h, 75f);
            Matrix4f p18 = projMatrix(w, h, 18f);

            // 1. Direct fallback shader parity across ALL 3 qualities (LOW, HIGH, ULTRA)
            for (int q = 0; q < 3; q++) {
                Matrix4f mv = viewMatrix(25f, -32f);
                Matrix4f texMat = unifiedParams(1.2f, 1.0f, q, 0, 1.0f, 0f, 0, 0);
                glBindFramebuffer(GL_FRAMEBUFFER, targetFbo[0]);
                glViewport(0, 0, w, h);
                glUseProgram(baselineProg);
                baseFog.bind(0); baseProj.bind(1); baseDyn.bind(2);
                setupSkyUniforms(baseFog, baseProj, baseDyn, p75, mv, texMat);
                glClearColor(0f, 0f, 0f, 1f);
                glClear(GL_COLOR_BUFFER_BIT);
                glBindVertexArray(disc[0]);
                glDrawArrays(GL_TRIANGLE_FAN, 0, 10);
                byte[] refPx = readPixels(w, h);

                glUseProgram(directProgs[q]);
                dirFog[q].bind(0); dirProj[q].bind(1); dirDyn[q].bind(2);
                setupSkyUniforms(dirFog[q], dirProj[q], dirDyn[q], p75, mv, texMat);
                glClear(GL_COLOR_BUFFER_BIT);
                glBindVertexArray(disc[0]);
                glDrawArrays(GL_TRIANGLE_FAN, 0, 10);
                byte[] gotPx = readPixels(w, h);

                double[] stats = compareBuffers(gotPx, refPx, null, w, h);
                assertTrue(stats[2] >= 52.0, "Direct fallback q=" + q + " PSNR too low: " + stats[2]);
            }

            // 2. Full bake vs 13-slice reconstruction AND Y-flipped viewport must produce identical bytes
            int testW = 2048, testH = AuroraSkyDomeSchedule.DOME_HEIGHT;
            int[] wholeFbo = makeFbo(testW, testH, true);
            int[] slicedFbo = makeFbo(testW, testH, true);
            bakeDomeSlice(bakeProgs[1], bakeUbos[1], quad[0], wholeFbo[0], testW, testH, 0, testW,
                    1.2f, 1.0f, 1, 0, pixelRad);
            glBindFramebuffer(GL_FRAMEBUFFER, wholeFbo[0]);
            byte[] wholeBytes = readPixels(testW, testH);

            int slices = 13;
            int sliceW = (testW + slices - 1) / slices;
            for (int s = 0; s < slices; s++) {
                int c0 = s * sliceW;
                int c1 = Math.min(testW, c0 + sliceW);
                bakeDomeSlice(bakeProgs[1], bakeUbos[1], quad[0], slicedFbo[0], testW, testH, c0, c1,
                        1.2f, 1.0f, 1, 0, pixelRad);
            }
            glBindFramebuffer(GL_FRAMEBUFFER, slicedFbo[0]);
            byte[] slicedBytes = readPixels(testW, testH);
            assertArrayEquals(wholeBytes, slicedBytes, "13-slice dome bake must match full bake byte-for-byte");

            // Flipped NDC Y bake (VulkanMod negative-height viewport) must also produce identical bytes
            bakeDomeSlice(flippedBakeProg, flippedBakeUbo, quad[0], slicedFbo[0], testW, testH, 0, testW,
                    1.2f, 1.0f, 1, 0, pixelRad);
            glBindFramebuffer(GL_FRAMEBUFFER, slicedFbo[0]);
            byte[] flippedBytes = readPixels(testW, testH);
            assertArrayEquals(wholeBytes, flippedBytes, "Flipped-Y bake must produce identical dome bytes via gl_FragCoord");
            glDeleteFramebuffers(wholeFbo[0]); glDeleteTextures(wholeFbo[1]);
            glDeleteFramebuffers(slicedFbo[0]); glDeleteTextures(slicedFbo[1]);

            // 3. Cached dome parity across LOW, HIGH, ULTRA, seams (-X/+X), crossfade, and 18-deg zoom
            for (int q = 0; q <= 2; q++) {
                int domeW = AuroraSkyDomeSchedule.domeWidth(q);
                int domeH = AuroraSkyDomeSchedule.DOME_HEIGHT;
                float span = AuroraSkyDomeSchedule.maxPhaseGap(q);
                int[] domeA = makeFbo(domeW, domeH, true);
                int[] domeB = makeFbo(domeW, domeH, true);
                bakeDomeSlice(bakeProgs[q], bakeUbos[q], quad[0], domeA[0], domeW, domeH, 0, domeW,
                        1.200f, 1.0f, q, 0, pixelRad);
                bakeDomeSlice(bakeProgs[q], bakeUbos[q], quad[0], domeB[0], domeW, domeH, 0, domeW,
                        1.200f + span, 1.0f, q, 0, pixelRad);

                record ViewCheck(String name, Matrix4f proj, Matrix4f mv, float phase, float blend, double minPsnr) {}
                ViewCheck[] checks = q == 1 ? new ViewCheck[]{
                        new ViewCheck("high_minusX_seam", p75, viewMatrix(-90f, -32f), 1.200f, 0.0f, 44.0),
                        new ViewCheck("high_plusX_seam",  p75, viewMatrix(90f, -32f),  1.200f, 0.0f, 44.0),
                        new ViewCheck("high_crossfade",   p75, viewMatrix(25f, -32f),  1.200f + span * 0.5f, 0.5f, 44.0),
                        new ViewCheck("high_zoom18",      p18, viewMatrix(25f, -32f),  1.200f, 0.0f, 40.0),
                } : new ViewCheck[]{
                        new ViewCheck("q" + q + "_still",     p75, viewMatrix(25f, -32f), 1.200f, 0.0f, q == 0 ? 50.0 : 41.0),
                        new ViewCheck("q" + q + "_crossfade", p75, viewMatrix(25f, -32f), 1.200f + span * 0.5f, 0.5f, q == 0 ? 48.0 : 40.0),
                };

                for (ViewCheck c : checks) {
                    glBindFramebuffer(GL_FRAMEBUFFER, targetFbo[0]);
                    glViewport(0, 0, w, h);
                    glUseProgram(baselineProg);
                    baseFog.bind(0); baseProj.bind(1); baseDyn.bind(2);
                    setupSkyUniforms(baseFog, baseProj, baseDyn, c.proj, c.mv,
                            unifiedParams(c.phase, 1.0f, q, 0, 1.0f, 0f, 0, 0));
                    glClearColor(0f, 0f, 0f, 1f);
                    glClear(GL_COLOR_BUFFER_BIT);
                    glBindVertexArray(disc[0]);
                    glDrawArrays(GL_TRIANGLE_FAN, 0, 10);
                    byte[] refPx = readPixels(w, h);

                    glUseProgram(domeProg);
                    domeFog.bind(0); domeProj.bind(1); domeDyn.bind(2);
                    glActiveTexture(GL_TEXTURE0); glBindTexture(GL_TEXTURE_2D, domeA[1]);
                    glActiveTexture(GL_TEXTURE1); glBindTexture(GL_TEXTURE_2D, domeB[1]);
                    setupSkyUniforms(domeFog, domeProj, domeDyn, c.proj, c.mv,
                            unifiedParams(c.phase, 1.0f, q, 0, 1.0f, c.blend, domeW, domeH));
                    glClear(GL_COLOR_BUFFER_BIT);
                    glBindVertexArray(disc[0]);
                    glDrawArrays(GL_TRIANGLE_FAN, 0, 10);
                    byte[] gotPx = readPixels(w, h);

                    double[] stats = compareBuffers(gotPx, refPx, null, w, h);
                    assertTrue(stats[2] >= c.minPsnr,
                            c.name + " PSNR too low: " + stats[2] + " dB (MAE=" + stats[0] + ", max=" + stats[4] + ")");
                }

                if (q == 1) {
                    // Fade = 0 on dome shader must leave pure ColorModulator
                    glBindFramebuffer(GL_FRAMEBUFFER, targetFbo[0]);
                    glViewport(0, 0, w, h);
                    glUseProgram(domeProg);
                    domeFog.bind(0); domeProj.bind(1); domeDyn.bind(2);
                    glActiveTexture(GL_TEXTURE0); glBindTexture(GL_TEXTURE_2D, domeA[1]);
                    glActiveTexture(GL_TEXTURE1); glBindTexture(GL_TEXTURE_2D, domeB[1]);
                    setupSkyUniforms(domeFog, domeProj, domeDyn, p75, viewMatrix(25f, -32f),
                            unifiedParams(1.2f, 1.0f, 1, 0, 0.0f, 0.5f, domeW, domeH));
                    domeFog.set("FogColor", 0f, 0f, 0f, 0f);
                    domeFog.upload();
                    glClear(GL_COLOR_BUFFER_BIT);
                    glBindVertexArray(disc[0]);
                    glDrawArrays(GL_TRIANGLE_FAN, 0, 10);
                    byte[] faded = readPixels(w, h);
                    int center = ((h / 2) * w + (w / 2)) * 4;
                    assertTrue(Math.abs((faded[center] & 0xFF) - Math.round(0.05f * 255)) <= 2);
                    assertTrue(Math.abs((faded[center + 1] & 0xFF) - Math.round(0.08f * 255)) <= 2);
                    assertTrue(Math.abs((faded[center + 2] & 0xFF) - Math.round(0.18f * 255)) <= 2);
                }

                glDeleteFramebuffers(domeA[0]); glDeleteTextures(domeA[1]);
                glDeleteFramebuffers(domeB[0]); glDeleteTextures(domeB[1]);
            }

            assertEquals(GL_NO_ERROR, glGetError());
            glDeleteFramebuffers(targetFbo[0]); glDeleteTextures(targetFbo[1]);
            baseFog.close(); baseProj.close(); baseDyn.close();
            domeFog.close(); domeProj.close(); domeDyn.close();
            flippedBakeUbo.close();
            for (int q = 0; q < 3; q++) {
                bakeUbos[q].close(); dirFog[q].close(); dirProj[q].close(); dirDyn[q].close();
                glDeleteProgram(bakeProgs[q]);
                glDeleteProgram(directProgs[q]);
            }
            glDeleteProgram(flippedBakeProg);
            glDeleteProgram(baselineProg);
            glDeleteProgram(domeProg);
            glDeleteVertexArrays(disc[0]); glDeleteBuffers(disc[1]);
            glDeleteVertexArrays(quad[0]); glDeleteBuffers(quad[1]);
        }
    }

    @Test
    void benchmarkPairedBaselineVsCachedDomeAndVisualDiff() throws IOException {
        if (!"1".equals(System.getenv("AURORA_SKY_BENCH"))) return;

        String dumpDirEnv = System.getenv("AURORA_SKY_DUMP_DIR");
        Path dumpDir = dumpDirEnv != null && !dumpDirEnv.isBlank() ? Path.of(dumpDirEnv) : null;

        try (var ignored = HiddenGlContext.open("Aurora sky paired GPU benchmark")) {
            System.out.println("[sky-bench] GPU=" + glGetString(GL_RENDERER) + " GL=" + glGetString(GL_VERSION));

            int[] disc = buildSkyDiscVao();
            int[] quad = buildUnitQuadVao();
            String skyVs = expandBorealisVertex();
            String bakeVs = auroraSource("core/borealis_bake.vsh");

            int vanillaProg = link(
                    expandMinecraft(GradientDitherTest.vanilla("shaders/core/sky.vsh"), new HashSet<>()),
                    expandMinecraft(GradientDitherTest.vanilla("shaders/core/sky.fsh"), new HashSet<>()));
            int baselineProg = link(skyVs, expandBaselineFragment());
            int domeProg = link(skyVs, expandDomeFragment());
            glUseProgram(domeProg);
            glUniform1i(glGetUniformLocation(domeProg, "SkyDomeA"), 0);
            glUniform1i(glGetUniformLocation(domeProg, "SkyDomeB"), 1);

            int[] directProgs = {
                    link(skyVs, expandDirectFragment(0)),
                    link(skyVs, expandDirectFragment(1)),
                    link(skyVs, expandDirectFragment(2))
            };
            int[] bakeProgs = {
                    link(bakeVs, expandBakeFragment(0)),
                    link(bakeVs, expandBakeFragment(1)),
                    link(bakeVs, expandBakeFragment(2))
            };

            Ubo vFog = new Ubo(vanillaProg, "Fog", 0), vProj = new Ubo(vanillaProg, "Projection", 1), vDyn = new Ubo(vanillaProg, "DynamicTransforms", 2);
            Ubo bFog = new Ubo(baselineProg, "Fog", 0), bProj = new Ubo(baselineProg, "Projection", 1), bDyn = new Ubo(baselineProg, "DynamicTransforms", 2);
            Ubo dFog = new Ubo(domeProg, "Fog", 0), dProj = new Ubo(domeProg, "Projection", 1), dDyn = new Ubo(domeProg, "DynamicTransforms", 2);
            Ubo[] dirFog = new Ubo[3], dirProj = new Ubo[3], dirDyn = new Ubo[3], bakeUbo = new Ubo[3];
            for (int q = 0; q < 3; q++) {
                dirFog[q] = new Ubo(directProgs[q], "Fog", 0);
                dirProj[q] = new Ubo(directProgs[q], "Projection", 1);
                dirDyn[q] = new Ubo(directProgs[q], "DynamicTransforms", 2);
                bakeUbo[q] = new Ubo(bakeProgs[q], "BorealisBakeParams", 0);
            }

            int[][][] domes = new int[3][3][];
            for (int q = 0; q < 3; q++) {
                int dw = AuroraSkyDomeSchedule.domeWidth(q);
                int dh = AuroraSkyDomeSchedule.DOME_HEIGHT;
                for (int s = 0; s < 3; s++) {
                    domes[q][s] = makeFbo(dw, dh, true);
                    bakeDomeSlice(bakeProgs[q], bakeUbo[q], quad[0], domes[q][s][0], dw, dh, 0, dw,
                            0.5f + s * AuroraSkyDomeSchedule.maxPhaseGap(q), 1.0f, q, 0, 0.0013f);
                }
            }

            glDisable(GL_DEPTH_TEST);
            glDisable(GL_CULL_FACE);

            int query = glGenQueries();
            int[][] resolutions = {{1920, 1080}, {2560, 1440}};
            float[] pitches = {-35f, 0f};
            String[] pitchNames = {"up35", "horizon0"};
            String[] qNames = {"LOW", "HIGH", "ULTRA"};

            glFinish();
            for (int q = 0; q < 3; q++) {
                int dw = AuroraSkyDomeSchedule.domeWidth(q);
                int dh = AuroraSkyDomeSchedule.DOME_HEIGHT;
                double[] cold = new double[40];
                for (int t = 0; t < 40; t++) {
                    glBeginQuery(GL33.GL_TIME_ELAPSED, query);
                    bakeDomeSlice(bakeProgs[q], bakeUbo[q], quad[0], domes[q][2][0], dw, dh, 0, dw,
                            0.5f + t * 0.01f, 1.0f, q, 0, 0.0013f);
                    glEndQuery(GL33.GL_TIME_ELAPSED);
                    cold[t] = glGetQueryObjecti64(query, GL_QUERY_RESULT) / 1000.0;
                }
                System.out.printf(Locale.ROOT,
                        "[sky-bench] COLD_FULL_BAKE %-5s (%dx%d) median=%7.2f us  p95=%7.2f us%n",
                        qNames[q], dw, dh, median(cold), percentile(cold, 0.95));
            }

            for (int[] res : resolutions) {
                int w = res[0], h = res[1];
                int[] mainFbo = makeFbo(w, h, false);
                Matrix4f pMat = projMatrix(w, h, 70f);
                float pixelRad = (float) (2.0 * Math.tan(Math.toRadians(70.0) * 0.5) / h);

                for (int pi = 0; pi < pitches.length; pi++) {
                    Matrix4f mvMat = viewMatrix(25f, pitches[pi]);
                    glBindFramebuffer(GL_FRAMEBUFFER, mainFbo[0]);
                    glViewport(0, 0, w, h);
                    glUseProgram(baselineProg);
                    bFog.bind(0); bProj.bind(1); bDyn.bind(2);
                    setupSkyUniforms(bFog, bProj, bDyn, pMat, mvMat, unifiedParams(1.2f, 1.0f, 2, 0, 1.0f, 0f, 0, 0));
                    glBindVertexArray(disc[0]);
                    for (int i = 0; i < 80; i++) glDrawArrays(GL_TRIANGLE_FAN, 0, 10);
                    glFinish();

                    // Modes: 0=VAN, 1=BASE, 2=DIRECT, 3=DOME8, 4=DOME16, 5=IDLE_ANIM(blend=0.5), 6=IDLE_FROZEN(blend=0)
                    int trials = 90;
                    int reps = 4;
                    for (int q = 0; q < 3; q++) {
                        int dw = AuroraSkyDomeSchedule.domeWidth(q);
                        int dh = AuroraSkyDomeSchedule.DOME_HEIGHT;
                        double[][] us = new double[7][trials];

                        for (int t = 0; t < trials; t++) {
                            for (int k = 0; k < 7; k++) {
                                int mode = (k + t) % 7;
                                float phase = 0.5f + t * 0.013f;
                                glBeginQuery(GL33.GL_TIME_ELAPSED, query);
                                for (int r = 0; r < reps; r++) {
                                    if (mode == 0) {
                                        glBindFramebuffer(GL_FRAMEBUFFER, mainFbo[0]);
                                        glViewport(0, 0, w, h);
                                        glUseProgram(vanillaProg);
                                        vFog.bind(0); vProj.bind(1); vDyn.bind(2);
                                        setupSkyUniforms(vFog, vProj, vDyn, pMat, mvMat, new Matrix4f());
                                        glBindVertexArray(disc[0]);
                                        glDrawArrays(GL_TRIANGLE_FAN, 0, 10);
                                    } else if (mode == 1) {
                                        glBindFramebuffer(GL_FRAMEBUFFER, mainFbo[0]);
                                        glViewport(0, 0, w, h);
                                        glUseProgram(baselineProg);
                                        bFog.bind(0); bProj.bind(1); bDyn.bind(2);
                                        setupSkyUniforms(bFog, bProj, bDyn, pMat, mvMat, unifiedParams(phase, 1.0f, q, 0, 1.0f, 0f, 0, 0));
                                        glBindVertexArray(disc[0]);
                                        glDrawArrays(GL_TRIANGLE_FAN, 0, 10);
                                    } else if (mode == 2) {
                                        glBindFramebuffer(GL_FRAMEBUFFER, mainFbo[0]);
                                        glViewport(0, 0, w, h);
                                        glUseProgram(directProgs[q]);
                                        dirFog[q].bind(0); dirProj[q].bind(1); dirDyn[q].bind(2);
                                        setupSkyUniforms(dirFog[q], dirProj[q], dirDyn[q], pMat, mvMat, unifiedParams(phase, 1.0f, q, 0, 1.0f, 0f, 0, 0));
                                        glBindVertexArray(disc[0]);
                                        glDrawArrays(GL_TRIANGLE_FAN, 0, 10);
                                    } else {
                                        if (mode == 3 || mode == 4) {
                                            int slices = mode == 3 ? 8 : 16;
                                            int sIdx = (t * reps + r) % slices;
                                            int sw = (dw + slices - 1) / slices;
                                            int c0 = sIdx * sw;
                                            int c1 = Math.min(dw, c0 + sw);
                                            bakeDomeSlice(bakeProgs[q], bakeUbo[q], quad[0], domes[q][2][0], dw, dh, c0, c1,
                                                    phase + 0.032f, 1.0f, q, 0, pixelRad);
                                        }
                                        glBindFramebuffer(GL_FRAMEBUFFER, mainFbo[0]);
                                        glViewport(0, 0, w, h);
                                        glUseProgram(domeProg);
                                        dFog.bind(0); dProj.bind(1); dDyn.bind(2);
                                        glActiveTexture(GL_TEXTURE0); glBindTexture(GL_TEXTURE_2D, domes[q][0][1]);
                                        glActiveTexture(GL_TEXTURE1); glBindTexture(GL_TEXTURE_2D, domes[q][1][1]);
                                        float blend = mode == 6 ? 0.0f : 0.5f;
                                        setupSkyUniforms(dFog, dProj, dDyn, pMat, mvMat,
                                                unifiedParams(phase, 1.0f, q, 0, 1.0f, blend, dw, dh));
                                        glBindVertexArray(disc[0]);
                                        glDrawArrays(GL_TRIANGLE_FAN, 0, 10);
                                    }
                                }
                                glEndQuery(GL33.GL_TIME_ELAPSED);
                                us[mode][t] = (glGetQueryObjecti64(query, GL_QUERY_RESULT) / 1000.0) / reps;
                            }
                        }

                        double van = median(us[0]);
                        double baseD = median(us[1]) - van;
                        double dirD = median(us[2]) - van;
                        double d8D = median(us[3]) - van;
                        double d16D = median(us[4]) - van;
                        double idleAnimD = median(us[5]) - van;
                        double idleFrozD = median(us[6]) - van;
                        System.out.printf(Locale.ROOT,
                                "[sky-bench] %dx%d %-8s %-5s | van=%5.2f | base=%6.2f | dir=%6.2f (%.2fx) | d8=%5.2f (%.2fx) | d16=%5.2f (%.2fx) | anim=%4.2f (%.1fx) | froz=%4.2f (%.1fx)%n",
                                w, h, pitchNames[pi], qNames[q], van, baseD,
                                dirD, baseD / Math.max(dirD, 0.01),
                                d8D, baseD / Math.max(d8D, 0.01),
                                d16D, baseD / Math.max(d16D, 0.01),
                                idleAnimD, baseD / Math.max(idleAnimD, 0.01),
                                idleFrozD, baseD / Math.max(idleFrozD, 0.01));

                        // Real scheduler-driven multi-frame measurement at 1080p:
                        // Uses a ring of 4 GL_TIME_ELAPSED queries (no per-frame GPU drain stall)
                        // interleaved with paired vanilla & baseline frames in the same loop.
                        if (w == 1920 && h == 1080) {
                            record Workload(String name, int fps, float speed) {}
                            Workload[] workloads = {
                                    new Workload("60fps_1x", 60, 1.0f),
                                    new Workload("60fps_2x", 60, 2.0f),
                                    new Workload("30fps_2x", 30, 2.0f)
                            };
                            int[] qRing = new int[8];
                            for (int qi = 0; qi < qRing.length; qi++) qRing[qi] = glGenQueries();
                            int window = 16; // 16 consecutive frames per timing burst (covers >= 1 full keyframe cycle)
                            int bursts = 16; // 256 steady frames per workload
                            for (Workload wl : workloads) {
                                var sched = new AuroraSkyDomeSchedule();
                                boolean[] slotInit = new boolean[3];
                                float dPhase = (0.06f * wl.speed) / wl.fps;
                                float sp = 0.25f;
                                for (int f = 0; f < 32; f++) {
                                    sp = AuroraSkyDomeSchedule.wrapPhase(sp + dPhase);
                                    var plan = sched.advance(sp, 1.0f, q, 0, wl.speed, pixelRad, true);
                                    if (plan.bakeCount >= 1) {
                                        bakeDomeSlice(bakeProgs[q], bakeUbo[q], quad[0], domes[q][plan.bake0.slot][0],
                                                dw, dh, plan.bake0.colStart, plan.bake0.colEnd,
                                                plan.bake0.phase, 1.0f, q, 0, plan.bake0.pixelRad);
                                        slotInit[plan.bake0.slot] = true;
                                    }
                                    if (plan.bakeCount >= 2) {
                                        bakeDomeSlice(bakeProgs[q], bakeUbo[q], quad[0], domes[q][plan.bake1.slot][0],
                                                dw, dh, plan.bake1.colStart, plan.bake1.colEnd,
                                                plan.bake1.phase, 1.0f, q, 0, plan.bake1.pixelRad);
                                        slotInit[plan.bake1.slot] = true;
                                    }
                                }
                                glFinish();
                                double[] bVan = new double[bursts];
                                double[] bBase = new double[bursts];
                                double[] bSched = new double[bursts];
                                for (int b = 0; b < bursts; b++) {
                                    glBeginQuery(GL33.GL_TIME_ELAPSED, qRing[0]);
                                    for (int f = 0; f < window; f++) {
                                        glBindFramebuffer(GL_FRAMEBUFFER, mainFbo[0]);
                                        glViewport(0, 0, w, h);
                                        glUseProgram(vanillaProg);
                                        vFog.bind(0); vProj.bind(1); vDyn.bind(2);
                                        setupSkyUniforms(vFog, vProj, vDyn, pMat, mvMat, new Matrix4f());
                                        glBindVertexArray(disc[0]);
                                        glDrawArrays(GL_TRIANGLE_FAN, 0, 10);
                                    }
                                    glEndQuery(GL33.GL_TIME_ELAPSED);

                                    glBeginQuery(GL33.GL_TIME_ELAPSED, qRing[1]);
                                    for (int f = 0; f < window; f++) {
                                        glBindFramebuffer(GL_FRAMEBUFFER, mainFbo[0]);
                                        glViewport(0, 0, w, h);
                                        glUseProgram(baselineProg);
                                        bFog.bind(0); bProj.bind(1); bDyn.bind(2);
                                        setupSkyUniforms(bFog, bProj, bDyn, pMat, mvMat,
                                                unifiedParams(sp + f * dPhase, 1.0f, q, 0, 1.0f, 0f, 0, 0));
                                        glBindVertexArray(disc[0]);
                                        glDrawArrays(GL_TRIANGLE_FAN, 0, 10);
                                    }
                                    glEndQuery(GL33.GL_TIME_ELAPSED);

                                    glBeginQuery(GL33.GL_TIME_ELAPSED, qRing[2]);
                                    for (int f = 0; f < window; f++) {
                                        sp = AuroraSkyDomeSchedule.wrapPhase(sp + dPhase);
                                        var plan = sched.advance(sp, 1.0f, q, 0, wl.speed, pixelRad, true);
                                        if (plan.bakeCount >= 1) {
                                            if (!slotInit[plan.bake0.slot]) {
                                                glBindFramebuffer(GL_FRAMEBUFFER, domes[q][plan.bake0.slot][0]);
                                                glClearColor(0f, 0f, 0f, 1f);
                                                glClear(GL_COLOR_BUFFER_BIT);
                                                slotInit[plan.bake0.slot] = true;
                                            }
                                            bakeDomeSlice(bakeProgs[q], bakeUbo[q], quad[0], domes[q][plan.bake0.slot][0],
                                                    dw, dh, plan.bake0.colStart, plan.bake0.colEnd,
                                                    plan.bake0.phase, 1.0f, q, 0, plan.bake0.pixelRad);
                                        }
                                        if (plan.bakeCount >= 2) {
                                            if (!slotInit[plan.bake1.slot]) {
                                                glBindFramebuffer(GL_FRAMEBUFFER, domes[q][plan.bake1.slot][0]);
                                                glClearColor(0f, 0f, 0f, 1f);
                                                glClear(GL_COLOR_BUFFER_BIT);
                                                slotInit[plan.bake1.slot] = true;
                                            }
                                            bakeDomeSlice(bakeProgs[q], bakeUbo[q], quad[0], domes[q][plan.bake1.slot][0],
                                                    dw, dh, plan.bake1.colStart, plan.bake1.colEnd,
                                                    plan.bake1.phase, 1.0f, q, 0, plan.bake1.pixelRad);
                                        }
                                        glBindFramebuffer(GL_FRAMEBUFFER, mainFbo[0]);
                                        glViewport(0, 0, w, h);
                                        glUseProgram(domeProg);
                                        dFog.bind(0); dProj.bind(1); dDyn.bind(2);
                                        glActiveTexture(GL_TEXTURE0); glBindTexture(GL_TEXTURE_2D, domes[q][plan.prevSlot][1]);
                                        glActiveTexture(GL_TEXTURE1); glBindTexture(GL_TEXTURE_2D, domes[q][plan.currSlot][1]);
                                        setupSkyUniforms(dFog, dProj, dDyn, pMat, mvMat,
                                                unifiedParams(sp, 1.0f, q, 0, 1.0f, plan.blend, dw, dh));
                                        glBindVertexArray(disc[0]);
                                        glDrawArrays(GL_TRIANGLE_FAN, 0, 10);
                                    }
                                    glEndQuery(GL33.GL_TIME_ELAPSED);

                                    bVan[b] = (glGetQueryObjecti64(qRing[0], GL_QUERY_RESULT) / 1000.0) / window;
                                    bBase[b] = (glGetQueryObjecti64(qRing[1], GL_QUERY_RESULT) / 1000.0) / window;
                                    bSched[b] = (glGetQueryObjecti64(qRing[2], GL_QUERY_RESULT) / 1000.0) / window;
                                }
                                double pVan = median(bVan);
                                double pBaseD = median(bBase) - pVan;
                                double pSchedD = median(bSched) - pVan;
                                double pSchedP95D = percentile(bSched, 0.95) - pVan;
                                System.out.printf(Locale.ROOT,
                                        "[sky-sched] %dx%d %-8s %-5s %-8s | base=%6.2f | sched=%5.2f (%.2fx) | burst_p95=%5.2f us%n",
                                        w, h, pitchNames[pi], qNames[q], wl.name,
                                        pBaseD, pSchedD, pBaseD / Math.max(pSchedD, 0.01), pSchedP95D);
                            }
                            for (int qid : qRing) glDeleteQueries(qid);
                        }
                    }
                }
                glDeleteFramebuffers(mainFbo[0]);
                glDeleteTextures(mainFbo[1]);
            }

            // Visual parity comparison at 1920x1080 (real desktop res) and 960x540
            for (int[] vRes : new int[][]{{1920, 1080}, {960, 540}}) {
                int vw = vRes[0], vh = vRes[1];
                int[] visFbo = makeFbo(vw, vh, false);
                float visPixelRad = (float) (2.0 * Math.tan(Math.toRadians(75.0) * 0.5) / vh);
                Matrix4f p75 = projMatrix(vw, vh, 75f);
                Matrix4f p18 = projMatrix(vw, vh, 18f);

                record VisCase(String name, Matrix4f proj, float yaw, float pitch, float phase, float blend, float glow, int q, int pal) {}
                VisCase[] cases = {
                        new VisCase("low_boreal",          p75,  25f, -32f, 1.200f, 0.0f, 1.0f, 0, 0),
                        new VisCase("high_boreal",         p75,  25f, -32f, 1.200f, 0.0f, 1.0f, 1, 0),
                        new VisCase("high_minusX_seam",    p75, -90f, -32f, 1.200f, 0.0f, 1.0f, 1, 0),
                        new VisCase("high_plusX_seam",     p75,  90f, -32f, 1.200f, 0.0f, 1.0f, 1, 0),
                        new VisCase("high_crossfade_mid",  p75,  25f, -32f, 1.208f, 0.5f, 1.0f, 1, 0),
                        new VisCase("high_zoom18",         p18,  25f, -32f, 1.200f, 0.0f, 1.0f, 1, 0),
                        new VisCase("ultra_boreal",        p75,  25f, -32f, 1.200f, 0.0f, 1.0f, 2, 0),
                        new VisCase("ultra_violet_glow2",  p75, -70f, -45f, 2.700f, 0.0f, 2.0f, 2, 2),
                        new VisCase("ultra_crossfade_mid", p75,  25f, -32f, 1.204f, 0.5f, 1.0f, 2, 0),
                        new VisCase("ultra_zoom18",        p18,  25f, -32f, 1.200f, 0.0f, 1.0f, 2, 0),
                };

                for (VisCase c : cases) {
                    int dw = AuroraSkyDomeSchedule.domeWidth(c.q);
                    int dh = AuroraSkyDomeSchedule.DOME_HEIGHT;
                    float halfSpan = AuroraSkyDomeSchedule.maxPhaseGap(c.q) * 0.5f;
                    float p0 = c.blend > 0f ? c.phase - halfSpan : c.phase;
                    float p1 = c.blend > 0f ? c.phase + halfSpan : c.phase;
                    bakeDomeSlice(bakeProgs[c.q], bakeUbo[c.q], quad[0], domes[c.q][0][0], dw, dh, 0, dw,
                            p0, c.glow, c.q, c.pal, visPixelRad);
                    if (c.blend > 0f) {
                        bakeDomeSlice(bakeProgs[c.q], bakeUbo[c.q], quad[0], domes[c.q][1][0], dw, dh, 0, dw,
                                p1, c.glow, c.q, c.pal, visPixelRad);
                    }

                    Matrix4f mv = viewMatrix(c.yaw, c.pitch);
                    glBindFramebuffer(GL_FRAMEBUFFER, visFbo[0]);
                    glViewport(0, 0, vw, vh);
                    glUseProgram(baselineProg);
                    bFog.bind(0); bProj.bind(1); bDyn.bind(2);
                    setupSkyUniforms(bFog, bProj, bDyn, c.proj, mv,
                            unifiedParams(c.phase, c.glow, c.q, c.pal, 1.0f, 0f, 0, 0));
                    glClearColor(0f, 0f, 0f, 1f);
                    glClear(GL_COLOR_BUFFER_BIT);
                    glBindVertexArray(disc[0]);
                    glDrawArrays(GL_TRIANGLE_FAN, 0, 10);
                    byte[] refPx = readPixels(vw, vh);

                    glUseProgram(domeProg);
                    dFog.bind(0); dProj.bind(1); dDyn.bind(2);
                    glActiveTexture(GL_TEXTURE0); glBindTexture(GL_TEXTURE_2D, domes[c.q][0][1]);
                    glActiveTexture(GL_TEXTURE1); glBindTexture(GL_TEXTURE_2D, domes[c.q][1][1]);
                    setupSkyUniforms(dFog, dProj, dDyn, c.proj, mv,
                            unifiedParams(c.phase, c.glow, c.q, c.pal, 1.0f, c.blend, dw, dh));
                    glClear(GL_COLOR_BUFFER_BIT);
                    glBindVertexArray(disc[0]);
                    glDrawArrays(GL_TRIANGLE_FAN, 0, 10);
                    byte[] gotPx = readPixels(vw, vh);

                    String tag = vh + "p_" + c.name;
                    if (dumpDir != null && vh == 1080) {
                        savePng(dumpDir.resolve(tag + "_got.png"), gotPx, vw, vh);
                        savePng(dumpDir.resolve(tag + "_ref.png"), refPx, vw, vh);
                    }
                    Path diffPath = dumpDir != null && vh == 1080 ? dumpDir.resolve(tag + "_diff10x.png") : null;
                    double[] stats = compareBuffers(gotPx, refPx, diffPath, vw, vh);
                    System.out.printf(Locale.ROOT,
                            "[sky-diff] %-25s MAE=%5.2f  RMSE=%5.2f  PSNR=%5.2f dB  p99=%3.0f  max=%3.0f%n",
                            tag, stats[0], stats[1], stats[2], stats[3], stats[4]);
                }
                glDeleteFramebuffers(visFbo[0]);
                glDeleteTextures(visFbo[1]);
            }

            assertEquals(GL_NO_ERROR, glGetError());
            for (int q = 0; q < 3; q++) {
                for (int s = 0; s < 3; s++) {
                    glDeleteFramebuffers(domes[q][s][0]);
                    glDeleteTextures(domes[q][s][1]);
                }
                dirFog[q].close(); dirProj[q].close(); dirDyn[q].close(); bakeUbo[q].close();
                glDeleteProgram(directProgs[q]);
                glDeleteProgram(bakeProgs[q]);
            }
            glDeleteQueries(query);
            vFog.close(); vProj.close(); vDyn.close();
            bFog.close(); bProj.close(); bDyn.close();
            dFog.close(); dProj.close(); dDyn.close();
            glDeleteProgram(vanillaProg);
            glDeleteProgram(baselineProg);
            glDeleteProgram(domeProg);
            glDeleteVertexArrays(disc[0]); glDeleteBuffers(disc[1]);
            glDeleteVertexArrays(quad[0]); glDeleteBuffers(quad[1]);
        }
    }

    private static double median(double[] arr) {
        double[] copy = arr.clone();
        Arrays.sort(copy);
        return copy[copy.length / 2];
    }

    private static double percentile(double[] arr, double p) {
        double[] copy = arr.clone();
        Arrays.sort(copy);
        return copy[Math.min(copy.length - 1, (int) Math.floor(copy.length * p))];
    }
}
