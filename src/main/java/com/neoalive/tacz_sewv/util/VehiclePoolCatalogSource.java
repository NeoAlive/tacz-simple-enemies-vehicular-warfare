package com.neoalive.tacz_sewv.util;

import java.util.ArrayList;
import java.util.List;

import javax.annotation.Nullable;

import com.atsuishio.superbwarfare.data.vehicle.VehicleData;
import com.atsuishio.superbwarfare.data.vehicle.subdata.EngineType;
import com.atsuishio.superbwarfare.entity.vehicle.base.VehicleEntity;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.EntityType;
import net.minecraftforge.registries.ForgeRegistries;

/**
 * Shared vehicle-id scan for the pool editor (server packet + client autocomplete cache).
 */
public final class VehiclePoolCatalogSource {

    private VehiclePoolCatalogSource() {}

    public static List<String> scan() {
        List<String> filtered = scanInternal(true);
        List<String> out = filtered.isEmpty() ? scanInternal(false) : filtered;
        // Limitless Vehicles data ids (empty without LV): they go in the same pools as SBW hulls.
        for (String id : com.neoalive.tacz_sewv.compat.lv.LvCompat.catalogIds()) {
            if (!out.contains(id)) out.add(id);
        }
        out.sort(String::compareTo);
        return out;
    }

    private static List<String> scanInternal(boolean applyEngineFilter) {
        List<String> out = new ArrayList<>();

        for (EntityType<?> type : ForgeRegistries.ENTITY_TYPES) {
            ResourceLocation id = ForgeRegistries.ENTITY_TYPES.getKey(type);
            if (id == null) continue;
            try {
                if (!isVehicleType(type)) continue;
                EngineType engine = engineTypeOf(type);
                if (applyEngineFilter && engine == EngineType.EMPTY) continue;
                out.add(id.toString());
            } catch (Throwable ignored) {
                // Malformed registry entry — skip.
            }
        }

        out.sort(String::compareTo);
        return out;
    }

    /** Whether {@code id} names a registered vehicle type. The target stack keeps these out of Excluded. */
    public static boolean isVehicleId(String id) {
        ResourceLocation rl = ResourceLocation.tryParse(id);
        if (rl == null || !ForgeRegistries.ENTITY_TYPES.containsKey(rl)) return false;
        EntityType<?> type = ForgeRegistries.ENTITY_TYPES.getValue(rl);
        return type != null && isVehicleType(type);
    }

    /**
     * {@link VehicleEntity} assignable from the factory base class, or SBW {@link VehicleData} knows
     * the type (covers odd Forge registrations where {@code getBaseClass()} is too generic).
     */
    private static boolean isVehicleType(EntityType<?> type) {
        try {
            if (VehicleEntity.class.isAssignableFrom(type.getBaseClass())) return true;
        } catch (Throwable ignored) {
            // getBaseClass() can throw on malformed registry entries — fall through to datapack probe.
        }
        try {
            // getDefault never throws for an unknown id, it hands back blank data with this flag set.
            return !VehicleData.getDefault(type).isDefaultData;
        } catch (Throwable ignored) {
            return false;
        }
    }

    /**
     * The engine class of a registered entity type ({@code WHEEL}, {@code HELICOPTER}, ...), or null when
     * the id is not registered or SBW has no vehicle data for it. The pool editor uses it to flag an id
     * sitting in the wrong class of pool.
     */
    @Nullable
    public static EngineType engineOf(ResourceLocation id) {
        try {
            EntityType<?> type = ForgeRegistries.ENTITY_TYPES.containsKey(id) ? ForgeRegistries.ENTITY_TYPES.getValue(id) : null;
            return type == null ? null : engineTypeOf(type);
        } catch (Throwable ignored) {
            return null;
        }
    }

    @Nullable
    private static EngineType engineTypeOf(EntityType<?> type) {
        return VehicleData.getDefault(type).getEngineType();
    }
}
