package com.neoalive.tacz_sewv.spawn;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;

import javax.annotation.Nullable;

import com.atsuishio.superbwarfare.data.gun.AmmoConsumer;
import com.atsuishio.superbwarfare.data.gun.GunData;
import com.atsuishio.superbwarfare.data.gun.GunProp;
import com.atsuishio.superbwarfare.data.vehicle.subdata.EngineType;
import com.atsuishio.superbwarfare.data.vehicle.subdata.SeatInfo;
import com.atsuishio.superbwarfare.entity.vehicle.base.VehicleEntity;
import com.atsuishio.superbwarfare.init.ModItems;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.tags.FluidTags;
import net.minecraft.util.RandomSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.MobSpawnType;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.registries.ForgeRegistries;
import net.nekoyuni.SimpleEnemyMod.entity.ai.roles.utils.UnitRole;
import net.nekoyuni.SimpleEnemyMod.entity.unit.AbstractUnit;
import net.nekoyuni.SimpleEnemyMod.entity.unit.PmcUnitEntity;
import net.nekoyuni.SimpleEnemyMod.entity.unit.RUunitEntity;
import net.nekoyuni.SimpleEnemyMod.entity.unit.USunitEntity;
import net.nekoyuni.SimpleEnemyMod.registry.ModEntities;

import com.neoalive.tacz_sewv.bridge.IHelicopterPilot;
import com.neoalive.tacz_sewv.compat.AshAmmoCompat;
import com.neoalive.tacz_sewv.compat.McspAmmoCompat;
import com.neoalive.tacz_sewv.compat.NpcVehicleOverrides;
import com.neoalive.tacz_sewv.compat.VehicleAmmoStorage;
import com.neoalive.tacz_sewv.compat.VvpAmmoCompat;
import com.neoalive.tacz_sewv.compat.fcp.FcpCompat;
import com.neoalive.tacz_sewv.compat.lv.LvCompat;
import com.neoalive.tacz_sewv.config.EasyMode;
import com.neoalive.tacz_sewv.config.SewvConfig;
import com.neoalive.tacz_sewv.entity.ai.formation.DrivableGround;
import com.neoalive.tacz_sewv.init.ModGameRules;
import com.neoalive.tacz_sewv.procedural.reserve.Reserves;
import com.neoalive.tacz_sewv.skin.VehicleSkinSupport;
import com.neoalive.tacz_sewv.util.LoadedTerrain;
import com.neoalive.tacz_sewv.util.VehicleClassify;
import com.neoalive.tacz_sewv.util.VehicleEngineLoot;
import com.neoalive.tacz_sewv.util.VehicleIndex;
import com.neoalive.tacz_sewv.util.VehicleTags;
import com.neoalive.tacz_sewv.util.WorldVehiclePools;
import com.neoalive.tacz_sewv.zone.SpawnZones;

public final class TankSpawner {

    private TankSpawner() {}

    /** Which faction crews the vehicle; each has its own world-overridable vehicle pool. */
    public enum TankFaction {
        RU, US, PMC;

        /** Fixed AT / grenade emplacements (SBW TOW, VVP Kornet / AGS-30, …). */
        public List<? extends String> towPool(ServerLevel level) {
            return WorldVehiclePools.get(level).effectiveList(this, WorldVehiclePools.Category.TOW);
        }

        /** Indirect-fire emplacements (tube mortar, …). */
        public List<? extends String> mortarPool(ServerLevel level) {
            return WorldVehiclePools.get(level).effectiveList(this, WorldVehiclePools.Category.MORTAR);
        }

        /** Ground armour / IFV pool for this world (COMMON config is the seed only). */
        public List<? extends String> groundPool(ServerLevel level) {
            return WorldVehiclePools.get(level).effectiveList(this, WorldVehiclePools.Category.GROUND);
        }

        /** The faction's surface (boat) pool — a dedicated list, not appended to {@link #groundPool},
         * since a boat needs a water spawn position a ground pool pick never does. */
        public List<? extends String> surfacePool(ServerLevel level) {
            return WorldVehiclePools.get(level).effectiveList(this, WorldVehiclePools.Category.SURFACE);
        }

        /** The faction's plane pool — dedicated like ships; RU/US spawn airborne, PMC on the ground. */
        public List<? extends String> planePool(ServerLevel level) {
            return WorldVehiclePools.get(level).effectiveList(this, WorldVehiclePools.Category.PLANE);
        }

        /** Rotary-wing pool — land spawn + takeoff, separate from {@link #groundPool}. */
        public List<? extends String> rotorPool(ServerLevel level) {
            return WorldVehiclePools.get(level).effectiveList(this, WorldVehiclePools.Category.ROTOR);
        }

        public List<? extends String> pool(ServerLevel level, WorldVehiclePools.Category category) {
            return WorldVehiclePools.get(level).effectiveList(this, category);
        }
    }

    /**
     * Spawns a faction vehicle picked at random from the faction's configured pool.
     * Equivalent to {@link #spawnGroundWithCrew(ServerLevel, BlockPos, TankFaction, UUID, String)}
     * with no specific vehicle requested.
     */
    @Nullable
    public static VehicleEntity spawnGroundWithCrew(ServerLevel level, BlockPos pos, TankFaction faction, @Nullable UUID ownerId) {
        return spawnGroundWithCrew(level, pos, faction, ownerId, null);
    }

    // Resolved once per unique pool entry and cached for the server's lifetime. Pool lists can
    // change via WorldVehiclePools mid-session, but entity-type identity for a given id does not.
    private static final Map<ResourceLocation, Boolean> VEHICLE_TYPE_CACHE = new HashMap<>();

    private static boolean isVehicleEntityType(ServerLevel level, ResourceLocation rl, EntityType<?> type) {
        return VEHICLE_TYPE_CACHE.computeIfAbsent(rl, k -> type.create(level) instanceof VehicleEntity);
    }

    /** True when the faction's ground pool holds at least one hull a crew can be spawned in. */
    public static boolean hasSpawnableGround(ServerLevel level, TankFaction faction) {
        return hasSpawnable(level, faction, WorldVehiclePools.Category.GROUND);
    }

    /** The same, for the faction's separate surface pool — see {@link #spawnSurfaceWithCrew}. */
    public static boolean hasSpawnableSurface(ServerLevel level, TankFaction faction) {
        return hasSpawnable(level, faction, WorldVehiclePools.Category.SURFACE);
    }

    /** The same, for the faction's separate plane pool — see {@link #spawnPlaneWithCrew}. */
    public static boolean hasSpawnablePlane(ServerLevel level, TankFaction faction) {
        return hasSpawnable(level, faction, WorldVehiclePools.Category.PLANE);
    }

    /** The same, for the faction's rotor pool — see {@link #spawnRotorWithCrew}. */
    public static boolean hasSpawnableRotor(ServerLevel level, TankFaction faction) {
        return hasSpawnable(level, faction, WorldVehiclePools.Category.ROTOR);
    }

    /**
     * Events may bring a ground vehicle for {@code faction}: {@code groundInEvents} is on and the
     * ground pool holds something spawnable. Every event that fields armour asks this, so the one
     * switch really does turn ground vehicles off everywhere.
     */
    public static boolean groundEventsAllowed(ServerLevel level, TankFaction faction) {
        return com.neoalive.tacz_sewv.config.SewvConfig.GROUND_IN_EVENTS.get() && hasSpawnableGround(level, faction);
    }

    /** The same for helicopters: {@code rotorInEvents} and a spawnable rotor pool. */
    public static boolean rotorEventsAllowed(ServerLevel level, TankFaction faction) {
        return com.neoalive.tacz_sewv.config.SewvConfig.ROTOR_IN_EVENTS.get() && hasSpawnableRotor(level, faction);
    }

    /** Spawns enabled for the faction and its {@code category} pool holds a crewable SBW or LV entry. */
    public static boolean hasSpawnable(ServerLevel level, TankFaction faction, WorldVehiclePools.Category category) {
        if (!spawnsEnabled(level, faction)) return false;
        List<? extends String> pool = faction.pool(level, category);
        return hasSpawnable(level, pool) || hasSpawnableLv(pool, category);
    }

    /**
     * As {@link #hasSpawnable}, restricted to pool entries that carry {@code role}. Events whose
     * picture depends on the role use this and then spawn with the same role, so a missing tag
     * declines the roll instead of falling back to the whole pool.
     */
    public static boolean hasSpawnableRole(ServerLevel level, TankFaction faction,
                                           WorldVehiclePools.Category category, VehicleTags.Tag role) {
        if (!spawnsEnabled(level, faction)) return false;
        List<String> pool = withRole(level, faction.pool(level, category), role);
        return hasSpawnable(level, pool) || hasSpawnableLv(pool, category);
    }

    /** A Limitless Vehicles entry of the right class — only GROUND / SURFACE / ROTOR may hold them. */
    private static boolean hasSpawnableLv(List<? extends String> pool, WorldVehiclePools.Category category) {
        if (!LvCompat.aiEnabled()) return false;
        for (String id : pool) {
            if (LvCompat.isCrewableId(id, category)) return true;
        }
        return false;
    }

    /** Per-world spawn gate ({@code /gamerule sewvRuSpawns} / {@code sewvUsSpawns}). PMC is always on here. */
    public static boolean spawnsEnabled(ServerLevel level, TankFaction faction) {
        return switch (faction) {
            case RU -> level.getGameRules().getBoolean(ModGameRules.RU_SPAWNS);
            case US -> level.getGameRules().getBoolean(ModGameRules.US_SPAWNS);
            case PMC -> true;
        };
    }

    /** {@link #spawnsEnabled} that records a gamerule refusal for the command / forced-event message. */
    private static boolean acceptsFaction(ServerLevel level, TankFaction faction) {
        if (spawnsEnabled(level, faction)) return true;
        SpawnDeny.set(SpawnDeny.Why.GAMERULE, faction.name());
        return false;
    }

    @Nullable
    private static VehicleEntity refuseType(@Nullable String vehicleId) {
        if (vehicleId != null && NpcVehicleOverrides.refusesNpcRiders(vehicleId)) {
            SpawnDeny.set(SpawnDeny.Why.PLAYER_ONLY, vehicleId);
        } else if (SpawnDeny.unset()) {
            SpawnDeny.set(SpawnDeny.Why.POOL);
        }
        return null;
    }

    private static boolean hasSpawnable(ServerLevel level, List<? extends String> pool) {
        for (String id : pool) {
            ResourceLocation rl = ResourceLocation.tryParse(id);
            if (rl == null || !ForgeRegistries.ENTITY_TYPES.containsKey(rl)) continue;
            if (NpcVehicleOverrides.refusesNpcRiders(id)) continue; // a crew could never mount it
            if (LvCompat.isLvVehicleId(id)) continue; // not an SBW hull, even where it is an entity type
            EntityType<?> type = ForgeRegistries.ENTITY_TYPES.getValue(rl);
            if (type != null && isVehicleEntityType(level, rl, type)) return true;
        }
        return false;
    }

    /**
     * Spawns a faction vehicle with a full crew of the matching faction: one unit per
     * seat the vehicle exposes, mounted in seat order (seat 0 becomes the driver).
     * When {@code vehicleId} is non-null it must be one of the faction's configured
     * pool entries and that exact vehicle is used; when null, one is picked at random
     * from the pool. For PMC, {@code ownerId} (when non-null) makes the crew
     * commandable by that player. Returns the spawned vehicle, or null if it couldn't
     * be spawned (no space, the requested id isn't a valid pooled SW vehicle, the pool
     * is empty, or SW isn't loaded).
     */
    @Nullable
    public static VehicleEntity spawnGroundWithCrew(ServerLevel level, BlockPos requestedPos, TankFaction faction,
                                                    @Nullable UUID ownerId, @Nullable String vehicleId) {
        return spawnCrewedVehicle(level, requestedPos, faction, ownerId, vehicleId, faction.groundPool(level),
                false, true);
    }

    /**
     * Same contract as {@link #spawnGroundWithCrew(ServerLevel, BlockPos, TankFaction, UUID, String)},
     * for the faction's surface pool instead — the only real difference is spawn positioning: a boat
     * is placed via {@link #findClearWaterSpawn} rather than {@link #findClearSpawn}, since it
     * must float rather than stand. Crew mounting, ammo/energy stocking and the (no-op for boats)
     * helicopter takeoff order are all identical and shared with the ground path below.
     */
    @Nullable
    public static VehicleEntity spawnSurfaceWithCrew(ServerLevel level, BlockPos requestedPos, TankFaction faction,
                                                     @Nullable UUID ownerId, @Nullable String vehicleId) {
        return spawnCrewedVehicle(level, requestedPos, faction, ownerId, vehicleId, faction.surfacePool(level),
                true, true);
    }

    /**
     * Same contract as {@link #spawnGroundWithCrew} against the rotor pool. Land spawn; seat-0
     * takeoff is applied inside {@code spawnCrewedVehicle} when the hull is {@code HELICOPTER}.
     */
    @Nullable
    public static VehicleEntity spawnRotorWithCrew(ServerLevel level, BlockPos requestedPos, TankFaction faction,
                                                   @Nullable UUID ownerId) {
        return spawnRotorWithCrew(level, requestedPos, faction, ownerId, null);
    }

    @Nullable
    public static VehicleEntity spawnRotorWithCrew(ServerLevel level, BlockPos requestedPos, TankFaction faction,
                                                   @Nullable UUID ownerId, @Nullable String vehicleId) {
        return spawnCrewedVehicle(level, requestedPos, faction, ownerId, vehicleId, faction.rotorPool(level),
                false, true);
    }

    /**
     * A crewed hull from one of the faction's GROUND / SURFACE / ROTOR / PLANE pools, whichever mod the
     * entry belongs to — what the spawn events and {@code /sewv spawn} use. The pick is
     * a {@link ShuffleBag} over every entry that can actually be spawned ({@link SpawnBags}, one per
     * faction pool), so each entry is dealt once per cycle with no repeat across cycles. SBW hulls go
     * through the typed spawns above, Limitless Vehicles data ids through {@link LvCompat#spawnCrewed}
     * (only when that mod is loaded and its AI enabled). An explicit {@code vehicleId} skips the bag.
     *
     * <p>Returns {@code Entity}, not {@code VehicleEntity}, because an LV hull is not one. Callers
     * that need an SBW hull (a march objective, team bases, structure probes) use the typed spawns,
     * which skip LV entries. {@code vehicleId}, when given, must be in the pool.
     */
    @Nullable
    public static Entity spawnFromPool(ServerLevel level, BlockPos requestedPos, TankFaction faction,
                                       WorldVehiclePools.Category category, @Nullable UUID ownerId,
                                       @Nullable String vehicleId) {
        return spawnFromPool(level, requestedPos, faction, category, ownerId, vehicleId, null);
    }

    /**
     * As above, preferring pool entries that carry {@code role} ({@link VehicleIndex#rolesOf}, the world's
     * overrides included). A role nothing in the pool carries falls back to the whole pool: a preference, never
     * a reason not to spawn.
     */
    @Nullable
    public static Entity spawnFromPool(ServerLevel level, BlockPos requestedPos, TankFaction faction,
                                       WorldVehiclePools.Category category, @Nullable UUID ownerId,
                                       @Nullable String vehicleId, @Nullable VehicleTags.Tag role) {
        if (!acceptsFaction(level, faction)) return null;
        List<? extends String> pool = faction.pool(level, category);
        if (vehicleId != null && !pool.contains(vehicleId)) return null;
        VehicleTags.Tag dealt = null;
        String id = vehicleId;
        if (id == null && role != null) {
            id = pickSpawnable(level, withRole(level, pool, role), faction, category, role);
            if (id != null) dealt = role;
        }
        if (id == null) id = vehicleId != null ? vehicleId : pickSpawnable(level, pool, faction, category, null);
        if (id == null) {
            SpawnDeny.set(SpawnDeny.Why.POOL);
            return null;
        }
        Entity spawned = spawnPicked(level, requestedPos, faction, category, ownerId, id);
        if (spawned == null && vehicleId == null) SpawnBags.of(faction, category, dealt).putBack(id);
        return spawned;
    }

    /**
     * As {@link #spawnFromPool} with a role, but a pool with none of that role returns null
     * instead of falling back. For events whose picture is the role.
     */
    @Nullable
    public static Entity spawnFromPoolRole(ServerLevel level, BlockPos requestedPos, TankFaction faction,
                                           WorldVehiclePools.Category category, VehicleTags.Tag role) {
        if (!acceptsFaction(level, faction)) return null;
        List<? extends String> pool = faction.pool(level, category);
        String id = pickSpawnable(level, withRole(level, pool, role), faction, category, role);
        if (id == null) {
            SpawnDeny.set(SpawnDeny.Why.POOL);
            return null;
        }
        Entity spawned = spawnPicked(level, requestedPos, faction, category, null, id);
        if (spawned == null) SpawnBags.of(faction, category, role).putBack(id);
        return spawned;
    }

    public record PreparedSurface(Entity hull, String id, TankFaction faction) {}

    /** Deal a surface hull for exact placement after the event has validated its whole layout. */
    @Nullable
    public static PreparedSurface prepareSurface(ServerLevel level, BlockPos origin, TankFaction faction) {
        if (!acceptsFaction(level, faction)) return null;
        var category = WorldVehiclePools.Category.SURFACE;
        String id = pickSpawnable(level, faction.surfacePool(level), faction, category, null);
        if (id == null) return null;
        Entity hull = null;
        if (LvCompat.isLvVehicleId(id)) {
            hull = LvCompat.prepareSurface(level, origin, id);
        } else {
            EntityType<?> type = ForgeRegistries.ENTITY_TYPES.getValue(ResourceLocation.tryParse(id));
            if (type != null && type.create(level) instanceof VehicleEntity vehicle) {
                EngineType engine = NpcVehicleOverrides.applyEngineHint(id, vehicle.computed().getEngineType());
                if (engine == EngineType.SHIP) {
                    vehicle.setPos(Vec3.atBottomCenterOf(origin));
                    vehicle.updateOBB();
                    hull = vehicle;
                }
            }
        }
        if (hull == null) {
            SpawnBags.of(faction, category, null).putBack(id);
            return null;
        }
        return new PreparedSurface(hull, id, faction);
    }

    @Nullable
    public static Entity deploySurface(ServerLevel level, PreparedSurface prepared, BlockPos pos, float yaw) {
        Entity hull = prepared.hull();
        hull.moveTo(pos.getX() + 0.5, pos.getY(), pos.getZ() + 0.5, yaw, 0);
        if (hull instanceof VehicleEntity vehicle) {
            vehicle.setYRot(yaw);
            vehicle.updateOBB();
            vehicle.refreshBoundingBoxFromOBBs();
            return deployCrewedVehicle(level, vehicle, pos, prepared.faction(), null);
        }
        return LvCompat.deploySurface(level, hull, prepared.faction());
    }

    public static void returnSurface(PreparedSurface prepared) {
        SpawnBags.of(prepared.faction(), WorldVehiclePools.Category.SURFACE, null).putBack(prepared.id());
    }

    /** The entries of {@code pool} carrying {@code role}. */
    private static List<String> withRole(ServerLevel level, List<? extends String> pool, VehicleTags.Tag role) {
        List<String> out = new ArrayList<>();
        for (String id : pool) {
            if (VehicleTags.has(VehicleIndex.rolesOf(level, id), role)) out.add(id);
        }
        return out;
    }

    @Nullable
    private static Entity spawnPicked(ServerLevel level, BlockPos requestedPos, TankFaction faction,
                                      WorldVehiclePools.Category category, @Nullable UUID ownerId,
                                      String id) {
        if (LvCompat.isLvVehicleId(id)) {
            if (!LvCompat.aiEnabled()) {
                SpawnDeny.set(SpawnDeny.Why.POOL);
                return null;
            }
            Entity spawned = LvCompat.spawnCrewed(level, requestedPos, faction, ownerId, id, category);
            if (spawned == null && SpawnDeny.unset()) SpawnDeny.set(SpawnDeny.Why.POOL);
            return spawned;
        }
        return switch (category) {
            case GROUND -> spawnGroundWithCrew(level, requestedPos, faction, ownerId, id);
            case SURFACE -> spawnSurfaceWithCrew(level, requestedPos, faction, ownerId, id);
            case ROTOR -> spawnRotorWithCrew(level, requestedPos, faction, ownerId, id);
            case PLANE -> spawnPlaneWithCrew(level, requestedPos, faction, ownerId, id);
            default -> {
                SpawnDeny.set(SpawnDeny.Why.POOL);
                yield null;
            }
        };
    }

    /** The faction pool's shuffle bag, dealt over the entries of {@code pool} that could be spawned now, SBW or LV. */
    @Nullable
    private static String pickSpawnable(ServerLevel level, List<? extends String> pool, TankFaction faction,
                                        WorldVehiclePools.Category category, @Nullable VehicleTags.Tag role) {
        List<String> ok = new ArrayList<>(pool.size());
        boolean lv = LvCompat.aiEnabled();
        for (String id : pool) {
            if (NpcVehicleOverrides.refusesNpcRiders(id)) continue;
            if (LvCompat.isLvVehicleId(id)) {
                if (lv && LvCompat.isCrewableId(id, category)) ok.add(id);
                continue;
            }
            ResourceLocation rl = ResourceLocation.tryParse(id);
            if (rl == null || !ForgeRegistries.ENTITY_TYPES.containsKey(rl)) continue;
            EntityType<?> type = ForgeRegistries.ENTITY_TYPES.getValue(rl);
            if (type != null && isVehicleEntityType(level, rl, type)) ok.add(id);
        }
        return SpawnBags.of(faction, category, role).next(ok, level.random::nextInt);
    }

    /**
     * Blocks above the surface a RU/US plane is placed at spawn. Matches DrivePlaneGoal's default
     * cruise band ({@code DEFAULT_CRUISE_ALTITUDE * 3} clamped into 90–180) so the first loiter tick
     * does not climb or dive hard to correct altitude.
     */
    private static final double PLANE_AIR_SPAWN_ALT = 105.0;

    /** Floor on the airborne spawn speed (blocks/tick), only reached if the hull's data is unreadable. */
    private static final double PLANE_AIR_SPAWN_SPEED = 0.55;

    /** SBW's level-flight throttle ceiling: aircraftEngine caps power at 1 unless sprinting. */
    private static final float PLANE_CRUISE_POWER = 1.0F;

    /**
     * The speed SBW's {@code aircraftEngine} settles at in level flight at {@link #PLANE_CRUISE_POWER},
     * for this hull's own SpeedRate/Resistance. Iterates SBW's per-tick airborne recurrence (view-axis
     * nudge x1.04, drag {@code 0.96 - 0.0017 * res * v²}, thrust {@code 0.047 * power * speedRate}),
     * so a slow, draggy airframe (Ju-87, KV-16) gets its real cruise and not a jet's. Lift scales
     * with speed, so this is what keeps every airframe up from the first tick.
     */
    static double cruiseSpeed(double speedRate, double resistance) {
        double v = PLANE_AIR_SPAWN_SPEED;
        for (int i = 0; i < 600; i++) {
            double f = Math.max(0.01, Math.min(0.99, 0.96 - 0.0017 * resistance * v * v));
            v = 1.04 * f * v + 0.047 * PLANE_CRUISE_POWER * speedRate;
        }
        return Math.max(PLANE_AIR_SPAWN_SPEED, v);
    }

    private static double cruiseSpeed(VehicleEntity plane) {
        try {
            var info = plane.computed().getEngineInfo();
            double rate = info != null && info.has("SpeedRate") ? info.get("SpeedRate").getAsDouble() : 1.0;
            double res = info != null && info.has("Resistance") ? info.get("Resistance").getAsDouble() : 1.0;
            return cruiseSpeed(rate, res);
        } catch (Exception e) {
            return PLANE_AIR_SPAWN_SPEED;
        }
    }

    /**
     * Same contract as {@link #spawnGroundWithCrew} for the faction's plane pool. RU/US planes spawn
     * already airborne (gear up, modest forward speed, flight command NONE → DrivePlaneGoal loiters):
     * they cannot be player-ordered to take off, and SBW needs airspeed to stay up. PMC planes spawn
     * on the ground with TAKEOFF like helicopters — the player can order flight themselves.
     */
    @Nullable
    public static VehicleEntity spawnPlaneWithCrew(ServerLevel level, BlockPos requestedPos, TankFaction faction,
                                                   @Nullable UUID ownerId) {
        return spawnPlaneWithCrew(level, requestedPos, faction, ownerId, null);
    }

    @Nullable
    public static VehicleEntity spawnPlaneWithCrew(ServerLevel level, BlockPos requestedPos, TankFaction faction,
                                                   @Nullable UUID ownerId, @Nullable String vehicleId) {
        if (!acceptsFaction(level, faction)) return null;
        return spawnPlane(level, requestedPos, faction, ownerId, vehicleId, faction.planePool(level),
                faction != TankFaction.PMC, null);
    }

    /**
     * Plane from an explicit pool (a team_base's), always airborne whatever the faction, flying
     * along {@code yaw}. Invasion uses it: a match has no runway to take off from, and a PMC plane
     * left on the ground with a takeoff order would spend the opening of the fight taxiing.
     */
    @Nullable
    public static VehicleEntity spawnAirbornePlaneFromPool(ServerLevel level, BlockPos requestedPos,
                                                         TankFaction faction, @Nullable UUID ownerId,
                                                         @Nullable String vehicleId,
                                                         List<? extends String> pool, float yaw) {
        return spawnPlane(level, requestedPos, faction, ownerId, vehicleId, pool, true, yaw);
    }

    /**
     * Level flight at spawn, as if the hull had been flying all along: pitch zero, gear up, engine
     * running at cruise power and the hull's own cruise airspeed along {@code yaw}. A fresh hull has
     * power 0 and no airspeed, and SBW's lift is proportional to speed, so anything less sinks
     * before the throttle can spool (it takes ~100+ ticks). Call before the hull is added to the
     * level — once a player is aboard, the client owns the hull's motion.
     */
    public static void placeAirborne(VehicleEntity plane, float yaw) {
        // A fresh entity's pitch can be anything; lofted or inverted ruins the lift nudge.
        plane.setYRot(yaw);
        plane.setXRot(0.0F);
        plane.setGearUp(true);
        // Fully retracted, or the flight model seeds its gear state from 0 (down) and lowers it.
        plane.setSynchedGearRot(1.0F);
        plane.setPower(PLANE_CRUISE_POWER);
        plane.setEngineStart(true);
        plane.setEngineStartOver(true);
        double speed = cruiseSpeed(plane);
        float yawRad = yaw * ((float) Math.PI / 180.0F);
        plane.setDeltaMovement(new Vec3(-Math.sin(yawRad) * speed, 0.0, Math.cos(yawRad) * speed));
    }

    @Nullable
    private static VehicleEntity spawnPlane(ServerLevel level, BlockPos requestedPos, TankFaction faction,
                                            @Nullable UUID ownerId, @Nullable String vehicleId,
                                            List<? extends String> pool, boolean airborne, @Nullable Float yaw) {
        EntityType<?> planeType = selectVehicleType(crewablePool(pool), vehicleId, level.random);
        if (planeType == null) return refuseType(vehicleId);

        BlockPos ground = findClearSpawn(level, requestedPos, planeType);
        if (ground == null) return null;

        double x = ground.getX() + 0.5;
        double z = ground.getZ() + 0.5;
        double y = airborne ? ground.getY() + PLANE_AIR_SPAWN_ALT : ground.getY();

        Entity planeEntity = planeType.create(level);
        if (!(planeEntity instanceof VehicleEntity plane)) {
            SpawnDeny.set(SpawnDeny.Why.NOT_VEHICLE);
            return null;
        }

        plane.setPos(x, y, z);
        if (airborne) {
            placeAirborne(plane, yaw != null ? yaw : plane.getYRot());
        }
        if (heldInReserve(level, plane, faction)) return plane;
        level.addFreshEntity(plane);

        if (plane.hasEnergyStorage()) {
            plane.setEnergy(plane.getMaxEnergy());
        }
        FcpCompat.startEngineNow(plane);
        stockAmmo(plane, faction);

        int seats = Math.max(1, plane.getMaxPassengers());
        int mounted = 0;
        for (int i = 0; i < seats; i++) {
            AbstractUnit crew = createCrewUnit(level, faction, ownerId);
            crew.setPos(x, y, z);
            crew.finalizeSpawn(level, level.getCurrentDifficultyAt(crew.blockPosition()), MobSpawnType.EVENT, null, null);
            level.addFreshEntity(crew);
            if (!crew.startRiding(plane)) {
                crew.discard();
                break;
            }
            mounted++;
        }

        if (mounted == 0) {
            plane.discard();
            SpawnDeny.set(SpawnDeny.Why.CREW);
            return null;
        }

        // PMC: ground takeoff order (player can also re-issue it). RU/US stay at NONE so the goal
        // loiters immediately — they never receive a takeoff packet.
        if (!airborne) {
            try {
                if (plane.computed().getEngineType() == EngineType.AIRCRAFT
                        && plane.getFirstPassenger() instanceof IHelicopterPilot pilot) {
                    pilot.sewv$setHeliCommand(IHelicopterPilot.HELI_CMD_TAKEOFF);
                }
            } catch (Exception ignored) {
                // Unreadable vehicle data — leave it on the ground rather than abort the spawn.
            }
        }

        VehicleSkinSupport.applySpawnFaction(plane, faction, ownerId);
        if (faction == TankFaction.RU || faction == TankFaction.US) {
            VehicleEngineLoot.markPending(plane);
        }
        return plane;
    }

    @Nullable
    private static VehicleEntity spawnCrewedVehicle(ServerLevel level, BlockPos requestedPos, TankFaction faction,
                                                     @Nullable UUID ownerId, @Nullable String vehicleId,
                                                     List<? extends String> pool, boolean water,
                                                     boolean requireSpawnsEnabled) {
        return spawnCrewedVehicle(level, requestedPos, faction, ownerId, vehicleId, pool, water,
                requireSpawnsEnabled, false);
    }

    /** {@code exact}: place at {@code requestedPos}'s own height (see {@link #findClearSpawnAt}). */
    @Nullable
    private static VehicleEntity spawnCrewedVehicle(ServerLevel level, BlockPos requestedPos, TankFaction faction,
                                                     @Nullable UUID ownerId, @Nullable String vehicleId,
                                                     List<? extends String> pool, boolean water,
                                                     boolean requireSpawnsEnabled, boolean exact) {
        if (requireSpawnsEnabled && !acceptsFaction(level, faction)) return null;
        EntityType<?> tankType = selectVehicleType(crewablePool(pool), vehicleId, level.random);
        if (tankType == null) return refuseType(vehicleId); // nothing valid configured/requested — bail safely

        BlockPos pos = water
                ? findClearWaterSpawn(level, requestedPos, tankType)
                : exact ? findClearSpawnAt(level, requestedPos, tankType)
                : findClearSpawn(level, requestedPos, tankType);
        if (pos == null) return null; // no room (or no water) within snap radius — bail safely

        Entity tankEntity = tankType.create(level);
        if (!(tankEntity instanceof VehicleEntity tank)) {
            SpawnDeny.set(SpawnDeny.Why.NOT_VEHICLE);
            return null; // configured id isn't an SW vehicle
        }

        return deployCrewedVehicle(level, tank, pos, faction, ownerId);
    }

    /** Over the active unit budget the event's hull waits instead. The caller gets it as if it stood there. */
    private static boolean heldInReserve(ServerLevel level, VehicleEntity hull, TankFaction faction) {
        String id = entityId(hull);
        WorldVehiclePools.Category category = VehicleClassify.categoryOf(id);
        return category != null && Reserves.holds(level, faction, id, category, hull.blockPosition(),
                Math.max(1, hull.getMaxPassengers()));
    }

    @Nullable
    private static VehicleEntity deployCrewedVehicle(ServerLevel level, VehicleEntity tank, BlockPos pos,
                                                     TankFaction faction, @Nullable UUID ownerId) {
        tank.setPos(pos.getX() + 0.5, pos.getY(), pos.getZ() + 0.5);
        if (heldInReserve(level, tank, faction)) return tank;
        if (!level.addFreshEntity(tank)) return null;

        // Freshly-created vehicles start with 0 energy and an empty container — an AI
        // driver can't refuel/rearm itself, so fully charge it and stock its guns'
        // real ammunition so it can move and fire.
        if (tank.hasEnergyStorage()) {
            tank.setEnergy(tank.getMaxEnergy());
        }
        FcpCompat.startEngineNow(tank);
        stockAmmo(tank, faction);

        // One unit per seat, mounted in join order: SW's VehicleEntity assigns
        // seats sequentially, so the first rider lands in seat 0 (driver) and
        // the rest man the remaining weapon/passenger stations.
        int seats = Math.max(1, tank.getMaxPassengers());
        int mounted = 0;
        for (int i = 0; i < seats; i++) {
            AbstractUnit crew = createCrewUnit(level, faction, ownerId);
            crew.setPos(pos.getX() + 0.5, pos.getY(), pos.getZ() + 0.5);
            crew.finalizeSpawn(level, level.getCurrentDifficultyAt(pos), MobSpawnType.EVENT, null, null);
            if (!level.addFreshEntity(crew) || !crew.startRiding(tank)) {
                // Seat refused the rider (vehicle full despite getMaxPassengers, or
                // a mod cancelled the mount) — don't leave the unit standing around.
                crew.discard();
                break;
            }
            mounted++;
        }

        if (mounted == 0) {
            SpawnDeny.set(SpawnDeny.Why.CREW);
            // The very first seat was refused: a fully fuelled, fully armed hull with nobody
            // aboard is completely empty by SeekAbandonedVehicleGoal's own test, which makes it
            // a scavenge magnet for any nearby RU/US infantry — the exact "bare hull near
            // infantry" trap this mod avoids everywhere else. Any later seat failing (mounted > 0)
            // already has a driver, so it isn't "completely empty" and stays safe.
            tank.discard();
            return null;
        }

        // Helicopters spawn on the ground, so order the pilot (seat 0) to take off:
        // the crew climbs straight up to cruise altitude before transiting, rather
        // than skimming terrain toward its first objective. Every crew type now
        // implements IHelicopterPilot, so this drives RU/US autonomous crews the
        // same as owned PMC ones; ground vehicles ignore it (the goal only reads
        // the command while mounted in a helicopter).
        //
        // Read from computed() (the STATIC datapack data, valid the instant the entity exists),
        // NOT getEngineInfo() — that field is lazily populated inside travel() on the hull's first
        // baseTick, one tick AFTER addFreshEntity, so it is null for every hull at this exact spot
        // in spawnGroundWithCrew. Same gotcha DerelictVehicleEvent already works around; this call
        // site never got the fix, so no helicopter spawned through TankSpawner ever took off.
        try {
            EngineType engine = tank.computed().getEngineType();
            engine = NpcVehicleOverrides.applyEngineHint(entityId(tank), engine);
            if (engine == EngineType.HELICOPTER
                    && tank.getFirstPassenger() instanceof IHelicopterPilot pilot) {
                pilot.sewv$setHeliCommand(IHelicopterPilot.HELI_CMD_TAKEOFF);
            }
        } catch (Exception ignored) {
            // Unreadable vehicle data — leave it on the ground rather than abort the spawn.
        }

        // Source-based paint: command/event crewed spawns always get the faction skin. Field
        // captures keep the chance roll in VehicleSkinEvents.onMount instead.
        VehicleSkinSupport.applySpawnFaction(tank, faction, ownerId);
        if (faction == TankFaction.RU || faction == TankFaction.US) {
            VehicleEngineLoot.markPending(tank);
        }
        return tank;
    }

    /**
     * Like {@link #spawnGroundWithCrew} but draws from an explicit pool list (e.g. a team_base's
     * configured entries) instead of the world faction pool.
     */
    @Nullable
    public static VehicleEntity spawnGroundWithCrewFromPool(ServerLevel level, BlockPos requestedPos,
                                                          TankFaction faction, @Nullable UUID ownerId,
                                                          @Nullable String vehicleId,
                                                          List<? extends String> pool) {
        return spawnCrewedVehicle(level, requestedPos, faction, ownerId, vehicleId, pool, false, false);
    }

    /**
     * {@link #spawnGroundWithCrewFromPool} placed at {@code exactPos}'s own height rather than on the
     * heightmap surface. For structure spawn probes, which sit inside buildings and on towers where
     * the surface is the roof.
     */
    @Nullable
    public static VehicleEntity spawnGroundWithCrewFromPoolAt(ServerLevel level, BlockPos exactPos,
                                                            TankFaction faction, @Nullable UUID ownerId,
                                                            @Nullable String vehicleId,
                                                            List<? extends String> pool) {
        return spawnCrewedVehicle(level, exactPos, faction, ownerId, vehicleId, pool, false, false, true);
    }

    /**
     * Spawns a fuelled/armed hull from {@code pool}, mounts {@code player} in seat 0, and optionally
     * fills remaining seats with PMC owned by that player. Returns the hull, or null on failure.
     */
    @Nullable
    public static VehicleEntity spawnPlayerDrivenWithOptionalCrew(ServerLevel level, BlockPos requestedPos,
                                                                   ServerPlayer player, @Nullable String vehicleId,
                                                                   List<? extends String> pool, boolean withPmcCrew) {
        return spawnPlayerDrivenWithOptionalCrew(level, requestedPos, player, vehicleId, pool, withPmcCrew, null);
    }

    /**
     * {@code airborneYaw} non-null: place the hull {@link #PLANE_AIR_SPAWN_ALT} above the surface in
     * level flight along that yaw (a plane deployed straight into the fight). Positioned before the
     * player mounts, because a player-driven hull's motion is the client's from then on.
     */
    @Nullable
    public static VehicleEntity spawnPlayerDrivenWithOptionalCrew(ServerLevel level, BlockPos requestedPos,
                                                                   ServerPlayer player, @Nullable String vehicleId,
                                                                   List<? extends String> pool, boolean withPmcCrew,
                                                                   @Nullable Float airborneYaw) {
        EntityType<?> type = selectVehicleType(pool, vehicleId, level.random);
        if (type == null) {
            // Allow a random pick when vehicleId is null; when non-null and missing from pool, fail.
            if (vehicleId != null) return null;
            type = pickVehicleType(pool, level.random);
        }
        if (type == null) return null;

        BlockPos pos = findClearSpawn(level, requestedPos, type);
        if (pos == null) return null;

        Entity entity = type.create(level);
        if (!(entity instanceof VehicleEntity tank)) return null;

        if (airborneYaw != null) {
            pos = pos.above((int) PLANE_AIR_SPAWN_ALT);
            tank.setPos(pos.getX() + 0.5, pos.getY(), pos.getZ() + 0.5);
            placeAirborne(tank, airborneYaw);
        } else {
            tank.setPos(pos.getX() + 0.5, pos.getY(), pos.getZ() + 0.5);
        }
        level.addFreshEntity(tank);

        if (tank.hasEnergyStorage()) {
            tank.setEnergy(tank.getMaxEnergy());
        }
        FcpCompat.startEngineNow(tank);
        stockAmmo(tank, TankFaction.PMC);

        // Player first → seat 0 (driver). startRiding relocates the player onto the hull.
        if (!player.startRiding(tank)) {
            tank.discard();
            return null;
        }

        if (withPmcCrew) {
            int seats = Math.max(1, tank.getMaxPassengers());
            UUID ownerId = player.getUUID();
            for (int i = 1; i < seats; i++) {
                AbstractUnit crew = createCrewUnit(level, TankFaction.PMC, ownerId);
                crew.setPos(pos.getX() + 0.5, pos.getY(), pos.getZ() + 0.5);
                crew.finalizeSpawn(level, level.getCurrentDifficultyAt(pos), MobSpawnType.EVENT, null, null);
                level.addFreshEntity(crew);
                if (!crew.startRiding(tank)) {
                    crew.discard();
                    break;
                }
            }
        }

        try {
            EngineType engine = tank.computed().getEngineType();
            engine = NpcVehicleOverrides.applyEngineHint(entityId(tank), engine);
            if (engine == EngineType.HELICOPTER
                    && tank.getFirstPassenger() instanceof IHelicopterPilot pilot) {
                pilot.sewv$setHeliCommand(IHelicopterPilot.HELI_CMD_TAKEOFF);
            }
        } catch (Exception ignored) {
            // leave on the ground
        }

        VehicleSkinSupport.applySpawnFaction(tank, TankFaction.PMC, player.getUUID());
        return tank;
    }

    /**
     * Spawns a single BARE vehicle from {@code faction}'s pool: the hull only, with no crew,
     * no ammunition and no energy. Used for PMC (player-friendly) structures — a fully crewed,
     * fuelled, loaded tank standing at a friendly camp would be free and overpowered, so the
     * player is left to capture, refuel and man it themselves. Returns the hull, or null when
     * the pool is empty/unresolvable or there is no room at {@code pos}.
     */
    @Nullable
    public static VehicleEntity spawnBareVehicle(ServerLevel level, BlockPos requestedPos, TankFaction faction) {
        if (!acceptsFaction(level, faction)) return null;
        return spawnBareVehicleFromPool(level, requestedPos, faction.groundPool(level), false);
    }

    /**
     * {@link #spawnBareVehicle} from an explicit pool, with no faction gate. {@code exact} places it
     * at {@code requestedPos}'s own height ({@link #findClearSpawnAt}) instead of on the surface.
     */
    @Nullable
    public static VehicleEntity spawnBareVehicleFromPool(ServerLevel level, BlockPos requestedPos,
                                                         List<? extends String> pool, boolean exact) {
        EntityType<?> type = selectVehicleType(pool, null, level.random);
        if (type == null) return refuseType(null);
        BlockPos pos = exact ? findClearSpawnAt(level, requestedPos, type) : findClearSpawn(level, requestedPos, type);
        if (pos == null) return null;

        Entity entity = type.create(level);
        if (!(entity instanceof VehicleEntity vehicle)) {
            SpawnDeny.set(SpawnDeny.Why.NOT_VEHICLE);
            return null;
        }
        vehicle.setPos(pos.getX() + 0.5, pos.getY(), pos.getZ() + 0.5);
        level.addFreshEntity(vehicle);
        return vehicle; // no setEnergy, no stockAmmo, no crew — deliberately inert
    }

    /**
     * Unpacks a vehicle container onto the ground: the aircraft it was holding, restored to the
     * state it was packed in, with nobody aboard.
     *
     * <p>This is the honest counterpart to {@link #spawnPlaneWithCrew}, which manufactures a fresh
     * airframe. A container carries the machine the player already owned — its damage, its fuel,
     * its magazines and its skin all live in {@code entityTag} — so reading only the entity id off
     * it and building a new one from scratch quietly replaced the player's aircraft with a better
     * one every time they unpacked it. A container with no {@code entityTag} was never packed from
     * a live vehicle (it is a crafted or creative crate), and an empty airframe is exactly what it
     * should produce: energy and ammunition are the player's problem, the same as they are for
     * SuperbWarfare's own crate.
     *
     * <p>The stored UUID is deliberately <b>discarded</b>. It identifies the vehicle that was
     * packed, and {@code addFreshEntity} silently refuses an entity whose UUID is already in the
     * level — so two copies of one crate (a creative duplicate, an inventory-duplication bug)
     * would unpack once and then fail with no error at all.
     *
     * @param entityTag the packed vehicle's NBT, or null for a crate that stores only a type.
     */
    @Nullable
    public static VehicleEntity unpackPlane(ServerLevel level, BlockPos requestedPos, TankFaction faction,
                                            String vehicleId, @Nullable CompoundTag entityTag) {
        EntityType<?> type = selectVehicleType(faction.planePool(level), vehicleId, level.random);
        if (type == null) return null;
        BlockPos pos = findClearSpawn(level, requestedPos, type);
        if (pos == null) return null;

        Entity entity = type.create(level);
        if (!(entity instanceof VehicleEntity vehicle)) return null;
        if (entityTag != null && !entityTag.isEmpty()) {
            vehicle.load(entityTag);
            vehicle.setUUID(UUID.randomUUID());
        }
        // After the load, which restores the position and motion the vehicle was packed at.
        vehicle.setPos(pos.getX() + 0.5, pos.getY(), pos.getZ() + 0.5);
        vehicle.setDeltaMovement(Vec3.ZERO);
        level.addFreshEntity(vehicle);
        return vehicle;
    }

    /**
     * Puts a token few rounds in a hull's container — enough to be worth looting and to make the
     * vehicle briefly useful if it is recovered, nowhere near enough to fight with.
     *
     * <p>The counterpart to {@link #stockAmmo}, which fills every slot for a hull that is about to
     * go into action. This one exists so {@code DerelictVehicleEvent} can reuse the ammo
     * <em>resolution</em> — which is not obvious logic (it walks every seat, every weapon on that
     * seat, and asks each weapon's own {@code AmmoConsumer} what item it eats) and should exist
     * exactly once — without also inheriting "fill it up".
     *
     * <p>No creative-box fallback here, deliberately: a hull whose ammunition cannot be resolved
     * is left empty rather than handed an infinite supply. A derelict with a bottomless magazine
     * would be a strictly better prize than a working tank.
     */
    public static void stockTokenAmmo(VehicleEntity tank, int count) {
        if (count <= 0) return;
        if (!VehicleAmmoStorage.hasStorage(tank)) return;

        String id = entityId(tank);
        if (AshAmmoCompat.isMissileSystemHull(id)) return;

        List<Item> ammo = resolveWithFallback(tank, id);
        if (ammo.isEmpty()) return;

        VehicleAmmoStorage.setStack(tank, 0, new ItemStack(ammo.get(0), count));
    }

    private static final String TAG_AMMO_STOCKED = "sewv:ammo_stocked";

    /**
     * Stocks an empty hull when an RU/US unit takes the driver's seat — the path
     * {@link SeekAbandonedVehicleGoal} / player-placed tanks use, which never goes through
     * {@link #stockAmmo}. Gated on {@code factionInfiniteAmmo}, an empty container, and a
     * one-shot persistent flag so emptying a captured hull does not restock forever.
     */
    public static void maybeStockFactionBoardAmmo(VehicleEntity hull, AbstractUnit driver) {
        if (hull.level().isClientSide()) return;
        if (!(driver instanceof RUunitEntity) && !(driver instanceof USunitEntity)) return;
        if (!EasyMode.factionInfiniteAmmo()) return;
        if (hull.getFirstPassenger() != driver) return;
        if (!VehicleAmmoStorage.hasStorage(hull)) return;
        if (hull.getPersistentData().getBoolean(TAG_AMMO_STOCKED)) return;
        if (!VehicleAmmoStorage.isEmpty(hull)) return;

        TankFaction faction = driver instanceof RUunitEntity ? TankFaction.RU : TankFaction.US;
        stockAmmo(hull, faction);
        hull.getPersistentData().putBoolean(TAG_AMMO_STOCKED, true);
    }

    /**
     * Stocks a freshly-spawned hull's container with the actual ammunition its weapons
     * consume, so an AI crew fires finite, lootable rounds instead of a bottomless
     * creative box. The container is divided evenly across the ammo types the hull uses
     * (one full stack per slot, cycled), which SBW's own AI auto-reload then draws from.
     *
     * <p>Writes through {@link VehicleAmmoStorage} ({@code ITEM_HANDLER}) so addon holds
     * that replace SBW's native container (FCP) still receive live ammo.
     *
     * <p>When {@code factionInfiniteAmmo} is on and the faction is RU/US, the hull gets a
     * creative ammo box instead — same unlimited supply ground and air opposition share.
     * <b>Exception:</b> MCSP and ASH hulls always get native ammo items — those packs do not
     * honour SBW's creative box for tank magazines, so a creative-only fill leaves them dry.
     *
     * <p>When no item ammo can be resolved — an all-energy hull (already charged above),
     * an infinite-ammo weapon, or unreadable modded gun data — it falls back to a creative
     * ammo box so the vehicle can still fire, unless {@code creativeAmmoFallback} is off,
     * in which case a strict survival world gets an empty container. MCSP/ASH never take
     * that creative fallback either: they use a registry-id softcompat list instead.
     *
     * <p>ASH Sapsan-style missile systems have no gun ammo and leave the container empty.
     */
    /** Stocks a hull for combat (full magazine stacks). Public for emplacement / Fixed AT
     * spawn paths that do not go through {@link #spawnCrewedVehicle}. */
    public static void stockCombatAmmo(VehicleEntity tank, TankFaction faction) {
        stockAmmo(tank, faction);
    }

    private static void stockAmmo(VehicleEntity tank, TankFaction faction) {
        // FCP arms its hulls from a per-vehicle loadout table into its own hold.
        boolean fcp = FcpCompat.isFcp(tank);
        if (fcp) FcpCompat.fillCombatLoad(tank);
        if (!VehicleAmmoStorage.hasStorage(tank)) return;

        String id = entityId(tank);
        if (AshAmmoCompat.isMissileSystemHull(id)) return; // Sapsan: ballistic spawn, no magazine

        boolean addonNative = McspAmmoCompat.isMcspHull(id) || AshAmmoCompat.isAshHull(id)
                || VvpAmmoCompat.isVvpHull(id);

        boolean stocked = false;
        if (!addonNative && faction != TankFaction.PMC && EasyMode.factionInfiniteAmmo()) {
            VehicleAmmoStorage.setStack(tank, 0, new ItemStack(ModItems.CREATIVE_AMMO_BOX.get()));
            stocked = true;
        } else if (fcp && !VehicleAmmoStorage.isEmpty(tank)) {
            stocked = true;
        } else {
            List<Item> ammo = resolveWithFallback(tank, id);
            if (ammo.isEmpty()) {
                if (!addonNative && SewvConfig.CREATIVE_AMMO_FALLBACK.get()) {
                    VehicleAmmoStorage.setStack(tank, 0, new ItemStack(ModItems.CREATIVE_AMMO_BOX.get()));
                    stocked = true;
                }
            } else {
                int size = VehicleAmmoStorage.containerSlots(tank);
                for (int slot = 0; slot < size; slot++) {
                    Item item = ammo.get(slot % ammo.size());
                    VehicleAmmoStorage.setStack(tank, slot, new ItemStack(item, item.getMaxStackSize()));
                }
                stocked = true;
            }
        }
        if (stocked) chamberSpawned(tank);
    }

    /** One magazine in each gun, taken from the bay. The reload timer is not played. */
    private static void chamberSpawned(VehicleEntity tank) {
        if (!SewvConfig.SPAWN_CHAMBERED.get()) return;
        Entity supplier = tank.getAmmoSupplier();
        Entity source = supplier != null ? supplier : tank;
        int seats = Math.max(1, tank.getMaxPassengers());
        for (int seat = 0; seat < seats; seat++) {
            SeatInfo info = tank.getSeat(seat);
            int weapons = info == null ? 0 : info.weapons().size();
            for (int w = 0; w < weapons; w++) {
                int weapon = w;
                try {
                    tank.modifyGunData(seat, weapon, data -> data.reloadAmmo(source));
                } catch (Exception ignored) {
                    // Unreadable gun data. That seat chambers on its own later.
                }
            }
        }
    }

    /**
     * The ammo <em>resolution</em> chain shared by {@link #stockAmmo} and
     * {@link #stockTokenAmmo}: what the hull's own weapons eat first, then the addon
     * softcompat fallbacks (MCSP / ASH / VVP) for packs that ignore SBW's container ammo.
     * The slot-filling and creative-box policy around it differ per caller.
     */
    /**
     * Distinct ammo items a hull consumes — same resolution chain as {@link #stockAmmo}, without
     * filling the container. Used by FOB stockpile resupply.
     */
    public static List<Item> resolveEligibleAmmo(VehicleEntity tank) {
        String id = entityId(tank);
        if (id == null) return List.of();
        if (AshAmmoCompat.isMissileSystemHull(id)) return List.of();
        return resolveWithFallback(tank, id);
    }

    private static List<Item> resolveWithFallback(VehicleEntity tank, String id) {
        List<Item> ammo = resolveAmmo(tank);
        if (ammo.isEmpty() && McspAmmoCompat.isMcspHull(id)) {
            ammo = McspAmmoCompat.fallbackAmmo();
        }
        if (ammo.isEmpty() && AshAmmoCompat.isAshHull(id)) {
            ammo = AshAmmoCompat.fallbackAmmo();
        }
        if (ammo.isEmpty() && VvpAmmoCompat.isVvpHull(id)) {
            ammo = VvpAmmoCompat.fallbackAmmo();
        }
        return ammo;
    }

    @Nullable
    private static String entityId(VehicleEntity tank) {
        try {
            ResourceLocation key = ForgeRegistries.ENTITY_TYPES.getKey(tank.getType());
            return key == null ? null : key.toString();
        } catch (Exception ignored) {
            return null;
        }
    }

    // The distinct ammo items every weapon on the hull consumes. Reads GunData the same
    // way VehicleWeapons does; energy/infinite/empty consumers carry an empty stack and
    // contribute nothing. Defensive — unreadable modded weapon data must never abort a
    // spawn, it just leaves that slot out (and, if nothing resolves, the creative fallback).
    private static List<Item> resolveAmmo(VehicleEntity tank) {
        List<Item> ammo = new ArrayList<>();
        int seats = Math.max(1, tank.getMaxPassengers());
        for (int seat = 0; seat < seats; seat++) {
            SeatInfo info = tank.getSeat(seat);
            int weapons = info == null ? 0 : info.weapons().size();
            for (int w = 0; w < weapons; w++) {
                try {
                    GunData gun = tank.getGunData(seat, w);
                    if (gun == null) continue;
                    List<AmmoConsumer> consumers = gun.get(GunProp.AMMO_CONSUMER);
                    if (consumers == null) continue;
                    for (AmmoConsumer c : consumers) {
                        if (c == null) continue;
                        ItemStack stack = c.stack();
                        if (stack.isEmpty()) continue;
                        ResourceLocation key = ForgeRegistries.ITEMS.getKey(stack.getItem());
                        if (key != null && AshAmmoCompat.isBannedMunition(key.toString())) continue;
                        if (!ammo.contains(stack.getItem())) ammo.add(stack.getItem());
                    }
                } catch (Exception ignored) {
                    // exotic/modded weapon data — skip this slot, keep spawning
                }
            }
        }
        return ammo;
    }

    /** Public so {@link EmplacementSpawner} and the Limitless Vehicles spawner crew the same way. */
    public static AbstractUnit createCrewUnit(ServerLevel level, TankFaction faction, @Nullable UUID ownerId) {
        switch (faction) {
            case RU: {
                RUunitEntity unit = new RUunitEntity(ModEntities.RUUNIT.get(), level);
                unit.setRole(UnitRole.DEFAULT);
                return unit;
            }
            case US: {
                USunitEntity unit = new USunitEntity(ModEntities.USUNIT.get(), level);
                unit.setRole(UnitRole.DEFAULT);
                return unit;
            }
            default: {
                // FRIENDLY_DEFAULT mirrors SEM's plain PMC spawn egg; the owner makes
                // the crew respond to that player's SEM command menu.
                PmcUnitEntity unit = new PmcUnitEntity(ModEntities.PMCUNIT.get(), level);
                unit.setRole(UnitRole.FRIENDLY_DEFAULT);
                if (ownerId != null) unit.setOwner(ownerId);
                return unit;
            }
        }
    }

    // Resolve the vehicle to spawn: a specific pooled id when one is requested,
    // otherwise a random pick from the pool. A requested id that isn't actually in
    /**
     * {@code pool} minus the entries no NPC crew can mount ({@link NpcVehicleOverrides#refusesNpcRiders}),
     * for the crewed spawn paths only. Without it such an entry is rolled like any other, the very
     * first seat refuses its rider, and the spawn quietly discards the hull and returns null, so
     * a pool holding one fails that share of its spawns with nothing in the log to say why. A
     * requested id that is filtered out simply reads as "not in the pool". Player-driven and bare
     * spawns keep the full pool: nobody needs to crew those.
     */
    private static List<? extends String> crewablePool(List<? extends String> pool) {
        List<String> out = new ArrayList<>(pool.size());
        for (String id : pool) {
            if (LvCompat.isLvVehicleId(id)) continue; // spawned through spawnFromPool, never as an SBW type
            if (NpcVehicleOverrides.refusesNpcRiders(id)) {
                com.neoalive.tacz_sewv.util.WarnOnce.warn(com.neoalive.tacz_sewv.TaczSewv.LOGGER,
                        "sewv-pool-player-only-" + id,
                        "[sewv] Vehicle pool entry '" + id + "' only accepts players and can never "
                                + "carry an NPC crew; skipping it for crewed spawns.");
                continue;
            }
            out.add(id);
        }
        return out;
    }

    // the configured pool is rejected (returns null) — the command must only spawn
    // what the config allows.
    @Nullable
    private static EntityType<?> selectVehicleType(List<? extends String> pool, @Nullable String requestedId, RandomSource random) {
        if (requestedId == null) return pickVehicleType(pool, random);
        if (!pool.contains(requestedId)) return null; // not a configured pool entry
        ResourceLocation rl = ResourceLocation.tryParse(requestedId);
        if (rl == null || !ForgeRegistries.ENTITY_TYPES.containsKey(rl)) return null;
        return ForgeRegistries.ENTITY_TYPES.getValue(rl);
    }

    // Random pick among the pool entries that resolve to a real entity type.
    // containsKey() guard matters: the entity-type registry is defaulted, so a
    // bare getValue() on a typo'd id would silently return minecraft:pig.
    @Nullable
    private static EntityType<?> pickVehicleType(List<? extends String> pool, RandomSource random) {
        List<EntityType<?>> candidates = new ArrayList<>(pool.size());
        for (String id : pool) {
            ResourceLocation rl = ResourceLocation.tryParse(id);
            if (rl != null && ForgeRegistries.ENTITY_TYPES.containsKey(rl)) {
                candidates.add(ForgeRegistries.ENTITY_TYPES.getValue(rl));
            }
        }
        if (candidates.isEmpty()) return null;
        return candidates.get(random.nextInt(candidates.size()));
    }

    /** Max Chebyshev distance findClearSpawn will snap a blocked target to. */
    private static final int SNAP_RADIUS = 10;

    /**
     * Nearest surface spawn point around {@code pos} whose footprint is clear, spiralling out
     * to {@link #SNAP_RADIUS}. Spawns one block above ground so the hull settles by physics
     * instead of clipping terrain, and snaps past a blocked target (a hull dropped inside a
     * structure building, on a tree). Ring 0 (the target column) is tried first, so a clear
     * target costs one collision test. Returns a feet-Y BlockPos, or null when nothing fits.
     *
     * <p>Replaces the old full-AABB-at-feet {@code noCollision} check, which rejected any hull
     * over the slightest terrain undulation and silently dropped the spawn.
     */
    @Nullable
    public static BlockPos findClearSpawn(ServerLevel level, BlockPos pos, EntityType<?> type) {
        return findClearSpawn(level, pos, at -> type.getDimensions().makeBoundingBox(at));
    }

    /** {@link #findClearSpawn} for a hull whose footprint is not its entity type's ({@code boxAt}
     * maps a feet-centre point to the hull's box there) — a Limitless Vehicles hull. */
    @Nullable
    public static BlockPos findClearSpawn(ServerLevel level, BlockPos pos, Function<Vec3, AABB> boxAt) {
        boolean blocked = false, zone = false;
        for (int r = 0; r <= SNAP_RADIUS; r++) {
            for (int dx = -r; dx <= r; dx++) {
                for (int dz = -r; dz <= r; dz++) {
                    if (Math.max(Math.abs(dx), Math.abs(dz)) != r) continue; // ring perimeter only, nearest-first
                    int x = pos.getX() + dx, z = pos.getZ() + dz;
                    // Never sync-load: noCollision/getBlockState force-generate an unloaded column.
                    if (!LoadedTerrain.loaded(level, x >> 4, z >> 4)) continue;
                    if (!SpawnZones.allowsChunk(level, x >> 4, z >> 4)) {
                        zone = true;
                        continue;
                    }
                    // The heightmap counts a trunk top as ground; a hull spawned there is stranded on the tree.
                    if (!DrivableGround.drivable(level, x, z)) {
                        blocked = true;
                        continue;
                    }
                    int gy = groundY(level, x, z, pos.getY()) + 1; // +1 lift: hull drops onto the surface
                    var box = boxAt.apply(new Vec3(x + 0.5, gy, z + 0.5));
                    if (level.noCollision(box)) return new BlockPos(x, gy, z);
                    blocked = true;
                }
            }
        }
        SpawnDeny.placementMiss(level, pos, blocked, false, zone);
        return null;
    }

    /**
     * {@link #findClearSpawn} without the heightmap: the first collision-free spot at or just above
     * {@code pos}'s own Y, spiralling out to {@link #SNAP_RADIUS}. A structure probe marks exactly
     * where the entity belongs, and inside a building or on a tower the heightmap answers the roof.
     */
    @Nullable
    public static BlockPos findClearSpawnAt(ServerLevel level, BlockPos pos, EntityType<?> type) {
        boolean blocked = false, zone = false;
        for (int r = 0; r <= SNAP_RADIUS; r++) {
            for (int dx = -r; dx <= r; dx++) {
                for (int dz = -r; dz <= r; dz++) {
                    if (Math.max(Math.abs(dx), Math.abs(dz)) != r) continue;
                    int x = pos.getX() + dx, z = pos.getZ() + dz;
                    if (!LoadedTerrain.loaded(level, x >> 4, z >> 4)) continue;
                    if (!SpawnZones.allowsChunk(level, x >> 4, z >> 4)) {
                        zone = true;
                        continue;
                    }
                    for (int dy = 0; dy <= 3; dy++) {
                        var box = type.getDimensions().makeBoundingBox(x + 0.5, pos.getY() + dy, z + 0.5);
                        if (level.noCollision(box)) return new BlockPos(x, pos.getY() + dy, z);
                    }
                    blocked = true;
                }
            }
        }
        SpawnDeny.placementMiss(level, pos, blocked, false, zone);
        return null;
    }

    /**
     * Water-surface counterpart to {@link #findClearSpawn}, for a hull that must float rather
     * than stand — same spiral search and the same {@code +1} lift, but a candidate column only
     * qualifies when it actually IS water at the surface, checked explicitly (the same two-level
     * fluid read {@link com.neoalive.tacz_sewv.entity.ai.navigation.GroundMobility#waterDepth} uses,
     * just asserting the opposite here). {@code groundY}'s heightmap already stops at a lake's surface rather
     * than its bed (verified: {@code MOTION_BLOCKING_NO_LEAVES}'s predicate counts any non-empty
     * fluid state), but it has no PREFERENCE for water over land — without this check, a ship
     * spawn request next to a shore is just as likely to land on the bank as on the lake.
     */
    @Nullable
    public static BlockPos findClearWaterSpawn(ServerLevel level, BlockPos pos, EntityType<?> type) {
        return findClearWaterSpawn(level, pos, at -> type.getDimensions().makeBoundingBox(at));
    }

    /** {@link #findClearWaterSpawn} with a caller-supplied footprint, as {@link #findClearSpawn(ServerLevel, BlockPos, Function)}. */
    @Nullable
    public static BlockPos findClearWaterSpawn(ServerLevel level, BlockPos pos, Function<Vec3, AABB> boxAt) {
        boolean blocked = false, dry = false, zone = false;
        for (int r = 0; r <= SNAP_RADIUS; r++) {
            for (int dx = -r; dx <= r; dx++) {
                for (int dz = -r; dz <= r; dz++) {
                    if (Math.max(Math.abs(dx), Math.abs(dz)) != r) continue;
                    int x = pos.getX() + dx, z = pos.getZ() + dz;
                    if (!LoadedTerrain.loaded(level, x >> 4, z >> 4)) continue; // same sync-load ban as findClearSpawn
                    if (!SpawnZones.allowsChunk(level, x >> 4, z >> 4)) {
                        zone = true;
                        continue;
                    }
                    int rawY = groundY(level, x, z, pos.getY());
                    if (!isWaterSurface(level, x, rawY, z)) {
                        dry = true;
                        continue; // dry column — never fall back to land
                    }
                    int gy = rawY + 1;
                    var box = boxAt.apply(new Vec3(x + 0.5, gy, z + 0.5));
                    if (level.noCollision(box)) return new BlockPos(x, gy, z);
                    blocked = true;
                }
            }
        }
        SpawnDeny.placementMiss(level, pos, blocked, dry, zone);
        return null;
    }

    // Checked at the raw heightmap Y and one below it — a heightmap's exact "one above the
    // counted block" convention is easy to be off by one on, and a spurious miss here only costs
    // trying the next ring position, not a crash.
    private static boolean isWaterSurface(ServerLevel level, int x, int y, int z) {
        return level.getFluidState(new BlockPos(x, y, z)).is(FluidTags.WATER)
                || level.getFluidState(new BlockPos(x, y - 1, z)).is(FluidTags.WATER);
    }

    public static BlockPos adjustHeight(ServerLevel level, BlockPos pos) {
        return new BlockPos(pos.getX(), groundY(level, pos.getX(), pos.getZ(), pos.getY()), pos.getZ());
    }

    // Surface Y at (x,z). Level.getHeight answers getMinBuildHeight() for an UNLOADED chunk,
    // so a probe into unloaded terrain would drop to bedrock — fall back to the caller's
    // reference Y instead. See VehicleFormation.groundY for the same sentinel.
    private static int groundY(ServerLevel level, int x, int z, int fallbackY) {
        int y = level.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, x, z);
        return y <= level.getMinBuildHeight() ? fallbackY : y;
    }
}
