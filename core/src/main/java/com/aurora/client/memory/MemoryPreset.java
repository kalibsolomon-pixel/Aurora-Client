package com.aurora.client.memory;

/** Reusable framing and output preferences, independent of any recorded player or world. */
public record MemoryPreset(String mode, float fov, float roll, int shake,
                           MemoryCameraPath.Interpolation interpolation,
                           MemoryExportPlan.Format format, MemoryExportPlan.Resolution resolution,
                           MemoryExportPlan.FrameRate rate, MemoryExportPlan.Quality quality,
                           boolean audio, boolean hud) {
    public boolean valid() {
        return mode != null && interpolation != null && format != null && resolution != null && rate != null
                && quality != null && Float.isFinite(fov) && Float.isFinite(roll) && fov >= 0 && fov <= 180
                && Math.abs(roll) <= 360 && shake >= 0 && shake < MemoryCameraPath.SHAKE_LABELS.length;
    }
}
