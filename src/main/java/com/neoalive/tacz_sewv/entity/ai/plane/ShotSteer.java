package com.neoalive.tacz_sewv.entity.ai.plane;

import java.util.Map;
import java.util.WeakHashMap;

import javax.annotation.Nullable;

import com.atsuishio.superbwarfare.entity.vehicle.base.VehicleEntity;
import net.minecraft.world.phys.Vec3;

/**
 * Aim assist for a fixed aircraft gun: a shot armed here leaves along the line to its aim point
 * rather than down the barrel. SBW never reads the direction inside {@code vehicleShoot}: it queues
 * the round and reads it at the end of the server tick, so the entry has to stay up for the rest of
 * the tick it was armed in. Server thread only.
 */
public final class ShotSteer {

    /** No entity in here: the shooter rides the hull, and holding it would pin the weak key. */
    private record Shot(int seat, String weapon, Vec3 aim, long tick) {}

    private static final Map<VehicleEntity, Shot> ARMED = new WeakHashMap<>();

    private ShotSteer() {}

    public static void arm(VehicleEntity hull, int seat, String weapon, Vec3 aim) {
        ARMED.put(hull, new Shot(seat, weapon, aim, hull.level().getGameTime()));
    }

    public static void disarm(VehicleEntity hull) {
        ARMED.remove(hull);
    }

    @Nullable
    public static Vec3 aim(VehicleEntity hull, int seat) {
        Shot shot = live(hull);
        return shot != null && shot.seat() == seat ? shot.aim() : null;
    }

    @Nullable
    public static Vec3 aim(VehicleEntity hull, String weapon) {
        Shot shot = live(hull);
        return shot != null && shot.weapon().equals(weapon) ? shot.aim() : null;
    }

    @Nullable
    private static Shot live(VehicleEntity hull) {
        // The client copy of a hull equals the server one by id, and reads from another thread.
        if (hull.level().isClientSide()) return null;
        Shot shot = ARMED.get(hull);
        return shot != null && shot.tick() == hull.level().getGameTime() ? shot : null;
    }
}
