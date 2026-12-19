package com.neoalive.tacz_sewv.entity.ai.core;

import com.atsuishio.superbwarfare.data.vehicle.subdata.EngineInfo;
import com.atsuishio.superbwarfare.entity.vehicle.base.VehicleEntity;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.Vec3;

/** Planar prediction of surge, sway and yaw from the hull's current momentum and helm inputs. */
record ShipMotion(double ahead, double astern, double increment, double decrement, double steering,
                  double drag, double motorScale) {

    record Control(int gear, int rudder, int duty) {
        static final Control COAST = new Control(0, 0, 1);

        int gearAt(long tick) {
            return Math.floorMod(tick, duty) == 0 ? gear : 0;
        }
    }

    record State(double x, double z, double yaw, double vx, double vz, double power, double rudder,
                 int held) {}

    static ShipMotion of(Entity hull) {
        if (hull instanceof VehicleEntity vehicle && vehicle.getEngineInfo() instanceof EngineInfo.Ship engine) {
            return new ShipMotion(Math.abs(engine.getMaxForwardSpeedRate()),
                    Math.abs(engine.getMaxBackwardSpeedRate()), engine.getIncrement(), engine.getDecrement(),
                    engine.getSteeringSpeed(), 0.82, vehicle.getMainEngineDamaged() ? 0.875 : 1);
        }
        // Foreign boats expose controls but may not expose an engine model.
        return new ShipMotion(1, 0.55, 0.055, 0.085, 0.75, 0.87, 1);
    }

    State observe(Entity hull) {
        double yaw = Math.toRadians(hull.getYRot());
        Vec3 velocity = hull.getDeltaMovement();
        if (hull instanceof VehicleEntity vehicle) {
            return new State(hull.getX(), hull.getZ(), yaw, velocity.x, velocity.z,
                    vehicle.getPower(), vehicle.getDeltaRot(), vehicle.getHoldTick());
        }
        double surge = -velocity.x * Math.sin(yaw) + velocity.z * Math.cos(yaw);
        double power = Math.copySign(Math.min(1, Math.sqrt(Math.abs(surge) / 0.5)), surge);
        double yawRate = Math.IEEEremainder(yaw - Math.toRadians(hull.yRotO), Math.PI * 2);
        double rudder = -Math.toDegrees(yawRate) / (20 * Math.max(0.05, velocity.horizontalDistance()));
        return new State(hull.getX(), hull.getZ(), yaw, velocity.x, velocity.z, power,
                power < 0 ? -rudder : rudder, 0);
    }

    State advance(State state, Control control, long tick) {
        double power = state.power;
        int gear = control.gearAt(tick);
        double available = Math.max(0, 1 - Math.abs(power) / 1.02);
        if (gear > 0) power = Math.min(1, power + increment * (power < 0 ? 2 : 1) * available);
        if (gear < 0) power = Math.max(-1, power - decrement * (power > 0 ? 4 : 1) * available);
        if (gear == 0) power *= 0.97;
        if (control.rudder != 0) power *= 0.98;
        power *= motorScale;

        double fx = -Math.sin(state.yaw);
        double fz = Math.cos(state.yaw);
        double surge = (state.vx * fx + state.vz * fz) * drag * 1.04;
        double sway = (state.vx * fz - state.vz * fx) * drag;
        double speed = Math.hypot(surge, sway);
        int held = control.rudder == 0 ? 0 : Math.min(40, state.held + 1);
        double rudder = (state.rudder + control.rudder * steering * 0.03 * held)
                * Math.max(0.1, 0.78 - 0.25 * speed);
        double yaw = state.yaw - Math.toRadians(20 * speed * rudder * (power > 0 ? 1 : -1));
        double thrust = 0.11 * (power >= 0 ? ahead : astern) * power * Math.min(1, Math.abs(power));
        double vx = surge * fx + sway * fz - thrust * Math.sin(yaw);
        double vz = surge * fz - sway * fx + thrust * Math.cos(yaw);
        return new State(state.x + vx, state.z + vz, yaw, vx, vz, power, rudder, held);
    }

    double driftDistance(State state) {
        double speed = Math.hypot(state.vx, state.vz);
        return speed / (1 - drag) + Math.abs(state.power) * Math.max(ahead, astern) * 9;
    }
}
