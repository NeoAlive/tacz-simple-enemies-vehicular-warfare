package com.neoalive.tacz_sewv.entity.ai.support;

import java.util.HashMap;
import java.util.Map;

import com.atsuishio.superbwarfare.entity.vehicle.base.VehicleEntity;

/**
 * Quick Unload on a hull an AI drives: the driver's own goal halts and puts the cargo out through
 * {@link DismountSequence}, so this only holds the request until it does. Transient and keyed by entity id, like
 * every order here that names an entity; a request nobody takes up runs out.
 */
public final class UnloadOrders {

    public static final long EXPIRE_TICKS = 200;

    private static final Map<Integer, Long> PENDING = new HashMap<>();

    private UnloadOrders() {}

    public static void request(VehicleEntity hull) {
        PENDING.put(hull.getId(), hull.level().getGameTime() + EXPIRE_TICKS);
    }

    public static boolean pending(VehicleEntity hull) {
        Long until = PENDING.get(hull.getId());
        if (until == null) return false;
        if (hull.level().getGameTime() <= until) return true;
        PENDING.remove(hull.getId());
        return false;
    }

    /** Taken up by the driver: true once, for the request it found. */
    public static boolean take(VehicleEntity hull) {
        if (!pending(hull)) return false;
        PENDING.remove(hull.getId());
        return true;
    }
}
