package com.aurora.client.memory;

import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntitySpawnReason;
import com.aurora.client.adapter.MemoryNative;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.EntityHitResult;
import net.minecraft.world.phys.Vec3;

/**
 * The viewer's camera (ADR 0012), in the manner of Flashback's camera tools:
 *
 * <ul>
 *   <li><b>Free</b>: the spectator camera flies where you steer it.</li>
 *   <li><b>Their View</b>: through the target's eyes.</li>
 *   <li><b>Follow</b>: behind and above the target, turning with them.</li>
 *   <li><b>Orbit</b>: circling the target.</li>
 *   <li><b>Path</b>: flying the clip's camera keyframes, with their field of view and roll.</li>
 * </ul>
 *
 * The target is the recorded player unless one is picked (the entity under
 * the crosshair). Follow, Orbit and Path move an invisible marker entity that
 * the game renders from; it is placed every tick and the game interpolates
 * between ticks, so motion stays smooth at any frame rate.
 */
public final class MemoryCamera {
    public enum Mode {
        FREE("Free Camera"), THEIR_VIEW("Their View"), FOLLOW("Follow"), ORBIT("Orbit"), PATH("Camera Path");

        public final String label;

        Mode(String label) { this.label = label; }

        Mode next() { return values()[(ordinal() + 1) % values().length]; }
    }

    /** The rig's entity id: next to the camera player's, used by no server. */
    private static final int RIG_ID = MemoryViewer.CAMERA_ID - 1;
    private static final double FOLLOW_DISTANCE = 4.0;
    private static final double ORBIT_RADIUS = 5.0;
    private static final float[] VIEW_ANGLES = {0, 45, -45, 90, -90, 135, -135, 180};
    private static final double CLEARANCE = 0.18;
    private static final double PICK_RANGE = 64.0;
    /** Keyframes this close in time replace each other. */
    static final long KEYFRAME_SNAP_MS = 100;

    private MemoryCamera() {}

    /** Cycles the camera mode; Path needs two keyframes. */
    public static void cycle(Minecraft mc) {
        MemoryViewer.Session s = MemoryViewer.session();
        if (s == null) return;
        Mode next = s.mode.next();
        if (next == Mode.PATH && !pathReady(s)) next = next.next();
        set(mc, s, next);
    }

    /** Camera Path needs two keys to fly between, on a row that is switched on. */
    static boolean pathReady(MemoryViewer.Session s) { return s.edits.activeCamera().size() >= 2; }

    static void set(Minecraft mc, MemoryViewer.Session s, Mode mode) {
        s.mode = mode;
        if (!s.loading) place(mc, s, true);
        MemoryNotices.editorStatus(mode.label);
    }

    /** The entity under the crosshair becomes the target; with nothing there, the recorded player again. */
    public static void pickTarget(Minecraft mc) {
        MemoryViewer.Session s = MemoryViewer.session();
        if (s == null || mc.level == null) return;
        Entity eye = mc.getCameraEntity() == null ? mc.player : mc.getCameraEntity();
        Entity picked = eye == null ? null : pick(eye);
        if (picked == null || picked == eye || picked.getId() == RIG_ID) {
            s.targetId = Integer.MIN_VALUE;
            MemoryNotices.editorStatus("Target: you");
        } else {
            s.targetId = picked.getId();
            MemoryNotices.editorStatus("Target: " + picked.getName().getString());
        }
    }

    private static Entity pick(Entity eye) {
        Vec3 from = eye.getEyePosition();
        Vec3 look = eye.getViewVector(1f);
        Vec3 to = from.add(look.scale(PICK_RANGE));
        EntityHitResult hit = net.minecraft.world.entity.projectile.ProjectileUtil.getEntityHitResult(
                eye, from, to, eye.getBoundingBox().expandTowards(look.scale(PICK_RANGE)).inflate(1.0),
                e -> !e.isSpectator() && e.getId() != RIG_ID && e.getId() != MemoryViewer.CAMERA_ID, PICK_RANGE * PICK_RANGE);
        return hit == null ? null : hit.getEntity();
    }

    static Entity target(Minecraft mc, MemoryViewer.Session s) {
        if (mc.level == null) return null;
        Entity picked = s.targetId == Integer.MIN_VALUE ? null : mc.level.getEntity(s.targetId);
        return picked != null ? picked : mc.level.getEntity(s.recordedPlayerId);
    }

    /** Adds a keyframe where the camera is now (or replaces one at this time). */
    public static void addKeyframe(Minecraft mc) {
        MemoryViewer.Session s = MemoryViewer.session();
        if (s == null || mc.player == null) return;
        s.edits.putKeyframe(view(mc, s, s.playback.positionMs(), s.interpolation), KEYFRAME_SNAP_MS);
        MemoryViewer.editsChanged(s, "Camera keyframe " + s.edits.camera.size() + " at " + MemoryNotices.duration(s.positionFromStart()));
    }

    /** What the camera sees now, as a key. */
    private static MemoryEdits.CameraKeyframe view(Minecraft mc, MemoryViewer.Session s, long timeMs, MemoryCameraPath.Interpolation easing) {
        Entity view = s.mode == Mode.FREE ? mc.player : mc.getCameraEntity();
        if (view == null) view = mc.player;
        // The lens set with -/= and Z/X, so a path can zoom and tilt from key to key.
        float fov = s.lensFov > 0 ? s.lensFov : mc.options.fov().get();
        return new MemoryEdits.CameraKeyframe(timeMs, view.getX(), view.getEyeY(), view.getZ(),
                view.getYRot(), view.getXRot(), fov, s.lensRoll, easing);
    }

    /** Points key {@code index} at what the camera sees now, at the same moment and easing. */
    static void replaceKeyframe(Minecraft mc, MemoryViewer.Session s, int index) {
        if (mc.player == null || index >= s.edits.camera.size()) return;
        var old = s.edits.camera.get(index);
        s.edits.camera.set(index, view(mc, s, old.timeMs, MemoryCameraPath.Interpolation.parse(old.interpolation)));
        MemoryViewer.editsChanged(s, "Camera key replaced");
        s.select(java.util.List.of(new MemoryEdits.KeyRef(MemoryTrack.CAMERA, index)));
    }

    /** Takes the free camera to key {@code index}, lens and all, to adjust the shot from there. */
    static void standAt(Minecraft mc, MemoryViewer.Session s, int index) {
        if (mc.player == null || index >= s.edits.camera.size()) return;
        var key = s.edits.camera.get(index);
        set(mc, s, Mode.FREE);
        mc.player.snapTo(key.x, key.y - mc.player.getEyeHeight(), key.z, key.yaw, key.pitch);
        s.lensFov = key.fov;
        s.lensRoll = key.roll;
    }

    public static void removeKeyframe() {
        MemoryViewer.Session s = MemoryViewer.session();
        if (s == null) return;
        if (s.edits.removeKeyframeNear(s.playback.positionMs(), 1_000)) {
            MemoryViewer.editsChanged(s, "Camera keyframe removed");
        } else {
            MemoryNotices.editorStatus("No camera keyframe within a second of here");
        }
    }

    public static void clearKeyframes() {
        MemoryViewer.Session s = MemoryViewer.session();
        if (s == null || s.edits.camera.isEmpty()) return;
        s.edits.camera.clear();
        MemoryViewer.editsChanged(s, "Camera keyframes cleared");
    }

    /** How new keyframes move on to the next. */
    public static void cycleInterpolation() {
        MemoryViewer.Session s = MemoryViewer.session();
        if (s == null) return;
        s.interpolation = s.interpolation.next();
        MemoryNotices.editorStatus("New keyframes: " + s.interpolation.label);
    }

    /** Steps handheld shake (Follow, Orbit and Camera Path) through Off, Subtle and Strong. */
    public static void cycleShake() {
        MemoryViewer.Session s = MemoryViewer.session();
        if (s == null) return;
        s.edits.cameraShake = (s.edits.cameraShake + 1) % MemoryCameraPath.SHAKE_LABELS.length;
        MemoryViewer.editsChanged(s, "Camera shake: " + shakeLabel(s));
    }

    static String shakeLabel(MemoryViewer.Session s) {
        return MemoryCameraPath.SHAKE_LABELS[Math.floorMod(s.edits.cameraShake, MemoryCameraPath.SHAKE_LABELS.length)];
    }

    /** Every tick: places the rig for Follow, Orbit and Path, or points the game at the right camera entity. */
    static void tick(Minecraft mc, MemoryViewer.Session s) {
        if (mc.level == null || mc.player == null) return;
        MemoryVisuals.tick(mc, s);
        place(mc, s, false);
    }

    static void place(Minecraft mc, MemoryViewer.Session s, boolean jumped) {
        if (mc.level == null || mc.player == null) return;
        switch (s.mode) {
            case FREE -> {
                if (mc.getCameraEntity() != mc.player) mc.setCameraEntity(mc.player);
            }
            case THEIR_VIEW -> {
                Entity target = target(mc, s);
                if (target != null && mc.getCameraEntity() != target) mc.setCameraEntity(target);
            }
            case FOLLOW, ORBIT, PATH -> {
                Entity rig = rig(mc);
                if (rig == null) return;
                MemoryCameraPath.Pose pose = pose(mc, s);
                if (pose == null) return;
                // A Hold cut (or a jump back in time) must not glide across the frame: snap to the new shot.
                long now = s.playback.positionMs();
                boolean snap = jumped || mc.getCameraEntity() != rig
                        || s.mode != Mode.PATH && Math.abs(MemoryCameraPath.wrap(pose.yaw() - rig.getYRot())) > 40
                        || s.mode == Mode.PATH
                        && (s.pathMs < 0 || now < s.pathMs || MemoryCameraPath.cuts(s.edits.activeCamera(), s.pathMs, now));
                s.pathMs = s.mode == Mode.PATH ? now : -1;
                var keyed = s.edits.active(MemoryTrack.SHAKE);
                float[] shake = MemoryCameraPath.shakePercent(now, keyed.isEmpty()
                        ? MemoryCameraPath.shakePercent(s.edits.cameraShake) : MemoryKeyTrack.sample(keyed, now));
                rig.setOldPosAndRot();
                rig.setPos(pose.x(), pose.y(), pose.z());
                rig.setYRot(pose.yaw() + shake[0]);
                rig.setXRot(pose.pitch() + shake[1]);
                // A turn past ±180 must not make the game's interpolation spin the long way.
                rig.yRotO = rig.getYRot() - MemoryCameraPath.wrap(rig.getYRot() - rig.yRotO);
                if (snap) rig.setOldPosAndRot();
                if (mc.getCameraEntity() != rig) mc.setCameraEntity(rig);
            }
        }
    }

    private static MemoryCameraPath.Pose pose(Minecraft mc, MemoryViewer.Session s) {
        if (s.mode == Mode.PATH) return MemoryCameraPath.sample(s.edits.activeCamera(), s.playback.positionMs());
        Entity target = target(mc, s);
        if (target == null) return null;
        if (s.mode == Mode.FOLLOW)
            return frameTarget(mc, target, target.getYRot(), FOLLOW_DISTANCE, 1.6);
        long footage = s.timeline.footageMs(s.timeline.startMs(), s.playback.positionMs());
        return frameTarget(mc, target, MemoryCameraPath.orbitYaw(footage), ORBIT_RADIUS, 1.5);
    }

    static MemoryCameraPath.Pose opening(Minecraft mc, Entity target) {
        return frameTarget(mc, target, target.getYRot(), 3, 1);
    }

    /** Prefer the requested angle. Try eye height under ceilings, then look over a shoulder in corners. */
    private static MemoryCameraPath.Pose frameTarget(Minecraft mc, Entity target, float desiredYaw,
                                                      double distance, double rise) {
        Vec3 eye = target.getEyePosition();
        // Keep the player's upper body visible above the editor, even under a low ceiling.
        double aim = Math.min(0.85, target.getEyeHeight() * 0.5);
        float pitch = (float) Math.toDegrees(Math.atan2(rise + aim, distance));
        float lowPitch = (float) Math.toDegrees(Math.atan2(aim, distance));
        MemoryCameraPath.Pose best = null;
        double room = -1;
        for (float turn : VIEW_ANGLES) {
            float yaw = desiredYaw + turn;
            Vec3 back = Vec3.directionFromRotation(0, yaw).scale(-distance);
            for (int i = 0; i < 2; i++) {
                var shot = framed(mc, target, eye, i == 0 ? back.add(0, rise, 0) : back, yaw, i == 0 ? pitch : lowPitch);
                double space = eye.distanceToSqr(shot.x(), shot.y(), shot.z());
                if (space >= 4) return shot;
                if (space > room) {
                    best = shot;
                    room = space;
                }
            }
        }
        return best;
    }

    /** Pull a third-person camera forward along its sightline before it crosses a block. */
    private static MemoryCameraPath.Pose framed(Minecraft mc, Entity target, Vec3 eye, Vec3 offset,
                                                 float yaw, float pitch) {
        Vec3 at = eye.add(offset);
        var hit = mc.level.clip(new ClipContext(eye, at, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, target));
        if (hit.getType() != HitResult.Type.MISS) {
            double room = Math.max(0, eye.distanceTo(hit.getLocation()) - CLEARANCE);
            at = eye.add(offset.scale(room / offset.length()));
        }
        return new MemoryCameraPath.Pose(at.x, at.y, at.z, yaw, pitch, 0, 0);
    }

    /** The invisible marker the camera renders from, made once per replay world. */
    private static Entity rig(Minecraft mc) {
        Entity existing = mc.level.getEntity(RIG_ID);
        if (existing != null) return existing;
        Entity rig = MemoryNative.markerType().create(mc.level, EntitySpawnReason.LOAD);
        if (rig == null) return null;
        rig.setId(RIG_ID);
        Entity from = mc.getCameraEntity() == null ? mc.player : mc.getCameraEntity();
        rig.snapTo(from.getX(), from.getEyeY(), from.getZ(), from.getYRot(), from.getXRot());
        mc.level.addEntity(rig);
        return rig;
    }

    // ---- The lens: field of view and roll for the cameras the player steers ----

    static final float LENS_STEP = 5f;
    static final float MIN_FOV = 10f, MAX_FOV = 130f, MAX_ROLL = 90f;

    /** Narrows ({@code -1}) or widens ({@code +1}) the field of view by one step. */
    public static void zoom(Minecraft mc, int direction) {
        MemoryViewer.Session s = MemoryViewer.session();
        if (s == null) return;
        float from = s.lensFov > 0 ? s.lensFov : mc.options.fov().get();
        s.lensFov = Math.max(MIN_FOV, Math.min(MAX_FOV, from + direction * LENS_STEP));
        MemoryNotices.editorStatus((s.edits.active(MemoryTrack.FOV).isEmpty() ? "Field of view " : "Next FOV key: ") + Math.round(s.lensFov));
    }

    /** Tilts the view one step left ({@code -1}) or right ({@code +1}). */
    public static void tilt(int direction) {
        MemoryViewer.Session s = MemoryViewer.session();
        if (s == null) return;
        s.lensRoll = Math.max(-MAX_ROLL, Math.min(MAX_ROLL, s.lensRoll + direction * LENS_STEP));
        MemoryNotices.editorStatus("Roll " + Math.round(s.lensRoll) + "°");
    }

    /** Back to the game's field of view and a level horizon. */
    public static void resetLens() {
        MemoryViewer.Session s = MemoryViewer.session();
        if (s == null || (s.lensFov == 0 && s.lensRoll == 0)) return;
        s.lensFov = 0;
        s.lensRoll = 0;
        MemoryNotices.editorStatus("Lens reset");
    }

    /** {@code "FOV 50 · Roll 10°"} when the lens differs from the game's, else empty. */
    static String lensLabel(MemoryViewer.Session s) {
        String fov = s.lensFov > 0 ? "FOV " + Math.round(s.lensFov) : "";
        String roll = s.lensRoll != 0 ? "Roll " + Math.round(s.lensRoll) + "°" : "";
        if (fov.isEmpty()) return roll;
        return roll.isEmpty() ? fov : fov + MemoryText.SEPARATOR + roll;
    }

    /** The field of view this frame: the FOV keys', else the path's while flying one, else the lens set by hand, else 0 for the game's. */
    public static float fov(float partialTick) {
        MemoryViewer.Session s = MemoryViewer.session();
        if (s == null) return 0;
        if (s.fovPreview > 0) return s.fovPreview;
        if (s.mode == Mode.THEIR_VIEW) return 0;
        var keyed = s.edits.active(MemoryTrack.FOV);
        if (!keyed.isEmpty()) return Math.clamp((float) MemoryKeyTrack.sample(keyed, framePosition(s, partialTick)), MIN_FOV, MAX_FOV);
        if (s.mode != Mode.PATH || !pathReady(s)) return s.lensFov;
        MemoryCameraPath.Pose pose = MemoryCameraPath.sample(s.edits.activeCamera(), framePosition(s, partialTick));
        return pose == null ? 0 : pose.fov();
    }

    /** The field of view a new FOV key keeps: the lens set by hand, else what the picture shows. */
    static float nextFov(Minecraft mc, MemoryViewer.Session s) {
        if (s.lensFov > 0) return s.lensFov;
        float shown = fov(1);
        return shown > 0 ? shown : mc.options.fov().get();
    }

    /** The roll this frame, in degrees: the path's while flying one, else the lens set by hand. */
    public static float roll(float partialTick) {
        MemoryViewer.Session s = MemoryViewer.session();
        if (s == null) return 0;
        if (s.mode != Mode.PATH || !pathReady(s)) return s.mode == Mode.THEIR_VIEW ? 0 : s.lensRoll;
        MemoryCameraPath.Pose pose = MemoryCameraPath.sample(s.edits.activeCamera(), framePosition(s, partialTick));
        return pose == null ? 0 : pose.roll();
    }

    /** Playback position between ticks, for lens values that change every frame. */
    private static long framePosition(MemoryViewer.Session s, float partialTick) {
        if (s.playback.paused()) return s.playback.positionMs();
        long step = s.playback.speed() >= 1 ? Math.round(50 * s.playback.speed()) : 50;
        return s.playback.positionMs() - step + Math.round(step * partialTick);
    }

    /** The recorded time the picture shows, between ticks, for sound that has to run smoothly with it. */
    static double pictureMs(MemoryViewer.Session s, float partialTick) {
        if (s.playback.paused()) return s.playback.positionMs();
        double step = 50 * Math.max(1, s.playback.speed());
        return s.playback.positionMs() - step + step * partialTick;
    }

    /** The label shown on the bar and in the controls. */
    static String label(Minecraft mc, MemoryViewer.Session s) {
        if (s.mode == Mode.FREE || s.mode == Mode.PATH) return s.mode.label;
        Entity target = target(mc, s);
        String who = target == null || target.getId() == s.recordedPlayerId ? "you" : target.getName().getString();
        return s.mode.label + ": " + who;
    }

    static boolean isRig(Entity entity) {
        return entity.getId() == RIG_ID;
    }
}
