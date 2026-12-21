package com.neoalive.tacz_sewv.entity.ai.support;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import javax.annotation.Nullable;

import com.atsuishio.superbwarfare.data.vehicle.VehicleMountDefinition;
import com.atsuishio.superbwarfare.data.vehicle.subdata.EngineType;
import com.atsuishio.superbwarfare.entity.vehicle.base.VehicleEntity;
import com.atsuishio.superbwarfare.init.ModDamageTypes;
import com.atsuishio.superbwarfare.init.ModItems;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.registries.ForgeRegistries;
import net.nekoyuni.SimpleEnemyMod.entity.unit.AbstractUnit;

import com.neoalive.tacz_sewv.config.SewvConfig;
import com.neoalive.tacz_sewv.entity.ai.core.VehicleTargeting;

/**
 * Deployment, ownership and targeting plumbing for RU/US engineer kamikaze drones.
 * Flight/lock logic lives in {@link com.neoalive.tacz_sewv.entity.ai.goal.DroneOperatorGoal}.
 */
public final class DroneSupport {

    private static final ResourceLocation DRONE_ID = new ResourceLocation("superbwarfare", "drone");
    private static final ResourceLocation MORTAR_SHELL_ID = new ResourceLocation("superbwarfare", "mortar_shell");
    private static final String PAYLOAD_SLOT = "payload";
    /** Fast, reload-local lookup; persistent owner NBT + engineer claim UUID are sources of truth. */
    private static final Map<UUID, List<Integer>> OWNED_DRONE_IDS = new HashMap<>();

    private DroneSupport() {}

    /**
     * The engineer flying this drone, or null if nobody is. Search radius matches
     * {@link SewvConfig#DRONE_BROADCAST_RADIUS} (map markers / soft cache).
     */
    @Nullable
    public static AbstractUnit crewOf(VehicleEntity drone) {
        UUID ownerId = readOwner(drone);
        if (ownerId == null) return null;
        double radius = SewvConfig.DRONE_BROADCAST_RADIUS.get();
        for (AbstractUnit unit : drone.level().getEntitiesOfClass(
                AbstractUnit.class, drone.getBoundingBox().inflate(radius))) {
            if (unit.isAlive() && ownerId.equals(unit.getUUID())) return unit;
        }
        return null;
    }

    /**
     * Live owned drones for {@code owner}. Prefers the engineer's stored drone UUID (level-wide),
     * then the soft network-id cache, then a nearby AABB scan. If a claim UUID exists but the
     * entity is unloaded, returns empty <em>without</em> clearing the claim — caller must not spawn.
     */
    public static List<VehicleEntity> findOwnedDrones(ServerLevel level, AbstractUnit owner) {
        UUID ownerId = owner.getUUID();
        UUID claimed = DroneControl.readDroneClaim(owner);
        if (claimed != null) {
            Entity entity = level.getEntity(claimed);
            if (entity instanceof VehicleEntity drone && DroneControl.isDrone(drone) && drone.isAlive() && ownerId.equals(readOwner(drone))) {
                rememberNetworkId(ownerId, drone);
                return List.of(drone);
            }
            // Live entity under the claim UUID but wrong type / dead — drop stale claim and fall through.
            if (entity != null && (!(DroneControl.isDrone(entity)) || !entity.isAlive())) {
                DroneControl.clearDroneClaim(owner);
            }
            // entity == null: unloaded OR already removed. Fall through to soft cache / AABB; if
            // nothing resolves, keep the claim so hasUnloadedClaim still blocks a second spawn.
        }

        List<Integer> ids = OWNED_DRONE_IDS.computeIfAbsent(ownerId, ignored -> new ArrayList<>());
        List<VehicleEntity> resolved = new ArrayList<>(ids.size());
        boolean mismatch = ids.isEmpty();
        for (int id : ids) {
            Entity entity = level.getEntity(id);
            if (entity instanceof VehicleEntity drone && DroneControl.isDrone(drone) && drone.isAlive() && ownerId.equals(readOwner(drone))) {
                resolved.add(drone);
            } else {
                mismatch = true;
            }
        }
        if (!mismatch && !resolved.isEmpty()) {
            if (resolved.size() == 1) {
                DroneControl.rememberDrone(owner, resolved.get(0));
            }
            return resolved;
        }

        double radius = Math.max(SewvConfig.DRONE_BROADCAST_RADIUS.get(), SewvConfig.DRONE_LEASH_RADIUS.get());
        AABB box = AABB.ofSize(owner.position(), radius * 2, radius * 2, radius * 2);
        List<VehicleEntity> scanned = level.getEntitiesOfClass(VehicleEntity.class, box,
                d -> d.isAlive() && ownerId.equals(readOwner(d)));
        ids.clear();
        for (VehicleEntity drone : scanned) {
            ids.add(drone.getId());
        }
        if (ids.isEmpty()) {
            OWNED_DRONE_IDS.remove(ownerId);
        }
        if (scanned.size() == 1) {
            DroneControl.rememberDrone(owner, scanned.get(0));
        }
        return scanned;
    }

    /** True when the engineer still claims a drone UUID that is simply not in the loaded world. */
    public static boolean hasUnloadedClaim(ServerLevel level, AbstractUnit owner) {
        UUID claimed = DroneControl.readDroneClaim(owner);
        if (claimed == null) return false;
        Entity entity = level.getEntity(claimed);
        return entity == null;
    }

    /** Spawns one mortar_shell-armed, AI-flown drone above {@code owner} (not overlapping them). */
    public static VehicleEntity spawnDrone(ServerLevel level, AbstractUnit owner) {
        EntityType<?> type = ForgeRegistries.ENTITY_TYPES.getValue(DRONE_ID);
        if (type == null) return null;
        Entity entity = type.create(level);
        if (!(entity instanceof VehicleEntity drone && DroneControl.isDrone(drone))) return null;

        // Y+1 spawned inside the engineer and the warhead killed both.
        double alt = Math.max(8.0, SewvConfig.DRONE_SCAN_ALTITUDE.get());
        drone.setPos(owner.getX(), owner.getY() + alt, owner.getZ());
        drone.setYRot(owner.getYRot());
        drone.getPersistentData().putUUID(DroneControl.OWNER_TAG, owner.getUUID());
        // Ignore entity crashes briefly while it clears the spawn column.
        drone.getPersistentData().putLong(DroneControl.SPAWN_GRACE_UNTIL,
                level.getGameTime() + DroneControl.SPAWN_GRACE_TICKS);
        armMortarShell(drone);
        level.addFreshEntity(drone);
        rememberNetworkId(owner.getUUID(), drone);
        DroneControl.rememberDrone(owner, drone);
        return drone;
    }

    /** Hangs one mortar shell on the payload mount, as a player would by hand. */
    public static void armMortarShell(VehicleEntity drone) {
        drone.getMounts().install(PAYLOAD_SLOT, new ItemStack(ModItems.MORTAR_SHELL.get()), false, 1);
    }

    private static void rememberNetworkId(UUID ownerId, VehicleEntity drone) {
        List<Integer> ids = OWNED_DRONE_IDS.computeIfAbsent(ownerId, ignored -> new ArrayList<>());
        int netId = drone.getId();
        if (!ids.contains(netId)) ids.add(netId);
    }

    /** Drop the soft network-id cache for one engineer (leave / logout). */
    public static void forgetOwner(UUID ownerId) {
        OWNED_DRONE_IDS.remove(ownerId);
    }

    /** Server-stop eviction of every engineer soft cache row. */
    public static void clearOwnedCache() {
        OWNED_DRONE_IDS.clear();
    }

    /**
     * Engineer died: unlock without parking, crash-dive every owned hull, drop the claim so a
     * respawn/replacement is not blocked by a dead UUID treated as "unloaded".
     */
    public static void onOperatorKilled(AbstractUnit owner) {
        if (!DroneControl.isEngineer(owner)) return;
        if (!(owner.level() instanceof ServerLevel level)) return;

        List<VehicleEntity> owned = findOwnedDrones(level, owner);
        DroneControl.setLocked(owner, false);
        for (VehicleEntity drone : owned) {
            DroneControl.crashDive(drone);
        }
        DroneControl.clearDroneClaim(owner);
        forgetOwner(owner.getUUID());
    }

    /**
     * AI drone permanently removed (killed/discarded). Clears the engineer's claim when it still
     * points at this hull — {@link #findOwnedDrones} otherwise treats a missing UUID as unload
     * and blocks redeploy forever.
     */
    public static void onAiDroneRemoved(VehicleEntity drone, Entity.RemovalReason reason) {
        if (!DroneControl.isAiOwned(drone)) return;
        if (reason != Entity.RemovalReason.KILLED && reason != Entity.RemovalReason.DISCARDED) return;
        if (!(drone.level() instanceof ServerLevel level)) return;

        UUID ownerId = readOwner(drone);
        if (ownerId == null) return;
        forgetOwner(ownerId);

        Entity owner = level.getEntity(ownerId);
        if (!(owner instanceof AbstractUnit unit)) return;
        UUID claimed = DroneControl.readDroneClaim(unit);
        if (claimed != null && claimed.equals(drone.getUUID())) {
            DroneControl.clearDroneClaim(unit);
        }
        if (DroneControl.isLocked(unit) && findOwnedDrones(level, unit).isEmpty()) {
            DroneControl.setLocked(unit, false);
        }
    }

    @Nullable
    public static UUID readOwner(VehicleEntity drone) {
        CompoundTag tag = drone.getPersistentData();
        return tag.hasUUID(DroneControl.OWNER_TAG) ? tag.getUUID(DroneControl.OWNER_TAG) : null;
    }

    /**
     * Nearest hostile SEM unit for a kamikaze dive. {@link AbstractUnit}-only (RU/US/PMC) — no
     * monster LivingEntity fill. Prefers riders of real hulls over on-foot troops (armor doctrine).
     * Cheap enough for many drones: one class filter, sticky caller cadence, flat-ish AABB.
     */
    @Nullable
    public static LivingEntity findDiveTarget(VehicleEntity drone, AbstractUnit owner) {
        double radius = SewvConfig.DRONE_TARGET_RADIUS.get();
        double halfH = Math.max(SewvConfig.DRONE_SCAN_ALTITUDE.get() + 24.0, 48.0);
        int surface = drone.level().getHeight(Heightmap.Types.WORLD_SURFACE, drone.getBlockX(), drone.getBlockZ());
        double slack = Math.max(0.0, drone.getY() - surface);
        AABB bounds = new AABB(
                drone.getX() - radius, drone.getY() - halfH - slack, drone.getZ() - radius,
                drone.getX() + radius, drone.getY() + halfH, drone.getZ() + radius);

        LivingEntity bestArmor = null;
        LivingEntity bestSoft = null;
        double bestArmorDist = Double.MAX_VALUE;
        double bestSoftDist = Double.MAX_VALUE;

        for (AbstractUnit candidate : drone.level().getEntitiesOfClass(AbstractUnit.class, bounds,
                u -> isValidDiveTarget(owner, u))) {
            double d = candidate.distanceToSqr(drone);
            if (candidate.getVehicle() instanceof VehicleEntity hull
                    && hull.isAlive() && !hull.isWreck() && hasRealEngine(hull)) {
                if (d < bestArmorDist) {
                    bestArmorDist = d;
                    bestArmor = candidate;
                }
            } else if (!candidate.isPassenger()) {
                if (d < bestSoftDist) {
                    bestSoftDist = d;
                    bestSoft = candidate;
                }
            }
        }
        return bestArmor != null ? bestArmor : bestSoft;
    }

    /** Hostile SEM unit the drone may dive on (no monsters, no friendlies, not the operator). */
    public static boolean isValidDiveTarget(AbstractUnit owner, LivingEntity target) {
        if (target == null || !target.isAlive() || !target.isAttackable()) return false;
        if (!(target instanceof AbstractUnit)) return false;
        if (target == owner || target.getUUID().equals(owner.getUUID())) return false;
        return !VehicleTargeting.isNonHostile(owner, target);
    }

    /**
     * AI kamikaze warhead. SBW only detonates a payload for a player at the controls, so the
     * mount definition's own damage and radius are applied here and the shell is spent.
     */
    public static void detonateWarhead(VehicleEntity drone, @Nullable Entity hit) {
        if (!(drone.level() instanceof ServerLevel level)) return;
        VehicleMountDefinition definition = drone.getMounts().getDefinition(MORTAR_SHELL_ID);
        drone.getMounts().setInstalled(PAYLOAD_SLOT, null);
        if (definition == null) return;
        VehicleMountDefinition.Action action = definition.getAction();

        Entity attacker = crewOf(drone);
        if (attacker == null) {
            UUID ownerId = readOwner(drone);
            if (ownerId != null) attacker = level.getEntity(ownerId);
        }
        if (attacker == null) attacker = drone;

        Float direct = action.getDamage();
        if (hit != null && direct != null && direct > 0.0f) {
            hit.hurt(ModDamageTypes.causeProjectileHitDamage(level.registryAccess(), drone, attacker), direct);
        }
        Float damage = action.getExplosionDamage();
        Float radius = action.getExplosionRadius();
        if (damage == null || radius == null || damage <= 0.0f || radius <= 0.0f) return;
        drone.createCustomExplosion()
                .source(drone)
                .attacker(attacker)
                .damage(damage)
                .radius(radius)
                .explode();
    }

    /** Drones and bare placeholders are not worth a warhead. */
    private static boolean hasRealEngine(VehicleEntity hull) {
        try {
            return !hull.isDroneEngine() && hull.computed().getEngineType() != EngineType.EMPTY;
        } catch (Exception ignored) {
            return false;
        }
    }

    /**
     * True when at least one passenger fails {@link VehicleTargeting#isNonHostile}.
     * Empty / same-faction-only hulls are skipped.
     */
    public static boolean hasHostilePassenger(AbstractUnit owner, VehicleEntity hull) {
        for (Entity passenger : hull.getPassengers()) {
            if (passenger instanceof LivingEntity living
                    && living.isAlive()
                    && !VehicleTargeting.isNonHostile(owner, living)) {
                return true;
            }
        }
        return false;
    }

    /**
     * Hands {@code target} to same-faction units with no target of their own. Kept for
     * {@link com.neoalive.tacz_sewv.entity.ai.goal.DriveVehicleGoal} delegate; kamikaze AI no longer broadcasts.
     */
    public static void broadcastTarget(ServerLevel level, AbstractUnit owner, LivingEntity target, Vec3 from, double radius) {
        AABB box = AABB.ofSize(from, radius * 2, radius * 2, radius * 2);
        double radiusSq = radius * radius;
        for (AbstractUnit candidate : level.getEntitiesOfClass(AbstractUnit.class, box, u ->
                u.isAlive() && u != owner && u.getTarget() == null
                        && VehicleTargeting.isSameFaction(owner, u)
                        && VehicleTargeting.mayAssignTarget(u, target)
                        && u.position().distanceToSqr(from) <= radiusSq)) {
            candidate.setTarget(target);
            com.neoalive.tacz_sewv.entity.ai.targeting.AssignedTargets.stamp(candidate);
        }
    }
}
