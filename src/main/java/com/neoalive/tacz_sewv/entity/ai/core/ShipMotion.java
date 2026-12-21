package com.neoalive.tacz_sewv.entity.ai.core;

import com.atsuishio.superbwarfare.data.vehicle.subdata.EngineInfo;
import com.atsuishio.superbwarfare.entity.vehicle.base.VehicleEntity;
import com.atsuishio.superbwarfare.physics.VehiclePhysics;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.Vec3;

import com.neoalive.tacz_sewv.util.EngineData;

/** Planar prediction of surge, sway and yaw from the hull's current momentum and helm inputs. */
record ShipMotion(double ahead, double astern, double increment, double decrement, double steering,
                  double drag, double motorScale, double yawMax) {

    // SBW's boat physics (ShipTreeRuntime), per tick: smoothing of the two levers, then how hard the
    // hull is pulled to its target surge, sway and swing.
    private static final double THROTTLE_LAG = 1.0 - Math.exp(-3.2 / 20.0);
    private static final double STEER_LAG = 1.0 - Math.exp(-5.0 / 20.0);
    private static final double SURGE_GAIN = 2.0 / 20.0;
    private static final double SWAY_GAIN = 4.0 / 20.0;
    private static final double SPIN_GAIN = 5.5 / 20.0;
    private static final double MAX_SPIN_STEP = 8.0 / 400.0;

    record Control(int gear, int rudder, int duty) {
        static final Control COAST = new Control(0, 0, 1);

        int gearAt(long tick) {
            return Math.floorMod(tick, duty) == 0 ? gear : 0;
        }
    }

    record State(double x, double z, double yaw, double vx, double vz, double power, double rudder,
                 int held, double spin) {}

    /** A boat under SBW's physics engine: speeds in blocks per tick, {@code yawMax} in radians per tick. */
    static ShipMotion physics(double forwardRate, double backwardRate, double steering, double motorScale) {
        return new ShipMotion(clamp(14.5 * clamp(forwardRate, 0.2, 3), 4, 38) / 20 * motorScale,
                clamp(9 * clamp(backwardRate, 0.2, 3), 2.5, 22) / 20 * motorScale, 0, 0, steering, 0, motorScale,
                Math.toRadians(clamp(58 * clamp(steering / 0.15, 0.3, 3), 20, 140)) / 20);
    }

    private static double clamp(double x, double lo, double hi) {
        return Math.max(lo, Math.min(hi, x));
    }

    static ShipMotion of(Entity hull) {
        if (hull instanceof VehicleEntity vehicle && VehiclePhysics.INSTANCE.isManaged(vehicle)) {
            return physics(EngineData.number(vehicle, "MaxForwardSpeedRate", 1.4),
                    EngineData.number(vehicle, "MaxBackwardSpeedRate", 0.8),
                    EngineData.number(vehicle, "SteeringSpeed", 0.15), vehicle.getMainEngineDamaged() ? 0.72 : 1);
        }
        if (hull instanceof VehicleEntity vehicle && vehicle.getEngineInfo() instanceof EngineInfo.Ship engine) {
            return new ShipMotion(Math.abs(engine.getMaxForwardSpeedRate()),
                    Math.abs(engine.getMaxBackwardSpeedRate()), engine.getIncrement(), engine.getDecrement(),
                    engine.getSteeringSpeed(), 0.82, vehicle.getMainEngineDamaged() ? 0.875 : 1, 0);
        }
        // Foreign boats expose controls but may not expose an engine model.
        return new ShipMotion(1, 0.55, 0.055, 0.085, 0.75, 0.87, 1, 0);
    }

    State observe(Entity hull) {
        double yaw = Math.toRadians(hull.getYRot());
        Vec3 velocity = hull.getDeltaMovement();
        if (this.yawMax > 0 && hull instanceof VehicleEntity vehicle) {
            double surge = -velocity.x * Math.sin(yaw) + velocity.z * Math.cos(yaw);
            double spin = Math.toRadians(Mth.wrapDegrees(hull.getYRot() - hull.yRotO));
            return new State(hull.getX(), hull.getZ(), yaw, velocity.x, velocity.z,
                    clamp(surge / (surge < 0 ? this.astern : this.ahead), -1, 1), vehicle.getRudderRot(), 0, spin);
        }
        if (hull instanceof VehicleEntity vehicle) {
            return new State(hull.getX(), hull.getZ(), yaw, velocity.x, velocity.z,
                    vehicle.getPower(), vehicle.getDeltaRot(), vehicle.getHoldTick(), 0);
        }
        double surge = -velocity.x * Math.sin(yaw) + velocity.z * Math.cos(yaw);
        double power = Math.copySign(Math.min(1, Math.sqrt(Math.abs(surge) / 0.5)), surge);
        double yawRate = Math.IEEEremainder(yaw - Math.toRadians(hull.yRotO), Math.PI * 2);
        double rudder = -Math.toDegrees(yawRate) / (20 * Math.max(0.05, velocity.horizontalDistance()));
        return new State(hull.getX(), hull.getZ(), yaw, velocity.x, velocity.z, power,
                power < 0 ? -rudder : rudder, 0, 0);
    }

    /** Here {@code power} is the smoothed throttle and {@code rudder} the smoothed wheel, right positive. */
    private State advancePhysics(State state, int gear, int leftRudder) {
        double throttle = state.power + (gear - state.power) * THROTTLE_LAG;
        double wheel = state.rudder + (-leftRudder - state.rudder) * STEER_LAG;
        double fx = -Math.sin(state.yaw);
        double fz = Math.cos(state.yaw);
        double surge = state.vx * fx + state.vz * fz;
        double sway = state.vx * fz - state.vz * fx;
        double target = throttle * (throttle >= 0 ? this.ahead : this.astern);
        double authority = 0.35 + 0.65 * Math.min(1.15, Math.abs(surge) / Math.max(0.2, this.ahead));
        double sense = surge < -0.05 && throttle < 0 ? -1 : 1;
        surge += clamp((target - surge) * SURGE_GAIN, -28.0 / 400, 32.0 / 400);
        sway -= clamp(sway * SWAY_GAIN, -35.0 / 400, 35.0 / 400);
        double spin = state.spin + clamp((wheel * this.yawMax * authority * sense - state.spin) * SPIN_GAIN,
                -MAX_SPIN_STEP, MAX_SPIN_STEP);
        double vx = surge * fx + sway * fz;
        double vz = surge * fz - sway * fx;
        return new State(state.x + vx, state.z + vz, state.yaw + spin, vx, vz, throttle, wheel, 0, spin);
    }

    State advance(State state, Control control, long tick) {
        if (this.yawMax > 0) return advancePhysics(state, control.gearAt(tick), control.rudder);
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
        return new State(state.x + vx, state.z + vz, yaw, vx, vz, power, rudder, held, 0);
    }

    double driftDistance(State state) {
        double speed = Math.hypot(state.vx, state.vz);
        if (this.yawMax > 0) {
            return speed / SURGE_GAIN + Math.abs(state.power) * Math.max(this.ahead, this.astern) / THROTTLE_LAG;
        }
        return speed / (1 - drag) + Math.abs(state.power) * Math.max(ahead, astern) * 9;
    }
}
