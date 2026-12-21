package com.neoalive.tacz_sewv.util;

import com.atsuishio.superbwarfare.entity.vehicle.base.VehicleEntity;
import net.minecraft.world.phys.Vec3;

/** Lays an SBW turret along a direction. SBW reads the pitch off a unit vector, so it is normalized here. */
public final class TurretAim {

    /** SBW reads a blank id as the first turret. */
    public static final String FIRST = "";

    private TurretAim() {}

    public static void lay(VehicleEntity hull, Vec3 direction) {
        lay(hull, direction, FIRST);
    }

    public static void lay(VehicleEntity hull, Vec3 direction, String turretId) {
        double length = direction.length();
        if (!(length > 1.0e-6) || Double.isInfinite(length)) return;
        hull.turretAutoAimFromVector(direction.scale(1.0 / length), turretId);
    }
}
