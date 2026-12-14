package com.neoalive.tacz_sewv.entity.ai.support;

import javax.annotation.Nullable;

import com.atsuishio.superbwarfare.entity.vehicle.base.VehicleEntity;
import net.nekoyuni.SimpleEnemyMod.entity.unit.AbstractUnit;

import com.neoalive.tacz_sewv.compat.boarding.BoardingMotion;
import com.neoalive.tacz_sewv.compat.ia.IaCompat;

/**
 * When a unit boards with an animation. It needs interactive_animation and Superb Warfare: Boarding (the
 * motion and the clips are that mod's, so units match players), a hull standing still and a player close
 * enough to see it. Anything else is the plain mount.
 */
public final class BoardingPlanner {

    /** A player must be this close to the hull for a scene to be worth playing. */
    public static final double VIEW_RADIUS = 64.0;
    /** Faster than this (blocks per tick) and the hull is not something anyone climbs onto. */
    private static final double STILL_SPEED = 0.08;

    /** Why the last {@link #plan} answered null. Server thread. */
    private static String refusal = "";

    private BoardingPlanner() {}

    @Nullable
    public static BoardingMotion.Plan plan(AbstractUnit unit, VehicleEntity hull) {
        if (!IaCompat.boardingAvailable()) return refuse("interactive_animation or superbwarfare_boarding missing");
        if (hull.isInWater()) return refuse("hull in water");
        if (hull.getDeltaMovement().horizontalDistance() > STILL_SPEED) return refuse("hull moving");
        if (hull.level().getNearestPlayer(hull, VIEW_RADIUS) == null) return refuse("no player within 64");
        BoardingMotion.Plan plan = BoardingMotion.plan(hull, unit);
        return plan != null ? plan : refuse(BoardingMotion.lastRefusal());
    }

    public static String lastRefusal() {
        return refusal;
    }

    @Nullable
    private static BoardingMotion.Plan refuse(String why) {
        refusal = why;
        return null;
    }
}
