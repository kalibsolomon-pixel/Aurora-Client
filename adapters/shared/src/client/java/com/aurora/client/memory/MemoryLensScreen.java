package com.aurora.client.memory;

import com.aurora.client.ui.component.Slider;

/** One key of the FOV or Shake row. A field of view shows in the picture while it is chosen. */
final class MemoryLensScreen extends MemoryValueScreen {
    private static final int[] FOVS = {30, 50, 70, 90, 110}, SHAKES = {0, 50, 100, 200, 400};
    private static final int MAX_SHAKE = (int) MemoryCameraPath.MAX_SHAKE_PERCENT;

    private final MemoryTrack track;

    MemoryLensScreen(MemoryViewerScreen parent, MemoryViewer.Session session, MemoryTrack track, MemoryEdits.KeyRef editing) {
        super(parent, session, track == MemoryTrack.FOV ? "Field of view key" : "Camera shake key", true, FOVS.length,
                editing != null ? Math.round(session.edits.keys(track).get(editing.index()).value)
                        : track == MemoryTrack.FOV ? Math.round(MemoryCamera.nextFov(net.minecraft.client.Minecraft.getInstance(), session))
                        : MemoryKeys.shownShake(session), editing, true);
        this.track = track;
    }

    private boolean fov() { return track == MemoryTrack.FOV; }
    private int min() { return fov() ? (int) MemoryCamera.MIN_FOV : 0; }
    private int max() { return fov() ? (int) MemoryCamera.MAX_FOV : MAX_SHAKE; }

    @Override long preset(int index) { return fov() ? FOVS[index] : SHAKES[index]; }
    @Override String label(int index) { return format(preset(index)); }
    @Override String format(long value) { return fov() ? Long.toString(value) : value + "%"; }

    @Override long parse(String draft) {
        try {
            long value = Long.parseLong(draft.strip().replace("%", "").strip());
            return value < min() || value > max() ? -1 : value;
        } catch (NumberFormatException notANumber) {
            return -1;
        }
    }

    @Override Slider slider() { return new Slider(() -> current, value -> select(Math.round(value)), min(), max(), 1); }

    @Override String preview(boolean valid) {
        if (fov()) session.fovPreview = valid ? current : 0;
        if (!valid) return "Enter a number from " + min() + " to " + max() + ".";
        return fov() ? "Lower numbers zoom in. FOV keys replace the lens and the camera keys’ own."
                : "0% is steady. Shows on Follow, Orbit and Camera Path.";
    }

    @Override void save(boolean addKey) {
        if (editing != null) MemoryKeys.setValue(session, editing, current);
        else MemoryKeys.put(session, track, current);
    }

    @Override void restore() { session.fovPreview = 0; }
}
