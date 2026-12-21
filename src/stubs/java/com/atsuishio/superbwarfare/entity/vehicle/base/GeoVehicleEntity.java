package com.atsuishio.superbwarfare.entity.vehicle.base;

import net.minecraft.world.entity.EntityType;
import net.minecraft.world.level.Level;

/**
 * Compile only. SBW 0.8.10 removed this class and FCP 2.0.0 still extends it, so the FCP bridge needs it
 * to compile. Never shipped: with this SBW, FCP 2.0.0 cannot load.
 */
public abstract class GeoVehicleEntity extends VehicleEntity {

    protected GeoVehicleEntity(EntityType<?> type, Level level) {
        super(type, level);
    }
}
