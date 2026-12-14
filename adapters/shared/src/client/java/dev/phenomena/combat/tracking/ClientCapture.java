package dev.phenomena.combat.tracking;

import com.aurora.client.pulsar.PulsarReach;
import dev.phenomena.PhenomenaClient;
import dev.phenomena.combat.events.*;
import dev.phenomena.combat.events.CombatEvent.*;
import dev.phenomena.combat.metrics.Geometry;
import dev.phenomena.combat.quality.*;
import java.util.Objects;
import net.minecraft.client.Minecraft;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.protocol.game.ClientboundAnimatePacket;
import net.minecraft.network.protocol.game.ClientboundDamageEventPacket;
import net.minecraft.network.protocol.game.ClientboundPlayerCombatKillPacket;
import net.minecraft.network.protocol.game.ClientboundSetEntityMotionPacket;
import net.minecraft.network.protocol.game.ClientboundSoundPacket;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.world.damagesource.DamageTypes;
import net.minecraft.world.entity.*;
import net.minecraft.world.entity.decoration.ArmorStand;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.phys.*;

/**
 * Reads Minecraft state on the client thread and turns it into immutable reach, aim, accuracy,
 * jump-reset and match observations. All hooks are read-only. Packet observations are low frequency
 * (damage, sound, death, title); per-tick work is a few field reads during an engagement.
 */
public final class ClientCapture {
  private static Entity trackedTarget;
  private static Entity cachedTrackedEntity;
  private static String cachedTrackedUuid;
  private static net.minecraft.client.multiplayer.ClientLevel lastLevel;
  /** Tracks the last non-null level across transient null ticks during proxy server transfers. */
  private static net.minecraft.client.multiplayer.ClientLevel lastNonNullLevel;
  private static long sequence, clientTick;
  private static boolean jumpHeld, jumpConsumed;
  private static boolean connected, localDeathReported;
  /** The opponent entity each was reported for; a respawned opponent is a new entity. */
  private static Entity deadTarget, removedTarget, spectatorTarget;
  private static boolean localSpectatorReported;

  /**
   * Horizontal blocks within {@link #TELEPORT_TICKS} ticks that only a teleport covers; an elytra
   * stays well below. The window spans the few ticks a remote entity can interpolate a teleport.
   */
  private static final double TELEPORT_BLOCKS = 16;

  private static final int TELEPORT_TICKS = 4;
  private static final Vec3[] localTrail = new Vec3[TELEPORT_TICKS];
  private static final Vec3[] targetTrail = new Vec3[TELEPORT_TICKS];
  private static Player trailPlayer;
  private static double localHealth;
  private static float lastPlayerHealth = -1f;
  private static Entity trailTarget;
  private static Item cachedWeaponItem;
  private static int cachedWeaponSlot = -1, cachedWeaponAttrHash;
  private static String cachedWeaponKey;
  private static net.minecraft.client.multiplayer.ClientLevel cachedWorldLevel;
  private static String cachedWorldKey;
  private static Player cachedPlayer;
  private static String cachedPlayerName;
  private static final long ORIGIN = System.nanoTime();

  /** Bounded entity UUID to display label (type or player name); local display metadata only. */
  private static final java.util.Map<String, String> LABELS =
      new java.util.LinkedHashMap<>(32, .75f, true) {
        @Override
        protected boolean removeEldestEntry(java.util.Map.Entry<String, String> eldest) {
          return size() > 32;
        }
      };

  /** Bounded set of entity UUIDs seen as players; local display metadata only. */
  private static final java.util.Set<String> PLAYERS =
      java.util.Collections.newSetFromMap(
          new java.util.LinkedHashMap<>(32, .75f, true) {
            @Override
            protected boolean removeEldestEntry(java.util.Map.Entry<String, Boolean> eldest) {
              return size() > 64;
            }
          });

  private ClientCapture() {}

  /** Whether the entity with this UUID was a player when capture last saw it. */
  public static boolean isPlayer(String uuid) {
    return uuid != null && PLAYERS.contains(uuid);
  }

  public static void startTick() {
    if (!PhenomenaClient.capturing()) return;
    clientTick++;
    var mc = Minecraft.getInstance();
    if (mc.player == null) {
      jumpHeld = false;
      jumpConsumed = false;
      return;
    }
    // One actual jump per press: a held key must not report every landing as a new jump.
    boolean down = mc.options.keyJump.isDown();
    if (down && !jumpHeld) jumpConsumed = false;
    if (!down) jumpConsumed = false;
    jumpHeld = down;
  }

  private static String weaponKey(Player p) {
    var stack = p.getMainHandItem();
    Item item = stack.isEmpty() ? null : stack.getItem();
    int slot = p.getInventory().getSelectedSlot();
    int attrHash = Objects.hashCode(stack.get(DataComponents.ATTRIBUTE_MODIFIERS));
    if (cachedWeaponKey != null
        && item == cachedWeaponItem
        && slot == cachedWeaponSlot
        && attrHash == cachedWeaponAttrHash) return cachedWeaponKey;
    String key =
        (item == null ? "fist" : BuiltInRegistries.ITEM.getKey(item).toString())
            + ";slot="
            + slot
            + ";attributes="
            + attrHash;
    cachedWeaponItem = item;
    cachedWeaponSlot = slot;
    cachedWeaponAttrHash = attrHash;
    cachedWeaponKey = key;
    return key;
  }

  /**
   * Actual vanilla jump method, not just an input press or a knockback-induced ground transition.
   */
  public static void jumped(LivingEntity entity) {
    if (!PhenomenaClient.capturing()) return;
    var mc = Minecraft.getInstance();
    if (entity != mc.player
        || !mc.options.keyJump.isDown()
        || jumpConsumed
        || entity.isInWater()
        || entity.onClimbable()
        || entity.isPassenger()
        || !entity.onGround()
        || entity.getDeltaMovement().y <= 0) return;
    jumpConsumed = true;
    emit(
        Kind.JUMP,
        "local",
        null,
        Confidence.OBSERVED,
        null,
        "actual jumpFromGround; vy=" + entity.getDeltaMovement().y,
        Context.jump(entity.isSprinting()));
  }

  private static String host(Minecraft mc) {
    return mc.getCurrentServer() == null ? "singleplayer" : mc.getCurrentServer().ip;
  }

  public static String currentHost() {
    return host(Minecraft.getInstance());
  }

  public static String currentWorld() {
    var mc = Minecraft.getInstance();
    if (mc.level == null) return null;
    if (mc.level != cachedWorldLevel) {
      cachedWorldLevel = mc.level;
      cachedWorldKey = mc.level.dimension().identifier().toString();
    }
    return cachedWorldKey;
  }

  private static String playerName(Player player) {
    if (player != cachedPlayer || cachedPlayerName == null) {
      cachedPlayer = player;
      cachedPlayerName = player.getName().getString();
    }
    return cachedPlayerName;
  }

  public static long clientTick() {
    return clientTick;
  }

  public static java.util.List<String> knownNames() {
    var names = new java.util.ArrayList<>(LABELS.values());
    var mc = Minecraft.getInstance();
    if (mc.player != null) names.add(mc.player.getName().getString());
    if (mc.getConnection() != null)
      mc.getConnection().getOnlinePlayers().forEach(p -> names.add(p.getProfile().name()));
    return names;
  }

  public static void systemMessage(String text, boolean overlay) {
    if (!PhenomenaClient.capturing()) return;
    announcement(text, overlay ? Announcements.Origin.OVERLAY : Announcements.Origin.SYSTEM);
  }

  public static void title(String text) {
    if (!PhenomenaClient.capturing()) return;
    announcement(text, Announcements.Origin.TITLE);
  }

  public static void subtitle(String text) {
    if (!PhenomenaClient.capturing()) return;
    announcement(text, Announcements.Origin.SUBTITLE);
  }

  private static void announcement(String text, Announcements.Origin origin) {
    var mc = Minecraft.getInstance();
    if (mc.player == null || PhenomenaClient.recording == null) return;
    String host = host(mc);
    long now = now();
    // Packets can announce the match before the first END_CLIENT_TICK in its new level.
    PhenomenaClient.recording.context(
        host, mc.player.getName().getString(), currentWorld(), now, clientTick);
    var m = Announcements.interpret(host, text, origin).orElse(null);
    String local = mc.player.getName().getString();
    if (m != null) PhenomenaClient.recording.announcement(host, local, m, now);
    if ((m == null || m.kind() == Announcements.Kind.NOTE)
        && (origin == Announcements.Origin.SYSTEM
            || origin == Announcements.Origin.TITLE
            || origin == Announcements.Origin.SUBTITLE))
      PhenomenaClient.recording.chat(host, local, text, origin, now);
    PhenomenaClient.diagnostics.announcement(
        host,
        text,
        origin,
        m,
        now,
        m == null ? "No observed rule" : PhenomenaClient.engine.evidenceDecision(now));
  }

  public static String label(String uuid) {
    return uuid == null ? null : LABELS.get(uuid);
  }

  private static void remember(Entity entity) {
    String label =
        entity instanceof Player p
            ? p.getName().getString()
            : entity.getType().getDescription().getString();
    LABELS.put(entity.getUUID().toString(), label);
    if (entity instanceof Player) PLAYERS.add(entity.getUUID().toString());
  }

  public static long now() {
    return System.nanoTime() - ORIGIN;
  }

  private static void emit(
      Kind kind, String actor, String target, Confidence c, Attack a, String detail) {
    emit(kind, actor, target, c, a, detail, null);
  }

  private static void emit(
      Kind kind,
      String actor,
      String target,
      Confidence c,
      Attack a,
      String detail,
      Context context) {
    if (PhenomenaClient.recording != null) {
      var event =
          new CombatEvent(
              ++sequence, now(), kind, actor, target, c, a, detail, clientTick, context);
      PhenomenaClient.diagnostics.event(currentHost(), event);
      PhenomenaClient.recording.accept(event);
    }
  }

  public static void emptySwing() {
    if (!PhenomenaClient.capturing()) return;
    if (!PhenomenaClient.config.tracking && !PhenomenaClient.recording.manual()) return;
    var mc = Minecraft.getInstance();
    if (mc.player != null
        && mc.level != null
        && com.aurora.client.adapter.NativeUi.screen(mc) == null
        && mc.hitResult != null
        && mc.hitResult.getType() == HitResult.Type.MISS) {
      LivingEntity aimed = null;
      // Attack-time query only, never a per-frame scan. The expanded box admits opening misses
      // before a successful hit. Facing unrelated empty space supplies no combat evidence.
      var eye = mc.player.getEyePosition(1);
      var end = eye.add(mc.player.getViewVector(1).scale(6));
      double nearest = Double.POSITIVE_INFINITY;
      for (var candidate :
          mc.level.getEntitiesOfClass(
              LivingEntity.class,
              mc.player.getBoundingBox().inflate(6),
              entity ->
                  entity != mc.player
                      && !(entity instanceof ArmorStand)
                      && entity.isAlive()
                      && !entity.isSpectator()
                      && mc.player.hasLineOfSight(entity))) {
        if (!PhenomenaClient.engine.acceptsTarget(
            candidate.getUUID().toString(),
            candidate instanceof Player p
                ? p.getName().getString()
                : candidate.getType().getDescription().getString())) continue;
        var contact =
            candidate.getBoundingBox().inflate(candidate.getPickRadius() + .35).clip(eye, end);
        if (contact.isPresent() && eye.distanceToSqr(contact.get()) < nearest) {
          aimed = candidate;
          nearest = eye.distanceToSqr(contact.get());
        }
      }
      if (aimed != null) capture(mc.player, aimed, true);
      else
        emit(
            Kind.ATTACK,
            "local",
            null,
            Confidence.OBSERVED,
            null,
            "empty-swing; no aimed opponent");
    }
  }

  public static void attack(Player player, Entity target) {
    if (!PhenomenaClient.capturing()) return;
    capture(player, target, false);
  }

  private static void capture(Player player, Entity target, boolean empty) {
    var mc = Minecraft.getInstance();
    if (player != mc.player
        || !(target instanceof LivingEntity living)
        || living.isDeadOrDying() // a click on a dying opponent is not a new fight
        || target.isSpectator()
        || player.isSpectator()
        || (!PhenomenaClient.config.tracking && !PhenomenaClient.recording.manual())) return;
    remember(target);
    // Attacks run in Minecraft.tick right after pick(1.0F): measure what that pick measured, the
    // current eye to the current target box, never frame-interpolated positions (PulsarReach).
    var eye = player.getEyePosition(1);
    var view = player.getViewVector(1);
    var b = target.getBoundingBox().inflate(target.getPickRadius());
    var box = new Geometry.Box(b.minX, b.minY, b.minZ, b.maxX, b.maxY, b.maxZ);
    var origin = new Geometry.Vec(eye.x, eye.y, eye.z);
    var ray = new Geometry.Vec(view.x, view.y, view.z);
    double range = player.getAttackRangeWith(player.getMainHandItem()).effectiveMaxRange(player);
    var picked =
        mc.hitResult instanceof EntityHitResult hit && hit.getEntity() == target
            ? new Geometry.Vec(hit.getLocation().x, hit.getLocation().y, hit.getLocation().z)
            : null;
    var measured = PulsarReach.measure(origin, ray, box, range, picked);
    var contact = measured.contact();
    var normalized = contact.map(box::normalize).orElse(new Geometry.Vec(-1, -1, -1));
    double reach = measured.distance();
    var region = MeleeAim.region(origin, box, range);
    boolean visibleContact = contact.isPresent();
    if (visibleContact && mc.level != null) {
      var point = contact.get();
      var block =
          mc.level.clip(
              new net.minecraft.world.level.ClipContext(
                  eye,
                  new Vec3(point.x(), point.y(), point.z()),
                  net.minecraft.world.level.ClipContext.Block.COLLIDER,
                  net.minecraft.world.level.ClipContext.Fluid.NONE,
                  player));
      visibleContact =
          block.getType() == HitResult.Type.MISS
              || eye.distanceTo(block.getLocation()) + .001 >= reach;
    }
    String weapon = weaponKey(player);
    boolean blocking = target instanceof LivingEntity le && le.isBlocking();
    boolean facing = false;
    if (blocking) {
      // Vanilla blocks melee arriving in front of the blocker's horizontal view direction.
      var look = target.getViewVector(1);
      var toAttacker = player.position().subtract(target.position());
      facing = look.x * toAttacker.x + look.z * toAttacker.z > 0;
    }
    emit(
        Kind.ATTACK,
        "local",
        target.getUUID().toString(),
        Confidence.OBSERVED,
        new Attack(
            reach,
            normalized.x(),
            normalized.y(),
            normalized.z(),
            visibleContact,
            new Measurement(
                weapon,
                origin,
                box,
                region,
                MeleeAim.classify(normalized, region, box, visibleContact),
                player.isCreative() ? PulsarReach.CREATIVE_MODE : "MELEE_ATTEMPT")),
        (empty ? "empty-swing; plausible recent opponent; " : "")
            + (picked != null ? "eye-to-attack-pick-contact" : "eye-to-client-target-box")
            + "; margin="
            + target.getPickRadius(),
        Context.target(blocking, facing));
    // Follow whoever the engine now fights; a single stray hit on a passer-by does not move it.
    if (target.getUUID().toString().equals(PhenomenaClient.engine.opponent()))
      trackedTarget = target;
  }

  /** Called at TAIL, after vanilla's main-thread packet dispatch guard. Reads only. */
  public static void damage(ClientboundDamageEventPacket packet) {
    if (!PhenomenaClient.capturing()) return;
    var mc = Minecraft.getInstance();
    if (mc.player == null
        || mc.level == null
        || (!PhenomenaClient.config.tracking && !PhenomenaClient.recording.manual())) return;
    var target = mc.level.getEntity(packet.entityId());
    var cause = mc.level.getEntity(packet.sourceCauseId());
    if (target == null) return;
    if (target == mc.player) {
      if (cause != null) remember(cause);
      var engine = PhenomenaClient.engine;
      String opponent = engine.engaged() ? engine.opponent() : null;
      boolean living = cause instanceof LivingEntity && cause != mc.player;
      String causeId = living ? cause.getUUID().toString() : null;
      boolean direct = living && packet.sourceDirectId() == cause.getId();
      // Before an engagement the first living cause becomes the opponent.
      boolean isOpponent =
          living
              && (opponent == null
                  || causeId.equals(opponent)
                  || (opponent.startsWith("announced:")
                      && Objects.equals(label(causeId), opponent.substring(10)))
                  // A configured match that named no opponent binds the first player to hit you.
                  || ("announced:?".equals(opponent) && cause instanceof Player));
      Attribution attribution =
          !living
              ? Attribution.UNATTRIBUTED
              : !isOpponent
                  ? Attribution.OTHER_ENTITY
                  : direct ? Attribution.OPPONENT_DIRECT : Attribution.OPPONENT_INDIRECT;
      if (!engine.engaged() || isOpponent) trackedTarget = cause;
      var p = mc.player;
      boolean valid = !p.isInWater() && !p.onClimbable() && !p.isPassenger();
      emit(
          Kind.DAMAGE_IN,
          causeId,
          "local",
          Confidence.CONFIRMED,
          null,
          "server damage event; amount and knockback cancellation unavailable",
          Context.incoming(
              attribution,
              packet.sourceType().unwrapKey().map(k -> k.identifier().toString()).orElse(null),
              living ? direct : null,
              p.onGround(),
              p.isSprinting(),
              valid));
    } else if (cause == mc.player
        && packet.sourceDirectId() == mc.player.getId()
        && (packet.sourceType().is(DamageTypes.PLAYER_ATTACK)
            || packet.sourceType().is(DamageTypes.MACE_SMASH)))
      emit(
          Kind.HURT,
          "local",
          target.getUUID().toString(),
          Confidence.CONFIRMED,
          null,
          "local-melee-source");
  }

  /**
   * Shield block or disable sounds within 1.5 blocks of the local player or the opponent. Only two
   * sound identities are compared; every other sound returns immediately.
   */
  public static void sound(ClientboundSoundPacket packet) {
    if (!PhenomenaClient.capturing()) return;
    var mc = Minecraft.getInstance();
    var engine = PhenomenaClient.engine;
    if (mc.player == null || engine == null || !engine.engaged()) return;
    var sound = packet.getSound();
    boolean block = sound.is(SoundEvents.SHIELD_BLOCK);
    boolean disable = !block && sound.is(SoundEvents.SHIELD_BREAK);
    if (!block && !disable) return;
    var at = new Vec3(packet.getX(), packet.getY(), packet.getZ());
    double local = mc.player.position().distanceTo(at);
    double opp =
        trackedTarget != null
                && Objects.equals(trackedTarget.getUUID().toString(), engine.opponent())
            ? trackedTarget.position().distanceTo(at)
            : Double.POSITIVE_INFINITY;
    double nearest = Math.min(local, opp);
    // The sound plays at the blocker's position; anything farther is someone else's shield.
    if (nearest > 1.5) return;
    emit(
        Kind.SHIELD,
        null,
        null,
        Confidence.OBSERVED,
        null,
        (block ? "shield block sound" : "shield disable sound") + "; nearest participant",
        Context.shield(block ? "BLOCK" : "DISABLE", opp < local ? "opponent" : "local", nearest));
  }

  /** The server's critical-hit animation on the opponent during an engagement. */
  public static void animate(ClientboundAnimatePacket packet) {
    if (!PhenomenaClient.capturing()) return;
    var mc = Minecraft.getInstance();
    var engine = PhenomenaClient.engine;
    if (mc.level == null
        || engine == null
        || !engine.engaged()
        || packet.getAction() != ClientboundAnimatePacket.CRITICAL_HIT) return;
    var entity = mc.level.getEntity(packet.getId());
    if (entity == null || !entity.getUUID().toString().equals(engine.opponent())) return;
    emit(
        Kind.CRIT,
        null,
        engine.opponent(),
        Confidence.CONFIRMED,
        null,
        "server critical-hit animation");
  }

  /** Death-screen packet the server sends to the dying local player. */
  public static void combatKill(ClientboundPlayerCombatKillPacket packet) {
    if (!PhenomenaClient.capturing()) return;
    var mc = Minecraft.getInstance();
    if (mc.player == null || packet.playerId() != mc.player.getId() || localDeathReported) return;
    localDeathReported = true;
    emit(Kind.DEATH, null, "local", Confidence.CONFIRMED, null, "server combat-kill packet");
  }

  public static void velocity(ClientboundSetEntityMotionPacket packet) {
    if (!PhenomenaClient.capturing()) return;
    var mc = Minecraft.getInstance();
    if (mc.player != null
        && packet.id() == mc.player.getId()
        && PhenomenaClient.engine.engaged()) {
      var v = packet.movement();
      emit(
          Kind.VELOCITY,
          "local",
          null,
          Confidence.OBSERVED,
          null,
          "server velocity update; cause unverified",
          Context.velocity(v.x, v.y, v.z, mc.player.onGround()));
    }
  }

  private static String trackedUuid() {
    if (trackedTarget == null) return null;
    if (trackedTarget != cachedTrackedEntity) {
      cachedTrackedEntity = trackedTarget;
      cachedTrackedUuid = trackedTarget.getUUID().toString();
    }
    return cachedTrackedUuid;
  }

  public static void tick() {
    if (!PhenomenaClient.capturing()) return;
    var mc = Minecraft.getInstance();
    if (mc.player == null || mc.level == null) {
      // Level/player availability is not connection identity (respawn and arena loading can
      // temporarily clear both). Actual connection teardown is observed by Fabric below.
      connected = false;
      deadTarget = null;
      removedTarget = null;
      spectatorTarget = null;
      clearTrails();
      trackedTarget = null;
      lastLevel = null;
      lastPlayerHealth = -1f;
      PhenomenaClient.recording.tick(now(), clientTick);
      return;
    }
    if ((connected && lastLevel != mc.level) || (lastNonNullLevel != null && lastNonNullLevel != mc.level)) {
      emit(
          Kind.WORLD_CHANGE,
          "local",
          null,
          Confidence.OBSERVED,
          null,
          "world or dimension changed; connection retained");
      connected = false;
      trackedTarget = null;
      deadTarget = null;
      removedTarget = null;
      spectatorTarget = null;
      clearTrails();
    }
    PhenomenaClient.recording.context(
        host(mc), playerName(mc.player), currentWorld(), now(), clientTick);
    lastLevel = mc.level;
    lastNonNullLevel = mc.level;
    connected = true;
    if (PhenomenaClient.config.tracking || PhenomenaClient.recording.manual()) {
      var engine = PhenomenaClient.engine;
      float hp = mc.player.getHealth();
      if (engine.engaged() && lastPlayerHealth >= 0 && hp < lastPlayerHealth)
        engine.noteLocalHurt(now());
      lastPlayerHealth = hp;
      if (mc.player.isDeadOrDying() || hp <= 0) {
        if (!localDeathReported)
          emit(Kind.DEATH, null, "local", Confidence.OBSERVED, null, "local death");
        localDeathReported = true;
      } else localDeathReported = false;
      boolean spectator = mc.player.isSpectator();
      if (spectator && !localSpectatorReported && engine.engaged())
        emit(
            Kind.SPECTATOR,
            null,
            "local",
            Confidence.OBSERVED,
            null,
            "local player switched to spectator mode");
      localSpectatorReported = spectator;
      if (!engine.engaged()) clearTrails();
      if (engine.engaged()) {
        // Post-knockback movement for the experimental jump-reset effect.
        if (mc.player.tickCount % 2 == 0) {
          var motion = mc.player.getDeltaMovement();
          emit(
              Kind.MOTION,
              "local",
              null,
              Confidence.OBSERVED,
              null,
              "vx="
                  + motion.x
                  + ";vy="
                  + motion.y
                  + ";vz="
                  + motion.z
                  + ";ground="
                  + mc.player.onGround());
        }
        String opponent = engine.opponent();
        if (trackedTarget != null
            && trackedTarget.isRemoved()
            && Objects.equals(trackedUuid(), opponent)) {
          // An opponent back in view (a pearl out of range and back, a respawn) is a new entity.
          var back = mc.level.getPlayerByUUID(trackedTarget.getUUID());
          if (back != null) trackedTarget = back;
        }
        if (opponent != null
            && (trackedTarget == null || !opponent.equals(trackedUuid()))) {
          Player resolved = resolveOpponent(mc.level, opponent);
          if (resolved != null) trackedTarget = resolved;
        }
        boolean isOpponent =
            trackedTarget != null
                && opponent != null
                && opponent.equals(trackedUuid());
        // Your own teleport first: it explains an opponent removed in the same tick.
        teleports(mc.player, isOpponent && !trackedTarget.isRemoved() ? trackedTarget : null);
        if (isOpponent
            && trackedTarget != deadTarget
            && trackedTarget instanceof LivingEntity living
            && (living.isDeadOrDying() || living.getHealth() <= 0)) {
          deadTarget = trackedTarget;
          emit(
              Kind.DEATH,
              null,
              opponent,
              Confidence.OBSERVED,
              null,
              "opponent death; attribution unavailable");
        }
        if (isOpponent && trackedTarget.isRemoved() && trackedTarget != removedTarget) {
          removedTarget = trackedTarget;
          emit(
              Kind.REMOVED,
              null,
              opponent,
              Confidence.OBSERVED,
              null,
              "opponent entity removed from client world: " + trackedTarget.getRemovalReason());
        }
        if (isOpponent
            && trackedTarget != spectatorTarget
            && trackedTarget instanceof Player p
            && p.isSpectator()) {
          spectatorTarget = trackedTarget;
          emit(
              Kind.SPECTATOR,
              null,
              opponent,
              Confidence.OBSERVED,
              null,
              "opponent switched to spectator mode");
        }
      }
    }
    PhenomenaClient.recording.tick(now(), clientTick);
  }

  /** Emits a TELEPORT when the local player or the opponent jumps further than any movement can. */
  private static void teleports(Player player, Entity target) {
    double health = player.getHealth() / Math.max(1, player.getMaxHealth());
    if (player != trailPlayer) {
      // A new player object in the same world is a respawn: report it as your teleport, which the
      // engine needs to tell your reset from the opponent's.
      if (trailPlayer != null)
        emit(
            Kind.TELEPORT,
            null,
            "local",
            Confidence.OBSERVED,
            null,
            "local player respawned",
            Context.teleport("local", jumped(localTrail, player.position()), health));
      trailPlayer = player;
      java.util.Arrays.fill(localTrail, null);
    }
    if (target != trailTarget) {
      trailTarget = target;
      java.util.Arrays.fill(targetTrail, null);
    }
    double local = jumped(localTrail, player.position());
    if (local > TELEPORT_BLOCKS)
      emit(
          Kind.TELEPORT,
          null,
          "local",
          Confidence.OBSERVED,
          null,
          "local position jump",
          // Full health counts as a heal only if you were hurt before: a pearl after absorption
          // hearts took the hit is not a reset.
          Context.teleport("local", local, health >= 1 && localHealth >= 1 ? null : health));
    localHealth = health;
    if (target == null) return;
    double opponent = jumped(targetTrail, target.position());
    if (opponent > TELEPORT_BLOCKS)
      emit(
          Kind.TELEPORT,
          null,
          target.getUUID().toString(),
          Confidence.OBSERVED,
          null,
          "opponent position jump",
          Context.teleport("opponent", opponent, null));
  }

  /**
   * The furthest horizontal distance from a recent position to {@code now}, then records {@code
   * now}. A jump past the threshold clears the trail so one teleport is reported once.
   */
  private static double jumped(Vec3[] trail, Vec3 now) {
    double furthest = 0;
    for (var p : trail)
      if (p != null) furthest = Math.max(furthest, Math.hypot(now.x - p.x, now.z - p.z));
    if (furthest > TELEPORT_BLOCKS) java.util.Arrays.fill(trail, null);
    System.arraycopy(trail, 0, trail, 1, trail.length - 1);
    trail[0] = now;
    return furthest;
  }

  private static void clearTrails() {
    trailPlayer = null;
    trailTarget = null;
    java.util.Arrays.fill(localTrail, null);
    java.util.Arrays.fill(targetTrail, null);
  }

  private static Player resolveOpponent(
      net.minecraft.client.multiplayer.ClientLevel level, String opponent) {
    if (opponent.startsWith("announced:")) {
      String name = opponent.substring(10);
      if (name.isEmpty() || "?".equals(name)) return null;
      for (var p : level.players()) if (name.equals(p.getName().getString())) return p;
      return null;
    }
    try {
      return level.getPlayerByUUID(java.util.UUID.fromString(opponent));
    } catch (IllegalArgumentException ignored) {
      return null;
    }
  }

  /** Drops capture-only state at a feature transition, without inventing a disconnect. */
  public static void reset() {
    connected = false;
    lastLevel = null;
    lastNonNullLevel = null;
    trackedTarget = null;
    cachedTrackedEntity = null;
    cachedTrackedUuid = null;
    deadTarget = removedTarget = spectatorTarget = null;
    localSpectatorReported = false;
    lastPlayerHealth = -1f;
    clearTrails();
    cachedWeaponItem = null;
    cachedWeaponSlot = -1;
    cachedWeaponKey = null;
    cachedWorldLevel = null;
    cachedWorldKey = null;
    cachedPlayer = null;
    cachedPlayerName = null;
    jumpHeld = jumpConsumed = localDeathReported = false;
    LABELS.clear();
    PLAYERS.clear();
  }

  public static void disconnected() {
    if (!PhenomenaClient.capturing()) return;
    // Closing a replay tears down its synthetic connection after the viewer releases the session.
    if (!connected && !PhenomenaClient.recording.manual() && !PhenomenaClient.engine.engaged()) return;
    emit(Kind.DISCONNECT, "local", null, Confidence.OBSERVED, null, "play connection closed");
    connected = false;
    lastLevel = null;
    lastNonNullLevel = null;
    trackedTarget = null;
    cachedTrackedEntity = null;
    cachedTrackedUuid = null;
  }
}
