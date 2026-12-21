package com.neoalive.tacz_sewv.flight;

import com.atsuishio.superbwarfare.api.physics.VehiclePhysicsRegistry;
import com.atsuishio.superbwarfare.data.vehicle.DefaultVehicleData;
import com.atsuishio.superbwarfare.data.vehicle.subdata.EngineType;
import com.atsuishio.superbwarfare.entity.vehicle.base.VehicleEntity;
import net.nekoyuni.SimpleEnemyMod.entity.unit.AbstractUnit;

import com.neoalive.tacz_sewv.compat.NeoArmsCarrierAccess;
import com.neoalive.tacz_sewv.compat.NeoArmsCompat;
import com.neoalive.tacz_sewv.entity.ai.support.DroneControl;
import com.neoalive.tacz_sewv.entity.ai.support.DroneFlight;
import com.neoalive.tacz_sewv.heli.HeliFlight;
import com.neoalive.tacz_sewv.heli.IFlightDynamics;
import com.neoalive.tacz_sewv.wing.WingFlight;

/**
 * The one seam between SBW's rigid body physics and our own flight models. A hull we fly is
 * refused by the admission predicate, so SBW drops its body and skips its engine, and
 * {@link #tick} runs ours at the point where SBW would have run its own.
 */
public final class FlightHook {

    /** A client treats a hull as server flown while roll packets are this fresh. */
    private static final long CLIENT_OWNERSHIP_TICKS = 40;
    /** Share of the remaining tilt a parked aircraft loses each tick. */
    private static final float PARKED_LEVEL = 0.2F;

    private FlightHook() {}

    public static void register() {
        VehiclePhysicsRegistry.registerAdmissionPredicate(FlightHook::admits);
    }

    /** True when SBW's physics may own the hull. Asked every tick on both sides. */
    private static boolean admits(VehicleEntity hull, DefaultVehicleData data) {
        if (NeoArmsCompat.present() && NeoArmsCarrierAccess.isDeckParked(hull)) return false;
        EngineType type = data.getEngineType();
        boolean client = hull.level().isClientSide();
        if (type == EngineType.HELICOPTER) return client ? !unitFlown(hull) : !HeliFlight.owns(hull);
        if (type == EngineType.AIRCRAFT) {
            return client ? !(unitFlown(hull) && freshMark(hull)) : !(WingFlight.enabled() && WingFlight.owns(hull));
        }
        if (type == EngineType.DRONE || type == EngineType.FPV_DRONE) {
            return client ? !freshMark(hull) : !DroneControl.isAiOwned(hull);
        }
        return true;
    }

    /** Both sides, every tick, before SBW moves the hull. */
    public static void tick(VehicleEntity hull) {
        IFlightDynamics fd = (IFlightDynamics) hull;
        DefaultVehicleData data = hull.computed();
        EngineType type = data.getEngineType();
        boolean client = hull.level().isClientSide();
        int mode = IFlightDynamics.NONE;
        if (type == EngineType.HELICOPTER) {
            mode = client ? HeliFlight.clientTick(hull) : HeliFlight.serverTick(hull);
        } else if (type == EngineType.AIRCRAFT) {
            mode = client ? WingFlight.clientTick(hull) : WingFlight.serverTick(hull);
        } else if (hull.isDroneEngine()) {
            if (client) mode = freshMark(hull) ? IFlightDynamics.FLYING : IFlightDynamics.NONE;
            else if (DroneControl.isAiOwned(hull)) mode = DroneFlight.serverTick(hull);
        }
        fd.sewv$setFlightMode(mode);
        if (mode == IFlightDynamics.PARKED && !client) hull.levelBodyToward(0.0F, 0.0F, PARKED_LEVEL);
        // SBW keeps the last physics pose after it drops a body, and its transforms prefer it.
        if (hull.getPhysicsRotation() != null && !admits(hull, data)) {
            hull.setPhysicsRotation(null);
            hull.setPhysicsRotationO(null);
        }
    }

    public static boolean freshMark(VehicleEntity hull) {
        long mark = ((IFlightDynamics) hull).sewv$clientRollTime();
        return mark != Long.MIN_VALUE && hull.level().getGameTime() - mark <= CLIENT_OWNERSHIP_TICKS;
    }

    private static boolean unitFlown(VehicleEntity hull) {
        return hull.getFirstPassenger() instanceof AbstractUnit;
    }
}
