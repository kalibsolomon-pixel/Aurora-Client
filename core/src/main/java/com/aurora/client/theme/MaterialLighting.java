package com.aurora.client.theme;

/** Pure captured-pixel lighting. Deltas are absolute HSL lightness points (0..100). */
public final class MaterialLighting {
    private MaterialLighting() {}

    // Owner tuning 2026-11-17: keep the rim-and-ramp style, slightly more pronounced (rim 14 -> 20,
    // specular 8 -> 10, bevel band widened so SQUARE corners show their facets).
    // Owner, 2026-12-11: softer bevels toward Aurora Launcher's facets (white 11%/6%, black
    // 20%/32%): rim 20 -> 12, specular 10 -> 5. The facets and their crisp diagonals remain.
    public static final double SLOPE_GAIN = 1.0, RIM_GAIN = 12, SPEC_GAIN = 5;
    /** Share of the rim gain on rounded faces turned from the light (2026-11-18 council pass): the
     * lower rim stays a soft ramp instead of a near-black base. Gem facets keep the full gain. */
    public static final double SHADE_GAIN = .35;
    public static final int SPEC_POWER = 24;
    /** Planar facet slope (45 degrees) and the pillow slope cap at the silhouette. */
    public static final double FACET_SLOPE = 1.0, MAX_SLOPE = 3.0;
    public static final double LIGHT_LENGTH = Math.sqrt(.35 * .35 + .75 * .75 + .55 * .55);
    public static final double LIGHT_X = -.35 / LIGHT_LENGTH, LIGHT_Y = -.75 / LIGHT_LENGTH,
            LIGHT_Z = .55 / LIGHT_LENGTH;
    private static final double SHADOW_LENGTH = Math.hypot(.35, .75);
    public static final double SHADOW_X = .35 / SHADOW_LENGTH, SHADOW_Y = .75 / SHADOW_LENGTH;

    /** Signed height and specular policy. DOME retains the caller's exact silhouette. */
    public enum Profile {
        FLAT(0, false), RAISED(1, true), INSET(-1, false), PRESSED(.4, false), DOME(1, true);
        final double height;
        final boolean specular;
        Profile(double height, boolean specular) { this.height = height; this.specular = specular; }
    }

    /**
     * Tiered ceramic glaze (owner, 2026-12-07), in lightness points. Neutral raised controls are
     * satin: only a crisp lip on the edges that face the light. Emphasis faces (primary actions,
     * enabled feature cards, knobs) are glazed: the lip, a soft sheen pooled toward the light and
     * a faint bounce on the bottom edge. Pressed and inset faces carry none.
     */
    public record Glaze(double lip, double sheen, double bounce) {
        // Owner, 2026-12-11: keep the tiers but make the gloss faint, as the launcher's reads
        // (satin lip 7 -> 4; ceramic 10/8/4 -> 6/5/2).
        public static final Glaze NONE = new Glaze(0, 0, 0), SATIN = new Glaze(4, 0, 0),
                CERAMIC = new Glaze(6, 5, 2);
        public boolean none() { return lip == 0 && sheen == 0 && bounce == 0; }
    }

    /** Sheen pool centre as a share of the width (toward the upper-left light), radii as shares of the face. */
    static final double SHEEN_X = .38, SHEEN_RX = .75, SHEEN_RY = .62;

    /** Rounded-box SDF in device pixels, negative inside; radius zero is an exact box. */
    public static double distance(double x, double y, double width, double height, double radius) {
        double r = Math.clamp(radius, 0, Math.min(width, height) * .5);
        double qx = Math.abs(x - width * .5) - (width * .5 - r);
        double qy = Math.abs(y - height * .5) - (height * .5 - r);
        double ox = Math.max(qx, 0), oy = Math.max(qy, 0);
        double len = ox == 0 ? oy : oy == 0 ? ox : Math.sqrt(ox * ox + oy * oy);
        return len + Math.min(Math.max(qx, qy), 0) - r;
    }

    public static double bevelWidth(double radius, int scale, Profile profile) {
        if (profile == Profile.DOME && radius >= scale) return radius * .55; // plateau radius = .45 * radius
        double rounded = Math.clamp(Math.round(radius * .8), Math.round(1.5 * scale), 4 * scale);
        // Gem facets (owner, 2026-11-17): a 2.25 GUI px planar chamfer at radius 0 that
        // blends into the rounded band as the radius reaches 2 GUI px.
        return 2.25 * scale + (rounded - 2.25 * scale) * facetBlend(radius, scale);
    }

    /** Largest share of a face's shorter side the bevel band may take, so small controls keep a
     * flat plateau for their text. 12% (2026-12-11, was 22%) keeps a compact control's facets
     * near the launcher's proportion: a 16 px button gets ~1.9 px, not 2.25; cards and windows
     * are unaffected. Domes are exempt. */
    public static final double MAX_BAND_SHARE = .12;

    public static double bevelWidth(double radius, int scale, Profile profile, double shorterSide) {
        double band = bevelWidth(radius, scale, profile);
        return profile == Profile.DOME ? band : Math.min(band, shorterSide * MAX_BAND_SHARE);
    }

    /** 0 at a sharp corner (planar gem facets), 1 from a 2 GUI px radius (pillowed roll-off). */
    public static double facetBlend(double radius, int scale) {
        return Math.clamp(radius / (2.0 * scale), 0, 1);
    }

    public static double pillowHeight(double t) {
        t = Math.clamp(t, 0, 1);
        return Math.sqrt(1 - (1 - t) * (1 - t));
    }

    /** Local pixel centre, own face geometry, device units. No arrays or per-pixel objects.
     * The outward SDF gradient is the physical normal's XY direction: height decreases
     * outwards. Equivalently n = normalize(-gradient(-d) * h'/b, 1). This sign lights
     * the upper-left rim under the UI's upper-left light; inset reverses the slope.
     */
    public static double curvatureDelta(double x, double y, double width, double height,
                                        double radius, int scale, Profile profile) {
        if (profile == Profile.FLAT) return 0;
        double clampedRadius = Math.clamp(radius, 0, Math.min(width, height) * .5);
        double band = bevelWidth(clampedRadius, scale, profile, Math.min(width, height));
        return curvatureDelta(x, y, width, height, clampedRadius, scale, profile, band, 1, 1, SPEC_POWER);
    }

    static double curvatureDelta(double x, double y, double width, double height, double r, int scale,
                                 Profile profile, double band, double rim, double spec, double power) {
        double dx = x - width * .5, dy = y - height * .5;
        double qx = Math.abs(dx) - (width * .5 - r), qy = Math.abs(dy) - (height * .5 - r);
        double ox = Math.max(qx, 0), oy = Math.max(qy, 0);
        double len = ox == 0 ? oy : oy == 0 ? ox : Math.sqrt(ox * ox + oy * oy);
        double d = len + Math.min(Math.max(qx, qy), 0) - r;
        double t = Math.clamp(-d / band, 0, 1);
        if (t >= 1) return 0; // plateau: exactly the original ramp, with no specular term
        double gx, gy;
        if (len > 0) { gx = Math.copySign(ox / len, dx); gy = Math.copySign(oy / len, dy); }
        else if (qx > qy) { gx = Math.signum(dx); gy = 0; }
        else { gx = 0; gy = Math.signum(dy); } // square medial diagonal switches facets
        // The bevel is as tall as it is wide (matching the approved prototype): the pillow's own
        // slope, capped where it would spike at the silhouette, blended with a 45-degree planar
        // facet as the corner sharpens.
        double pillow = Math.min(MAX_SLOPE, (1 - t) / Math.max(1e-6, pillowHeight(t)));
        double k = facetBlend(r, scale);
        double slope = (FACET_SLOPE + (pillow - FACET_SLOPE) * k) * SLOPE_GAIN * profile.height;
        double invLength = 1 / Math.sqrt(slope * slope + 1);
        double nx = gx * slope * invLength, ny = gy * slope * invLength, nz = invLength;
        double dot = nx * LIGHT_X + ny * LIGHT_Y + nz * LIGHT_Z;
        double diffuse = dot - LIGHT_Z;
        double reflectedZ = 2 * dot * nz - LIGHT_Z;
        double specular = profile.specular && reflectedZ > 0 ? Math.pow(reflectedZ, power) : 0;
        // Rounded faces soften their shadow side; square gem facets (k = 0) keep full contrast.
        double shade = 1 + (SHADE_GAIN - 1) * k;
        return RIM_GAIN * rim * (diffuse < 0 ? diffuse * shade : diffuse) + SPEC_GAIN * spec * specular;
    }

    /**
     * Glaze lightness at a pixel centre, device units. The lip and bounce are a 1 GUI-half-px line
     * (at least one device px) fading over the next one, weighted by how squarely the edge faces
     * the light (lip) or the floor (bounce); the sheen is a smoothstep pool that is down to about a
     * tenth of its peak at the face's vertical middle, so centred labels keep their contrast.
     */
    public static double glazeDelta(double x, double y, double width, double height, double radius,
                                    int scale, Glaze glaze) {
        if (glaze.none()) return 0;
        double r = Math.clamp(radius, 0, Math.min(width, height) * .5);
        double dx = x - width * .5, dy = y - height * .5;
        double qx = Math.abs(dx) - (width * .5 - r), qy = Math.abs(dy) - (height * .5 - r);
        double ox = Math.max(qx, 0), oy = Math.max(qy, 0);
        double len = ox == 0 ? oy : oy == 0 ? ox : Math.sqrt(ox * ox + oy * oy);
        double inside = -(len + Math.min(Math.max(qx, qy), 0) - r);
        double delta = 0, line = Math.max(1, Math.round(scale * .5));
        if (inside < 2 * line) {
            double gx, gy;
            if (len > 0) { gx = Math.copySign(ox / len, dx); gy = Math.copySign(oy / len, dy); }
            else if (qx > qy) { gx = Math.signum(dx); gy = 0; }
            else { gx = 0; gy = Math.signum(dy); }
            double edge = inside <= line ? 1 : 1 - (inside - line) / line;
            double facing = -(gx * SHADOW_X + gy * SHADOW_Y);
            if (facing > 0) delta += glaze.lip * edge * facing;
            else if (gy > 0) delta += glaze.bounce * edge * gy;
        }
        if (glaze.sheen != 0) {
            double ex = (x - width * SHEEN_X) / (width * SHEEN_RX), ey = y / (height * SHEEN_RY);
            double e = Math.sqrt(ex * ex + ey * ey);
            if (e < 1) { double s = 1 - e; delta += glaze.sheen * s * s * (3 - 2 * s); }
        }
        return delta;
    }

    /** Baked face lightness; alpha/AA, hue and saturation pass through unchanged. */
    public static int face(int argb, int column, int row, float width, float height, float radius,
                           int scale, float top, float bottom, Profile profile) {
        return face(argb, column, row, width, height, radius, scale, top, bottom, profile, Glaze.NONE);
    }

    public static int face(int argb, int column, int row, float width, float height, float radius,
                           int scale, float top, float bottom, Profile profile, Glaze glaze) {
        if ((argb >>> 24) == 0) return argb;
        float delta = verticalDelta(row, height, top, bottom)
                + (float) curvatureDelta(column + .5, row + .5, width, height, radius, scale, profile);
        if (!glaze.none())
            delta += (float) glazeDelta(column + .5, row + .5, width, height, radius, scale, glaze);
        return lightness(argb, delta);
    }

    public static float verticalDelta(int row, float height, float top, float bottom) {
        return height <= 1 ? (top + bottom) * .5f : top + (bottom - top) * row / (height - 1f);
    }

    /** One bake's row/colour state. No per-pixel objects; the conservative plateau
     * cross excludes rounded corners, so only the band/corners need an SDF sample.
     * Keep arithmetic order identical to face/lightness, including float delta addition. */
    public static final class FaceBake {
        private final float width, height, radius, top, bottom;
        private final int scale;
        private final Profile profile;
        private final Glaze glaze;
        private final double r, band, straightInset;
        private int row = Integer.MIN_VALUE, rgb = -1, plateauRgb = -1, plateauColor;
        private int lastRgb=-1,lastColor;
        private float lastDelta=Float.NaN,rowRim;
        private final float[] sideRims;
        private boolean straightSides;
        private double left, right, red, green, blue, light, chroma;
        private float ramp;

        public FaceBake(float width, float height, float radius, int scale,
                        float top, float bottom, Profile profile) {
            this(width,height,radius,scale,top,bottom,profile,Glaze.NONE);
        }

        public FaceBake(float width, float height, float radius, int scale,
                        float top, float bottom, Profile profile, Glaze glaze) {
            this.width=width; this.height=height; this.radius=radius; this.scale=scale;
            this.top=top; this.bottom=bottom; this.profile=profile; this.glaze=glaze;
            r=Math.clamp(radius, 0, Math.min(width, height)*.5);
            band=bevelWidth(r,scale,profile,Math.min(width,height));
            straightInset=Math.max(r,band);
            // At most one scratch array per bake, allocated before entering the pixel loop; only edge columns are read.
            if(profile!=Profile.FLAT && height>=2*straightInset) {
                int cols=(int)Math.ceil(width);
                sideRims=new float[cols];
                int leftEnd=Math.min(cols,(int)Math.ceil(straightInset)+1);
                int rightStart=Math.max(leftEnd,cols-leftEnd);
                for(int x=0;x<leftEnd;x++) sideRims[x]=(float)curvatureDelta(x+.5,height*.5,
                        width,height,radius,scale,profile);
                for(int x=rightStart;x<cols;x++) sideRims[x]=(float)curvatureDelta(x+.5,height*.5,
                        width,height,radius,scale,profile);
            } else sideRims=null;
        }

        public int shade(int argb, int column, int y) {
            if ((argb >>> 24)==0) return argb;
            if (row!=y) {
                row=y; ramp=verticalDelta(y,height,top,bottom); plateauRgb=-1;
                double cy=y+.5;
                // In these two rectangles the rounded-box SDF reduces to an edge distance.
                left=cy>=band && cy<=height-band
                        ? (cy>=r && cy<=height-r ? band : straightInset) : width;
                right=width-left;
                straightSides=cy>=straightInset && cy<=height-straightInset;
                if(profile!=Profile.FLAT && !straightSides && (cy<band || cy>height-band)
                        && straightInset<=width*.5)
                    rowRim=(float)curvatureDelta(width*.5,cy,width,height,radius,scale,profile);
                else rowRim=0;
            }
            // A glazed face varies across its plateau too, so it never takes the per-row plateau shortcut.
            boolean plateau=glaze.none() && (profile==Profile.FLAT || column+.5>=left && column+.5<=right);
            int source=argb & 0xffffff;
            if (plateau && source==plateauRgb) return (argb & 0xff000000) | plateauColor;
            float rim=0;
            if(!plateau) {
                if(column+.5>=straightInset && column+.5<=width-straightInset) rim=rowRim;
                else if(straightSides) rim=sideRims[column];
                else rim=(float)curvatureDelta(column+.5,y+.5,width,height,radius,scale,profile);
            }
            float delta=ramp+rim;
            if(!glaze.none()) delta+=(float)glazeDelta(column+.5,y+.5,width,height,radius,scale,glaze);
            if (delta==0) return argb;
            if(source==lastRgb && delta==lastDelta) return (argb & 0xff000000) | lastColor;
            if (source!=rgb) {
                rgb=source;
                red=(source>>>16 & 255)/255d; green=(source>>>8 & 255)/255d; blue=(source & 255)/255d;
                double max=Math.max(red,Math.max(green,blue)), min=Math.min(red,Math.min(green,blue));
                light=(max+min)*.5; chroma=max-min;
            }
            double next=Math.max(0,Math.min(1,light+delta/100d));
            double ratio=chroma==0 ? 0 : (1-Math.abs(2*next-1))/(1-Math.abs(2*light-1));
            int color=channel(next+(red-light)*ratio)<<16 | channel(next+(green-light)*ratio)<<8
                    | channel(next+(blue-light)*ratio);
            if (plateau) { plateauRgb=source; plateauColor=color; }
            lastRgb=source;lastDelta=delta;lastColor=color;
            return (argb & 0xff000000) | color;
        }
    }

    /** Preserve hue, HSL saturation and alpha; only lightness changes, with endpoint clamping. */
    public static int lightness(int argb, float points) {
        if ((argb >>> 24) == 0 || points == 0) return argb;
        double r = ((argb >>> 16) & 255) / 255d;
        double g = ((argb >>> 8) & 255) / 255d;
        double b = (argb & 255) / 255d;
        double max = Math.max(r, Math.max(g, b)), min = Math.min(r, Math.min(g, b));
        double light = (max + min) * .5, chroma = max - min;
        double next = Math.max(0, Math.min(1, light + points / 100d));
        // Scaling chroma around the new lightness preserves H and S without hue conversion.
        double ratio = chroma == 0 ? 0 : (1 - Math.abs(2 * next - 1)) / (1 - Math.abs(2 * light - 1));
        return (argb & 0xff000000) | channel(next + (r - light) * ratio) << 16
                | channel(next + (g - light) * ratio) << 8 | channel(next + (b - light) * ratio);
    }

    /** A black shadow behind a straight-alpha pixel, preserving its already-lit colour. */
    public static int shadowBehind(int argb, float shadowAlpha) {
        double a = (argb >>> 24) / 255d;
        double out = a + Math.max(0, Math.min(1, shadowAlpha)) * (1 - a);
        if (out == 0) return 0;
        double ratio = a / out;
        return (int) Math.round(out * 255) << 24
                | (int) Math.round(((argb >>> 16) & 255) * ratio) << 16
                | (int) Math.round(((argb >>> 8) & 255) * ratio) << 8
                | (int) Math.round((argb & 255) * ratio);
    }

    private static int channel(double value) { return (int) Math.round(Math.max(0, Math.min(1, value)) * 255); }
}
