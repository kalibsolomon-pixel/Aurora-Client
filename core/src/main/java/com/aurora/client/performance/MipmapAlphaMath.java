package com.aurora.client.performance;

/** Counts cutout coverage with two rolling scanlines and the vanilla 4x4 sample order. */
public final class MipmapAlphaMath {
    private static final float[] SAMPLE_T = { 0.125f, 0.375f, 0.625f, 0.875f };
    private static final float[] INV_SAMPLE_T = { 0.875f, 0.625f, 0.375f, 0.125f };

    private MipmapAlphaMath() {}

    @FunctionalInterface
    public interface Alpha {
        float at(int x, int y);
    }

    public static float alphaTestCoverage(int width, int height, float cutoff, float scale, Alpha alpha) {
        float[] top = new float[width];
        float[] bottom = new float[width];
        readRow(top, 0, scale, alpha);
        float total = 0.0f;
        for (int y = 1; y < height; y++) {
            readRow(bottom, y, scale, alpha);
            for (int x = 1; x < width; x++) {
                float a00 = top[x - 1], a10 = top[x];
                float a01 = bottom[x - 1], a11 = bottom[x];

                // Bilinear interpolation is a convex combination of the four corners;
                // a small margin around cutoff preserves exact IEEE-754 tie-breaking.
                float hiCutoff = cutoff + 1e-6f;
                float loCutoff = cutoff - 1e-6f;
                if (a00 > hiCutoff && a10 > hiCutoff && a01 > hiCutoff && a11 > hiCutoff) {
                    total += 1.0f;
                    continue;
                }
                if (a00 <= loCutoff && a10 <= loCutoff && a01 <= loCutoff && a11 <= loCutoff) {
                    continue;
                }

                float cell = 0.0f;
                for (int sy = 0; sy < 4; sy++) {
                    float fy = SAMPLE_T[sy];
                    float invFy = INV_SAMPLE_T[sy];
                    for (int sx = 0; sx < 4; sx++) {
                        float fx = SAMPLE_T[sx];
                        float invFx = INV_SAMPLE_T[sx];
                        float sample = a00 * invFx * invFy
                                + a10 * fx * invFy
                                + a01 * invFx * fy
                                + a11 * fx * fy;
                        if (sample > cutoff) cell += 1.0f;
                    }
                }
                total += cell / 16.0f;
            }
            float[] swap = top;
            top = bottom;
            bottom = swap;
        }
        return total / (float) ((width - 1) * (height - 1));
    }

    private static void readRow(float[] row, int y, float scale, Alpha alpha) {
        for (int x = 0; x < row.length; x++) {
            row[x] = Math.clamp(alpha.at(x, y) * scale, 0.0f, 1.0f);
        }
    }
}
