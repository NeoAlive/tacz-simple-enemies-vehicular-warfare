package com.neoalive.tacz_sewv.util;

import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import javax.annotation.Nullable;

import com.atsuishio.superbwarfare.data.vehicle.DefaultVehicleData;
import com.atsuishio.superbwarfare.data.vehicle.VehicleData;
import com.atsuishio.superbwarfare.data.vehicle.subdata.EngineType;
import com.atsuishio.superbwarfare.data.vehicle.subdata.SeatInfo;
import com.atsuishio.superbwarfare.entity.vehicle.MortarEntity;
import com.atsuishio.superbwarfare.init.ModEntities;
import com.google.gson.JsonElement;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraftforge.registries.ForgeRegistries;

import com.neoalive.tacz_sewv.compat.NpcVehicleOverrides;
import com.neoalive.tacz_sewv.compat.lv.LvCompat;
import com.neoalive.tacz_sewv.entity.ai.core.HullFacts;
import com.neoalive.tacz_sewv.util.VehicleTags.Drive;
import com.neoalive.tacz_sewv.util.VehicleTags.Tag;
import com.neoalive.tacz_sewv.util.WorldVehiclePools.Category;

/**
 * Server side of the pool editor's vehicle tags: reads each id's static vehicle data, the same data
 * {@link HullFacts} reads off a live hull, and hands it to {@link VehicleTags}. Built per editor open.
 * Only the entity class probe is cached, because it constructs an entity and a type's class cannot
 * change; the data and the world's cue lists can, so they are read fresh.
 */
public final class VehicleIndex {

    private VehicleIndex() {}

    /** Whether a type is a mortar pool weapon by class. {@code getBaseClass()} is always Entity on Forge. */
    private static final Map<EntityType<?>, Boolean> TUBE = new ConcurrentHashMap<>();

    /** Tag masks for {@code ids}; an id that is not a vehicle (or a non vehicle item id) is left out. */
    public static Map<String, Integer> tags(ServerLevel level, Collection<String> ids) {
        Map<String, Integer> out = new HashMap<>();
        for (String id : ids) {
            if (out.containsKey(id)) continue;
            int mask = tagsOf(level, id);
            if (mask != 0) out.put(id, mask);
        }
        return out;
    }

    /** {@link #tagsOf} with the world's per-entry role override applied: what a spawn asking for a role reads. */
    public static int rolesOf(ServerLevel level, String id) {
        WorldVehiclePools global = GlobalPools.get().vehicles();
        WorldVehiclePools roles = global.locksRoles(id) ? global : WorldVehiclePools.get(level);
        return roles.applyRoleOverride(id, tagsOf(level, id));
    }

    public static int tagsOf(ServerLevel level, String id) {
        try {
            if (LvCompat.describe(id) != null) return lvTags(id);
            ResourceLocation rl = ResourceLocation.tryParse(id);
            if (rl == null || !ForgeRegistries.ENTITY_TYPES.containsKey(rl)) return 0;
            EntityType<?> type = ForgeRegistries.ENTITY_TYPES.getValue(rl);
            if (type == null || !VehiclePoolCatalogSource.isVehicleId(id)) return 0;
            return sbwTags(level, id, type);
        } catch (Throwable ignored) {
            return 0;
        }
    }

    private static int lvTags(String id) {
        Category c = LvCompat.categoryOf(id);
        if (c == null) return Tag.NO_POOL.bit();
        int mask = switch (c) {
            case GROUND -> Tag.GROUND.bit();
            case SURFACE -> Tag.SURFACE.bit();
            case ROTOR -> Tag.ROTOR.bit();
            case PLANE -> Tag.PLANE.bit();
            default -> Tag.NO_POOL.bit();
        };
        var entry = com.neoalive.tacz_sewv.util.VehicleRoleCatalog.of(id);
        if (entry != null) {
            mask |= switch (entry.role()) {
                case TANK -> Tag.TANK.bit();
                case IFV -> Tag.IFV.bit();
                case CARRIER -> Tag.CARRIER.bit();
                case TECHNICAL -> Tag.TECHNICAL.bit();
                case ANTI_AIR -> Tag.ANTI_AIR.bit();
                case ARTILLERY -> Tag.ARTILLERY.bit();
                case MORTAR -> Tag.MORTAR.bit();
                case MISSILE_SYSTEM -> Tag.MISSILE_SYSTEM.bit();
            };
            if (entry.special()) mask |= Tag.SPECIAL.bit();
        }
        return mask;
    }

    private static int sbwTags(ServerLevel level, String id, EntityType<?> type) {
        DefaultVehicleData data = VehicleData.getDefault(type);
        EngineType engine = NpcVehicleOverrides.applyEngineHint(id, data.getEngineType());
        List<SeatInfo> seats = data.seats() == null ? List.of() : data.seats();
        boolean armed = false;
        for (SeatInfo s : seats) {
            List<String> w = s == null ? null : s.weapons();
            if (w != null && !w.isEmpty()) {
                armed = true;
                break;
            }
        }
        // Only seatless types can be a tube; probing every type would construct the whole pack.
        // Type 63: no seats and no engine type, but it shoots flat, so it is a TOW pool mount.
        boolean type63 = type == ModEntities.TYPE_63.get();
        boolean tube = !type63 && seats.isEmpty() && isTube(level, type);
        int mask = type63
                ? Tag.EMPLACEMENT.bit()
                : VehicleTags.hullClass(driveOf(engine), seats.size(), armed, buoyancy(data), tube);
        if (mask == 0) return 0;
        if (!armed && !tube && !type63) mask |= Tag.UNARMED.bit();
        HullFacts.Roles roles = HullFacts.rolesOf(id, engine, seats, level);
        if (roles.ifv()) mask |= Tag.IFV.bit();
        if (roles.carrier() != HullFacts.CarrierKind.NONE) mask |= Tag.CARRIER.bit();
        if (roles.antiAir()) mask |= Tag.ANTI_AIR.bit();
        if (roles.artillery() && !roles.mortar()) mask |= Tag.ARTILLERY.bit();
        if (roles.missileSystem()) mask |= Tag.MISSILE_SYSTEM.bit();
        if (roles.tank()) mask |= Tag.TANK.bit();
        if (roles.technical()) mask |= Tag.TECHNICAL.bit();
        if (roles.mortar()) mask |= Tag.MORTAR.bit();
        if (roles.special()) mask |= Tag.SPECIAL.bit();
        return mask;
    }

    @Nullable
    private static Drive driveOf(@Nullable EngineType e) {
        if (e == null || e == EngineType.EMPTY) return null;
        return switch (e) {
            case WHEEL -> Drive.WHEEL;
            case TRACK -> Drive.TRACK;
            case SHIP -> Drive.SHIP;
            case HELICOPTER -> Drive.ROTOR;
            case AIRCRAFT -> Drive.PLANE;
            case FIXED -> Drive.FIXED;
            default -> Drive.OTHER;
        };
    }

    /** Same field {@code GroundMobility.isAmphibious} reads off a live hull's engine. */
    private static double buoyancy(DefaultVehicleData data) {
        try {
            JsonElement b = data.getEngineInfo() == null ? null : data.getEngineInfo().get("Buoyancy");
            return b == null ? 0.0 : b.getAsDouble();
        } catch (Throwable ignored) {
            return 0.0;
        }
    }

    private static boolean isTube(ServerLevel level, EntityType<?> type) {
        return TUBE.computeIfAbsent(type, t -> {
            Entity probe = null;
            try {
                probe = t.create(level);
                return probe instanceof MortarEntity;
            } catch (Throwable ignored) {
                return false;
            } finally {
                if (probe != null) probe.discard();
            }
        });
    }
}
