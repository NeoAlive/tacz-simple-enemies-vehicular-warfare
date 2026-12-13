package com.neoalive.tacz_sewv.entity.ai.plane;

import javax.annotation.Nullable;

import com.atsuishio.superbwarfare.entity.vehicle.base.VehicleEntity;
import net.minecraft.world.phys.Vec3;

/**
 * Aim assist for a fixed aircraft gun: while {@link #run} is on the stack, that hull's
 * {@code getShootVec} answers the given direction, so the round leaves along the line to the aim
 * point rather than the barrel. Server thread only; a shot SBW queues for later (ShootDelayTime,
 * no aircraft gun uses one) fires along the barrel.
 */
public final class ShotSteer {

    @Nullable
    private static VehicleEntity hull;
    @Nullable
    private static Vec3 dir;

    private ShotSteer() {}

    public static <T> T run(VehicleEntity vehicle, Vec3 direction, java.util.function.Supplier<T> shot) {
        hull = vehicle;
        dir = direction.normalize();
        try {
            return shot.get();
        } finally {
            hull = null;
            dir = null;
        }
    }

    @Nullable
    public static Vec3 override(VehicleEntity vehicle) {
        return vehicle == hull ? dir : null;
    }
}
