package com.aurora.client.hud;

import com.aurora.client.adapter.NativeGame;

import com.aurora.client.config.AuroraConfig;
import com.aurora.client.config.HitboxSettings;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.MobCategory;
import net.minecraft.world.entity.NeutralMob;
import net.minecraft.world.entity.boss.enderdragon.EnderDragonPart;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.monster.Enemy;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.entity.vehicle.VehicleEntity;
import com.aurora.client.feature.impl.HitboxPositionSmoother;
import com.aurora.client.adapter.NativeWorld;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.client.Camera;
import net.minecraft.client.renderer.rendertype.RenderTypes;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.EntityHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.AABB;
import net.minecraft.util.Mth;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;
import net.minecraft.world.entity.projectile.Projectile;

/**
 * Draws Aurora's custom hitbox visualization in the world. The Aurora feature
 * toggle is the sole gate; when enabled the renderer always draws and vanilla's
 * own debug hitbox pass is suppressed by {@code EntityRenderDispatcherMixin}.
 *
 * <p><b>Position interpolation (synced with entity model).</b> The hitbox is
 * rendered at the exact same tick-interpolated position
 * ({@code Mth.lerp(tickDelta, xOld, x)}) that vanilla uses for the entity
 * model. This guarantees the hitbox and the entity model are always perfectly
 * in sync — they overlap exactly every frame, which is the core requirement
 * for "hitboxes that feel right".
 *
 * <p>An earlier version routed the position through {@link HitboxPositionSmoother}
 * to smooth throttled/bundled movement packets. That approach was removed
 * because it <b>desynced the hitbox from the entity model</b>: the smoother
 * eased the hitbox toward the interpolated target while the entity model
 * rendered at the raw interpolated target, so the two drifted apart — the
 * hitbox appeared to lag behind or lead ahead of the model, which read as
 * "hitboxes feel off". The vanilla interpolation path is correct because it
 * matches what the entity model uses.
 *
 * <p><b>Camera-relative double precision.</b> Camera position is subtracted in
 * {@code double} precision before casting to {@code float} inside
 * {@link WorldLineRenderer}, preventing float-precision jitter at large world
 * coordinates. The PoseStack is NOT pre-translated by the camera.
 *
 * <p><b>Line rendering (Lunar/NoRisk style).</b> In MC 1.21.11, Mojang's
 * {@code RenderTypes.lines()} uses a GPU-side line expansion shader with
 * per-vertex line width ({@link VertexConsumer#setLineWidth}). This produces
 * clean, crisp wireframe edges at any pixel width — no more thick 3D cuboid
 * bars. All edges (box outline, eye-line box, look-direction line) share the
 * same line technique for a consistent, unified appearance.
 *
 * <p><b>See-through mode.</b> When enabled (default, matching Lunar/NoRisk),
 * lines are drawn via {@link net.minecraft.client.renderer.rendertype.RenderTypes#linesTranslucent()}
 * which renders without depth testing, so the full hitbox wireframe is visible
 * through the entity model — the signature competitive-client look.
 */
public final class HitboxRenderer {

    /**
     * Clears stale per-world smoothing state. Called on world join/respawn
     * (see {@code ClientPlayNetworkHandlerWorldJoinMixin}).
     */
    public static void resetFrameTiming() {
        HitboxPositionSmoother.clearAll();
    }

    /** Blocks around an entity's box still counted as visible (eye and look lines reach past it). */
    private static final double CULL_MARGIN = 1.0;

    public void render(NativeWorld ctx) {
        Minecraft client = Minecraft.getInstance();
        if (client == null || client.level == null) return;

        AuroraConfig cfg = AuroraConfig.get();
        if (!cfg.hitboxEnabled) return;
        if (HitboxVisibleEntities.hasSnapshot() && HitboxVisibleEntities.count() == 0) return;
        // The Aurora feature toggle is the sole gate -- when enabled, Aurora's
        // hitboxes always draw and EntityRenderDispatcherMixin suppresses the
        // vanilla pass so the two never overlap. F3+B is not consulted.

        Camera cam = com.aurora.client.adapter.NativeUi.mainCamera(client);
        if (cam == null) return;
        Vec3 camPos = cam.position();

        Entity activeTarget = resolveTarget(client);
        if (activeTarget instanceof EnderDragonPart part) activeTarget = part.parentMob;
        PoseStack matrices = ctx.poseStack();
        if (matrices == null) return;
        try (WorldGeometryBuffers consumers = WorldGeometryBuffers.begin(ctx)) {
            if (consumers == null) return;
            boolean sdf = WorldLineRenderer.sdfAvailable();

            // Match vanilla LevelRenderer: use the game-time partial tick (false) so
            // our interpolated AABB lines up with the camera and the entity model.
            float tickDelta = client.getDeltaTracker().getGameTimeDeltaPartialTick(false);
            Matrix4f model = matrices.last().pose();
            Entity cameraEntity = client.getCameraEntity();
            boolean detached = cam.isDetached();
            LocalPlayer player = client.player;

            HitboxSettings groups = cfg.hitboxGroups;

            // Legacy buffer sources can flush the previous consumer on a layer change.
            // Batch faces before lines, with no extra traversal for outline-only settings.
            boolean snapshot = HitboxVisibleEntities.hasSnapshot();
            var frustum = snapshot ? null : NativeGame.frustum(cam);
            int count = HitboxVisibleEntities.count();
            for (int pass = groups.hasFill() ? 0 : 1; pass < 2; pass++) {
                boolean fill = pass == 0;
                VertexConsumer buf = null;
                Vec3 eye = null;
                double rangeSquared = 0;
                var fallback = snapshot ? null : client.level.entitiesForRendering().iterator();
                for (int i = 0; snapshot ? i < count : fallback.hasNext(); i++) {
                    Entity entity = snapshot ? HitboxVisibleEntities.get(i) : fallback.next();
                    if (entity == null || entity.isRemoved() || entity.isSpectator()) continue;
                    if (entity == cameraEntity && !detached) continue;
                    var style = group(entity, groups).resolve(entity == activeTarget);
                    if (style == null || (fill && !style.fill)) continue;
                    if (!snapshot && !entity.shouldRender(camPos.x, camPos.y, camPos.z)) continue;
                    if (frustum != null && !frustum.isVisible(entity.getBoundingBox().inflate(CULL_MARGIN))) continue;
                    if (player != null && entity != player && (entity.isInvisible() || entity.isInvisibleTo(player))) continue;
                    if (fill) {
                        boolean checkReach = style.changeInReach && player != null && entity != player;
                        if (checkReach && eye == null) {
                            eye = player.getEyePosition(tickDelta);
                            double range = NativeGame.attackRange(player);
                            rangeSquared = range * range;
                        }
                        if (buf == null) buf = consumers.getBuffer(RenderTypes.debugQuads());
                        drawFill(buf, model, camPos, entity, tickDelta, style, checkReach ? eye : null, rangeSquared);
                        if (entity instanceof net.minecraft.world.entity.boss.enderdragon.EnderDragon dragon) {
                            for (var part : dragon.getSubEntities()) {
                                if (part != null) drawFill(buf, model, camPos, part, tickDelta, style, eye, rangeSquared);
                            }
                        }
                    } else {
                        if (buf == null) buf = WorldLineRenderer.getLineBuffer(consumers, sdf);
                        drawEntity(buf, model, camPos, entity, tickDelta, style, sdf);
                    }
                }
            }
        }
    }

    private static void drawFill(VertexConsumer buf, Matrix4f model, Vec3 camera, Entity entity, float delta,
                                 HitboxSettings.Style style, Vec3 eye, double rangeSquared) {
        AABB box = entity.getBoundingBox();
        double dx = Mth.lerp((double) delta, entity.xOld, entity.getX()) - entity.getX();
        double dy = Mth.lerp((double) delta, entity.yOld, entity.getY()) - entity.getY();
        double dz = Mth.lerp((double) delta, entity.zOld, entity.getZ()) - entity.getZ();
        boolean near = eye != null && HitboxSettings.withinReach(eye.x - dx, eye.y - dy, eye.z - dz,
                box.minX, box.minY, box.minZ, box.maxX, box.maxY, box.maxZ, rangeSquared);
        int color = style.fillArgb(near);
        if ((color >>> 24) == 0) return;
        WorldBoxFill.draw(buf, model,
                (float) (box.minX + dx - camera.x), (float) (box.minY + dy - camera.y), (float) (box.minZ + dz - camera.z),
                (float) (box.maxX + dx - camera.x), (float) (box.maxY + dy - camera.y), (float) (box.maxZ + dz - camera.z),
                color, true);
    }

    /** Stable vanilla types only. Never infer aggression from a mob's current AI target. */
    private static HitboxSettings.Group group(Entity entity, HitboxSettings groups) {
        if (entity instanceof Player) return groups.players;
        if (entity instanceof ItemEntity) return groups.items;
        if (entity instanceof Projectile) return groups.projectiles;
        if (entity instanceof VehicleEntity) return groups.vehicles;
        if (entity instanceof NeutralMob) return groups.neutral;
        if (entity instanceof Enemy || entity.getType().getCategory() == MobCategory.MONSTER) return groups.hostile;
        if (entity instanceof Mob) return groups.passive;
        return groups.other;
    }

    private static Entity resolveTarget(Minecraft client) {
        if (client.player == null || client.level == null) return null;
        if (client.crosshairPickEntity != null) return client.crosshairPickEntity;
        HitResult hr = client.hitResult;
        return hr instanceof EntityHitResult ehr ? ehr.getEntity() : null;
    }

    private static void drawEntity(VertexConsumer buf, Matrix4f model, Vec3 camPos,
                                   Entity e, float tickDelta,
                                   HitboxSettings.Style style, boolean sdf) {
        int color = style.color;
        float widthPx = (float) style.width;
        boolean eyeLine = style.eyeLine;
        boolean lookLine = style.lookDirection;
        double lookLen = style.lookLength;
        // Tick-interpolated position — EXACTLY what vanilla entity rendering uses.
        double ex = e.getX(), ey = e.getY(), ez = e.getZ();
        AABB raw = e.getBoundingBox();
        double ix, iy, iz, minX, minY, minZ, maxX, maxY, maxZ;
        if (e.xOld == ex && e.yOld == ey && e.zOld == ez) {
            ix = ex; iy = ey; iz = ez;
            minX = raw.minX; minY = raw.minY; minZ = raw.minZ;
            maxX = raw.maxX; maxY = raw.maxY; maxZ = raw.maxZ;
        } else {
            ix = Mth.lerp((double) tickDelta, e.xOld, ex);
            iy = Mth.lerp((double) tickDelta, e.yOld, ey);
            iz = Mth.lerp((double) tickDelta, e.zOld, ez);
            // Offset raw AABB in primitives to avoid a per-entity AABB allocation each frame.
            double dx = ix - ex, dy = iy - ey, dz = iz - ez;
            minX = raw.minX + dx; minY = raw.minY + dy; minZ = raw.minZ + dz;
            maxX = raw.maxX + dx; maxY = raw.maxY + dy; maxZ = raw.maxZ + dz;
        }

        double eyeY = 0, lx2 = 0, ly2 = 0, lz2 = 0;
        if (eyeLine || lookLine) {
            eyeY = iy + e.getEyeHeight();
            if (lookLine) {
                // getViewYRot/getViewXRot use interpolated head yaw on LivingEntity (remote PvP
                // players and mobs), matching vanilla F3+B instead of lagging body rotation.
                float lerpYaw   = e.getViewYRot(tickDelta);
                float lerpPitch = e.getViewXRot(tickDelta);
                float yawRad = -lerpYaw * Mth.DEG_TO_RAD - (float) Math.PI;
                float pitchRad = -lerpPitch * Mth.DEG_TO_RAD;
                float cosYaw = Mth.cos(yawRad);
                float sinYaw = Mth.sin(yawRad);
                float negCosPitch = -Mth.cos(pitchRad);
                double lookX = (double) (sinYaw * negCosPitch);
                double lookY = (double) Mth.sin(pitchRad);
                double lookZ = (double) (cosYaw * negCosPitch);
                lx2 = ix + lookX * lookLen;
                ly2 = eyeY + lookY * lookLen;
                lz2 = iz + lookZ * lookLen;
            }
        }

        if (e instanceof net.minecraft.world.entity.boss.enderdragon.EnderDragon dragon) {
            WorldLineRenderer.drawBoxOutline(buf, model, camPos, minX, minY, minZ, maxX, maxY, maxZ, color, widthPx, sdf);
            for (var part : dragon.getSubEntities()) {
                if (part == null) continue;
                AABB pr = part.getBoundingBox();
                double px = part.getX(), py = part.getY(), pz = part.getZ();
                double pdx = Mth.lerp((double) tickDelta, part.xOld, px) - px;
                double pdy = Mth.lerp((double) tickDelta, part.yOld, py) - py;
                double pdz = Mth.lerp((double) tickDelta, part.zOld, pz) - pz;
                WorldLineRenderer.drawBoxOutline(buf, model, camPos,
                        pr.minX + pdx, pr.minY + pdy, pr.minZ + pdz,
                        pr.maxX + pdx, pr.maxY + pdy, pr.maxZ + pdz,
                        color, widthPx, sdf);
            }
            if (eyeLine) {
                WorldLineRenderer.drawHorizontalRect(buf, model, camPos, minX, maxX, eyeY, minZ, maxZ, color, widthPx, sdf);
            }
            if (lookLine) {
                WorldLineRenderer.drawLine(buf, model, camPos, ix, eyeY, iz, lx2, ly2, lz2, color, widthPx, sdf);
            }
        } else {
            WorldLineRenderer.drawEntityHitbox(buf, model, camPos, minX, minY, minZ, maxX, maxY, maxZ,
                    eyeLine, eyeY, lookLine, ix, eyeY, iz, lx2, ly2, lz2, color, widthPx, sdf);
        }
    }
}
