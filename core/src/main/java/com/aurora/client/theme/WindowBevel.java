package com.aurora.client.theme;

/** A window's independent frame, not a filter over the glass plateau. All geometry is in GUI pixels. */
public final class WindowBevel {
    private WindowBevel() {}

    /*
     * One frame strength (owner, 2026-11-18: "we don't need window bevel levels"). The former
     * Subtle level read best; this is about 15% lighter (Subtle was .73 / .72 / 1.5 / .7).
     */
    /** Band width as a share of the frame's natural width. */
    static final double WIDTH = .62;
    /** Rim light, specular and ramp strength. */
    static final double GAIN = .61;
    /** Height above the backdrop: shadow offset and softness. */
    static final double ELEVATION = 1.3;
    /** Largest backdrop displacement inside the band, GUI px (owner, 2026-11-17: bend light). */
    public static final double BEND = .6;

    /**
     * How much the band refracts at a Background Opacity (owner, 2026-11-17: "distortion and
     * bending light while the opacity is below 100%"): full at or below 35%, fading smoothly to
     * none at 100%, where the solid lit bevel carries the edge alone.
     */
    public static double refractionWeight(double opacity) {
        double t = Math.clamp((1 - opacity) / .65, 0, 1);
        return t * t * (3 - 2 * t);
    }

    /**
     * Inward backdrop displacement at {@code depth} into a band of {@code band}, in the same units
     * as {@code maxBend}: strongest at the outer edge where a lens edge is steepest, falling to zero
     * at the plateau. Inward only, so a window samples nothing outside its own rect (glass rule 7).
     */
    public static double bendAt(double depth, double band, double maxBend) {
        if (band <= 0 || maxBend <= 0) return 0;
        double t = Math.clamp(depth / band, 0, 1);
        return maxBend * (1 - t) * (1 - t);
    }

    // Each window's frame band, recorded where the frame is drawn and read by the next glass pass,
    // so the refraction band and the lit band coincide. Render thread only; windows are static.
    private static final int BAND_SLOTS = 16;
    private static final float[] BAND_RECTS = new float[BAND_SLOTS * 5];
    private static int bandNext;

    public static void rememberBand(float x, float y, float w, float h, float band) {
        for (int i = 0; i < BAND_SLOTS; i++) {
            int o = i * 5;
            if (BAND_RECTS[o] == x && BAND_RECTS[o + 1] == y && BAND_RECTS[o + 2] == w && BAND_RECTS[o + 3] == h) {
                BAND_RECTS[o + 4] = band;
                return;
            }
        }
        int o = bandNext * 5;
        BAND_RECTS[o] = x; BAND_RECTS[o + 1] = y; BAND_RECTS[o + 2] = w; BAND_RECTS[o + 3] = h; BAND_RECTS[o + 4] = band;
        bandNext = (bandNext + 1) % BAND_SLOTS;
    }

    /** The band last drawn for a window at this GUI rect (within half a pixel), or -1. */
    public static float rememberedBand(float x, float y, float w, float h) {
        for (int i = 0; i < BAND_SLOTS; i++) {
            int o = i * 5;
            if (BAND_RECTS[o + 2] > 0 && Math.abs(BAND_RECTS[o] - x) < .5f && Math.abs(BAND_RECTS[o + 1] - y) < .5f
                    && Math.abs(BAND_RECTS[o + 2] - w) < .5f && Math.abs(BAND_RECTS[o + 3] - h) < .5f) return BAND_RECTS[o + 4];
        }
        return -1;
    }

    public static final int SHADOW_PAD = 7;

    public record Finish(int color, double rimGain, double specGain, double specPower, double ramp) {}

    public static Finish finish(int windowFill, int outline, int blurRadius) {
        double red = (windowFill >>> 16 & 255) / 255d;
        double green = (windowFill >>> 8 & 255) / 255d;
        double blue = (windowFill & 255) / 255d;
        double max = Math.max(red, Math.max(green, blue));
        double min = Math.min(red, Math.min(green, blue));
        double light = (max + min) * .5;
        double chroma = max - min;
        double saturation = chroma == 0 ? 0 : Math.clamp(chroma / (1 - Math.abs(2 * light - 1)), 0, 1);
        double density = (windowFill >>> 24) / 255d;
        double blur = (double) ThemeDefinition.normalizedBlurRadius(blurRadius) / ThemeDefinition.MAX_BLUR_RADIUS;
        double glass = (1 - density) * (.5 + .5 * blur);
        double gem = saturation * (1 - Math.abs(2 * density - 1));
        double metal = (1 - saturation) * density * (1 - .8 * blur);
        double tint = Math.clamp(.28 + .46 * gem + .12 * density - .12 * glass, .16, .82);
        int rgb = mix(windowFill, outline, tint, 16) << 16 | mix(windowFill, outline, tint, 8) << 8
                | mix(windowFill, outline, tint, 0);
        // The rim is no more opaque than the glass it frames (owner, 2026-11-17): its alpha follows the
        // window's own fill, rising to the solid bevel only as the window becomes opaque.
        int alpha = (int) Math.round(255 * Math.min(.92, density + (1 - density) * .10));
        int color = MaterialLighting.lightness(alpha << 24 | rgb, (float) (6 + 8 * metal + 3 * glass - 5 * light));
        return new Finish(color, GAIN * (.9 + .24 * metal), GAIN * (.70 + .75 * gem + 1.05 * metal + .18 * glass),
                18 + 22 * metal + 7 * gem, GAIN * (2 + 8 * metal + 2 * gem));
    }

    private static int mix(int fill, int outline, double tint, int shift) {
        return (int) Math.round((fill >>> shift & 255) * tint + (outline >>> shift & 255) * (1 - tint));
    }

    public static double bandWidth(double shorterSide, double radius, double contentInset) {
        double target = Math.clamp(3.8 + shorterSide / 76 + .08 * Math.clamp(radius, 0, 20), 0, 8);
        return Math.max(0, Math.min(contentInset, Math.min(shorterSide * MaterialLighting.MAX_BAND_SHARE,
                Math.min(8, Math.min(target, contentInset) * WIDTH))));
    }

    public static double rasterBandWidth(double shorterSide, double radius, double contentInset, double pixelSize) {
        return bandWidth(shorterSide, radius, contentInset - pixelSize / Math.sqrt(2));
    }

    /** Band cap for a window that keeps its content {@code UiDensity.FRAME_EDGE} inside every
     * edge: the frame room less the content gap, narrowed where a large radius bends the corner. */
    public static float frameInset(float radius) {
        int edge = com.aurora.client.ui.util.UiDensity.FRAME_EDGE;
        return Math.max(0, cornerClearance(radius, edge, edge) - com.aurora.client.ui.util.UiDensity.FRAME_GAP);
    }

    /** SDF clearance to a content corner at known offsets from the two exterior edges. */
    public static float cornerClearance(float radius, float horizontal, float vertical) {
        double qx = radius - horizontal, qy = radius - vertical;
        double distance = Math.hypot(Math.max(qx, 0), Math.max(qy, 0)) + Math.min(Math.max(qx, qy), 0) - radius;
        return (float) Math.max(0, -distance);
    }

    /** Composites the frame over one base tint; the plateau returns that tint unchanged. */
    public static final class Raster {
        private final double width, height, halfW, halfH, innerX, innerY, radius, band, aa, invAa, edgeDist, inset;
        private final double offsetX, offsetY, invSoftness, shadowAlpha, invHeight, invFeather, facetK, shade;
        private final Finish finish;
        private final double finR, finG, finB, finLight, finChroma, finInvDenom, finAlphaNorm, finClear;
        private final int finAlphaByte;

        public Raster(double width, double height, double radius, double band, double pixelSize, Finish finish) {
            this.width = width;
            this.height = height;
            this.halfW = width * .5;
            this.halfH = height * .5;
            this.radius = Math.clamp(radius, 0, Math.min(width, height) * .5);
            this.innerX = halfW - this.radius;
            this.innerY = halfH - this.radius;
            this.band = band;
            this.aa = pixelSize;
            this.invAa = 1.0 / pixelSize;
            this.finish = finish;
            this.edgeDist = Math.max(band, aa * .5);
            this.inset = Math.max(this.radius, this.edgeDist);
            this.offsetX = ELEVATION * MaterialLighting.SHADOW_X;
            this.offsetY = ELEVATION * MaterialLighting.SHADOW_Y;
            this.invSoftness = 1.0 / (ELEVATION * 2);
            this.shadowAlpha = .21 + .035 * ELEVATION;
            this.invHeight = height > 0 ? 1.0 / height : 0.0;
            this.invFeather = band > 0 ? 1.0 / Math.min(band, Math.max(1.3, aa * 1.5)) : 0.0;
            this.facetK = MaterialLighting.facetBlend(this.radius, 1);
            this.shade = 1.0 + (MaterialLighting.SHADE_GAIN - 1.0) * this.facetK;

            int fc = finish.color;
            this.finAlphaByte = fc >>> 24;
            this.finAlphaNorm = this.finAlphaByte / 255d;
            this.finClear = 1.0 - this.finAlphaNorm;
            this.finR = ((fc >>> 16) & 255) / 255d;
            this.finG = ((fc >>> 8) & 255) / 255d;
            this.finB = (fc & 255) / 255d;
            double max = Math.max(finR, Math.max(finG, finB));
            double min = Math.min(finR, Math.min(finG, finB));
            this.finLight = (max + min) * .5;
            this.finChroma = max - min;
            double denom = 1.0 - Math.abs(2.0 * finLight - 1.0);
            this.finInvDenom = finChroma == 0 || denom == 0 ? 0.0 : 1.0 / denom;
        }

        /** Both straight-edge spans share one sample; keep corners and shifted shadow ends scalar. */
        public double flatRowInset(double y) {
            if (y < edgeDist || y > height - edgeDist) {
                double depth = Math.max(y < edgeDist ? y : height - y, 0);
                double shadowY = y - offsetY;
                double shadowDepth = Math.min(shadowY, height - shadowY);
                return Math.max(Math.max(radius, depth), Math.max(radius, shadowDepth) + offsetX);
            }
            return y >= inset && y <= height - inset ? edgeDist : inset;
        }

        /** Global upper bound of {@link #flatRowInset} across all rows (including shifted shadow). */
        public double maxFlatRowInset() {
            return Math.max(inset, Math.max(radius, edgeDist + offsetY) + offsetX) + aa;
        }

        private int finishLightness(float points) {
            if (finAlphaByte == 0 || points == 0f) return finish.color;
            double next = Math.max(0.0, Math.min(1.0, finLight + points / 100d));
            double ratio = finChroma == 0 ? 0.0 : (1.0 - Math.abs(2.0 * next - 1.0)) * finInvDenom;
            int r = (int) Math.round(Math.max(0.0, Math.min(1.0, next + (finR - finLight) * ratio)) * 255);
            int g = (int) Math.round(Math.max(0.0, Math.min(1.0, next + (finG - finLight) * ratio)) * 255);
            int b = (int) Math.round(Math.max(0.0, Math.min(1.0, next + (finB - finLight) * ratio)) * 255);
            return (finAlphaByte << 24) | (r << 16) | (g << 8) | b;
        }

        public int pixel(double x, double y, int fill) {
            double dx = x - halfW, dy = y - halfH;
            double qx = Math.abs(dx) - innerX, qy = Math.abs(dy) - innerY;
            double ox = qx > 0 ? qx : 0, oy = qy > 0 ? qy : 0;
            double len = ox == 0 ? oy : oy == 0 ? ox : Math.sqrt(ox * ox + oy * oy);
            double distance = len + Math.min(Math.max(qx, qy), 0) - radius;
            if (distance <= -edgeDist) return fill;
            double inside = Math.clamp(.5 - distance * invAa, 0, 1);
            int face = 0;
            if (inside > 0) {
                face = fill;
                if (band > 0) {
                    double ramp = finish.ramp * (1.0 - 2.0 * Math.clamp(y * invHeight, 0, 1));
                    double ft = Math.clamp(1.0 + distance * invFeather, 0, 1);
                    double ink = ft * ft * (3.0 - 2.0 * ft);
                    double t = Math.clamp(-distance / band, 0, 1);
                    double rim = 0;
                    if (t < 1.0) {
                        double gx, gy;
                        if (len > 0) { gx = Math.copySign(ox / len, dx); gy = Math.copySign(oy / len, dy); }
                        else if (qx > qy) { gx = Math.signum(dx); gy = 0; }
                        else { gx = 0; gy = Math.signum(dy); }
                        double ph = Math.sqrt(1.0 - (1.0 - t) * (1.0 - t));
                        double pillow = Math.min(MaterialLighting.MAX_SLOPE, (1.0 - t) / Math.max(1e-6, ph));
                        double slope = (MaterialLighting.FACET_SLOPE + (pillow - MaterialLighting.FACET_SLOPE) * facetK) * MaterialLighting.SLOPE_GAIN;
                        double invLength = 1.0 / Math.sqrt(slope * slope + 1.0);
                        double nx = gx * slope * invLength, ny = gy * slope * invLength, nz = invLength;
                        double dot = nx * MaterialLighting.LIGHT_X + ny * MaterialLighting.LIGHT_Y + nz * MaterialLighting.LIGHT_Z;
                        double diffuse = dot - MaterialLighting.LIGHT_Z;
                        double reflectedZ = 2.0 * dot * nz - MaterialLighting.LIGHT_Z;
                        double specular = reflectedZ > 0 ? Math.pow(reflectedZ, finish.specPower) : 0;
                        rim = MaterialLighting.RIM_GAIN * finish.rimGain * (diffuse < 0 ? diffuse * shade : diffuse)
                                + MaterialLighting.SPEC_GAIN * finish.specGain * specular;
                    }
                    double lift = ramp + rim;
                    int color = finishLightness((float) lift);
                    double alpha = finAlphaNorm * ink;
                    face = rimOverFill(color, alpha, fill);
                    if (finClear > 0 && lift != 0) {
                        double a = ink * finClear * (lift > 0 ? Math.min(.55, lift / 45) : Math.min(.4, -lift / 55));
                        face = lightOver(face, lift > 0 ? 0xffffff : 0, a);
                    }
                }
                int alpha = (int) Math.round((face >>> 24) * inside);
                face = alpha == 0 ? 0 : alpha << 24 | (face & 0xffffff);
            }
            if (inside == 1 || band <= 0) return face;
            double sqx = Math.abs(dx - offsetX) - innerX, sqy = Math.abs(dy - offsetY) - innerY;
            double sox = sqx > 0 ? sqx : 0, soy = sqy > 0 ? sqy : 0;
            double slen = sox == 0 ? soy : soy == 0 ? sox : Math.sqrt(sox * sox + soy * soy);
            double shadowDistance = slen + Math.min(Math.max(sqx, sqy), 0) - radius;
            float shadow = (float) (shadowAlpha * Math.clamp(distance * invAa, 0, 1)
                    * Math.clamp(.5 - shadowDistance * invSoftness, 0, 1));
            return MaterialLighting.shadowBehind(face, shadow);
        }

        /** Vertical band [straightTop(), straightBottom()] where side-edge geometry, rim lighting & shadow are invariant in y. */
        public double straightTop() { return inset + offsetX + offsetY; }
        public double straightBottom() { return height - inset - offsetX; }
        public boolean hasRamp() { return band > 0 && finish.ramp != 0; }
        public double rampAt(double y) { return finish.ramp * (1.0 - 2.0 * Math.clamp(y * invHeight, 0, 1)); }

        /**
         * Precomputes one straight-side column's y-invariant terms (SDF, rim lighting, shadow).
         * Returns {@code true} if the column depends on vertical ramp (needs {@link #sidePixel} per row);
         * returns {@code false} if the column is constant across all straight rows (written into {@code outConst[idx]}).
         */
        public boolean sampleSideColumn(double x, double sampleY, int fill, int idx,
                                        int[] outConst, double[] outInside, double[] outInk,
                                        double[] outRim, float[] outShadow) {
            double dx = x - halfW, dy = sampleY - halfH;
            double qx = Math.abs(dx) - innerX, qy = Math.abs(dy) - innerY;
            double ox = qx > 0 ? qx : 0, oy = qy > 0 ? qy : 0;
            double len = ox == 0 ? oy : oy == 0 ? ox : Math.sqrt(ox * ox + oy * oy);
            double distance = len + Math.min(Math.max(qx, qy), 0) - radius;
            if (distance <= -edgeDist) {
                outConst[idx] = fill;
                return false;
            }
            double inside = Math.clamp(.5 - distance * invAa, 0, 1);
            float shadow = 0f;
            if (inside < 1 && band > 0) {
                double sqx = Math.abs(dx - offsetX) - innerX, sqy = Math.abs(dy - offsetY) - innerY;
                double sox = sqx > 0 ? sqx : 0, soy = sqy > 0 ? sqy : 0;
                double slen = sox == 0 ? soy : soy == 0 ? sox : Math.sqrt(sox * sox + soy * soy);
                double shadowDistance = slen + Math.min(Math.max(sqx, sqy), 0) - radius;
                shadow = (float) (shadowAlpha * Math.clamp(distance * invAa, 0, 1)
                        * Math.clamp(.5 - shadowDistance * invSoftness, 0, 1));
            }
            if (inside <= 0 || band <= 0) {
                int face = 0;
                if (inside > 0) {
                    int alpha = (int) Math.round((fill >>> 24) * inside);
                    face = alpha == 0 ? 0 : alpha << 24 | (fill & 0xffffff);
                }
                outConst[idx] = (inside == 1 || band <= 0) ? face : MaterialLighting.shadowBehind(face, shadow);
                return false;
            }
            double ft = Math.clamp(1.0 + distance * invFeather, 0, 1);
            double ink = ft * ft * (3.0 - 2.0 * ft);
            double t = Math.clamp(-distance / band, 0, 1);
            double rim = 0;
            if (t < 1.0) {
                double gx, gy;
                if (len > 0) { gx = Math.copySign(ox / len, dx); gy = Math.copySign(oy / len, dy); }
                else if (qx > qy) { gx = Math.signum(dx); gy = 0; }
                else { gx = 0; gy = Math.signum(dy); }
                double ph = Math.sqrt(1.0 - (1.0 - t) * (1.0 - t));
                double pillow = Math.min(MaterialLighting.MAX_SLOPE, (1.0 - t) / Math.max(1e-6, ph));
                double slope = (MaterialLighting.FACET_SLOPE + (pillow - MaterialLighting.FACET_SLOPE) * facetK) * MaterialLighting.SLOPE_GAIN;
                double invLength = 1.0 / Math.sqrt(slope * slope + 1.0);
                double nx = gx * slope * invLength, ny = gy * slope * invLength, nz = invLength;
                double dot = nx * MaterialLighting.LIGHT_X + ny * MaterialLighting.LIGHT_Y + nz * MaterialLighting.LIGHT_Z;
                double diffuse = dot - MaterialLighting.LIGHT_Z;
                double reflectedZ = 2.0 * dot * nz - MaterialLighting.LIGHT_Z;
                double specular = reflectedZ > 0 ? Math.pow(reflectedZ, finish.specPower) : 0;
                rim = MaterialLighting.RIM_GAIN * finish.rimGain * (diffuse < 0 ? diffuse * shade : diffuse)
                        + MaterialLighting.SPEC_GAIN * finish.specGain * specular;
            }
            if (finish.ramp == 0) {
                outConst[idx] = sidePixel(0.0, fill, inside, ink, rim, shadow);
                return false;
            }
            outInside[idx] = inside;
            outInk[idx] = ink;
            outRim[idx] = rim;
            outShadow[idx] = shadow;
            return true;
        }

        /** Evaluates one pre-sampled straight-side column at a row's vertical {@code ramp} without sqrt/pow. */
        public int sidePixel(double ramp, int fill, double inside, double ink, double rim, float shadow) {
            double lift = ramp + rim;
            int color = finishLightness((float) lift);
            double alpha = finAlphaNorm * ink;
            int face = rimOverFill(color, alpha, fill);
            if (finClear > 0 && lift != 0) {
                double a = ink * finClear * (lift > 0 ? Math.min(.55, lift / 45) : Math.min(.4, -lift / 55));
                face = lightOver(face, lift > 0 ? 0xffffff : 0, a);
            }
            int alphaByte = (int) Math.round((face >>> 24) * inside);
            face = alphaByte == 0 ? 0 : alphaByte << 24 | (face & 0xffffff);
            return inside == 1 ? face : MaterialLighting.shadowBehind(face, shadow);
        }

        private static int lightOver(int dst, int rgb, double a) {
            if (a <= 0) return dst;
            double base = (dst >>> 24) / 255d * (1 - a);
            double combined = a + base;
            double w = a / combined;
            return (int) Math.round(combined * 255) << 24 | mix(rgb, dst, w, 16) << 16
                    | mix(rgb, dst, w, 8) << 8 | mix(rgb, dst, w, 0);
        }

        private static int rimOverFill(int rim, double alpha, int fill) {
            double base = (fill >>> 24) / 255d * (1 - alpha);
            double combined = alpha + base;
            if (combined == 0) return 0;
            double rimWeight = alpha / combined;
            return (int) Math.round(combined * 255) << 24 | mix(rim, fill, rimWeight, 16) << 16
                    | mix(rim, fill, rimWeight, 8) << 8 | mix(rim, fill, rimWeight, 0);
        }
    }

    /**
     * Horizontal 3-slice cap width in device pixels for a window bevel raster, or {@code 0}
     * when the window is too narrow for a constant middle strip (caller falls back to full raster).
     * Mirrors {@link Raster#maxFlatRowInset()} using {@link #ELEVATION}.
     */
    public static int sliceCapPixels(float w, float h, float radius, float band, double pixelSize,
                                     int pad, int logicalW, int fullDevW) {
        if (fullDevW <= 0 || logicalW <= 0 || pixelSize <= 0) return 0;
        double clampedR = Math.clamp(radius, 0, Math.min(w, h) * .5);
        double edgeDist = Math.max(band, pixelSize * .5);
        double inset = Math.max(clampedR, edgeDist);
        double offsetX = ELEVATION * MaterialLighting.SHADOW_X;
        double offsetY = ELEVATION * MaterialLighting.SHADOW_Y;
        double maxFlat = Math.max(inset, Math.max(clampedR, edgeDist + offsetY) + offsetX) + pixelSize;
        int capPx = (int) Math.ceil((pad + maxFlat) * fullDevW / (double) logicalW) + 2;
        return 2 * capPx + 6 < fullDevW ? capPx : 0;
    }
}
