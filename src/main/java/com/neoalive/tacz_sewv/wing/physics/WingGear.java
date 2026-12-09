package com.neoalive.tacz_sewv.wing.physics;

import org.joml.Vector3d;

/**
 * Wheels: three contact points (nose or tail wheel, two mains) on a flat ground plane at
 * {@code env.groundY}. Each is a penalty spring and damper, critically damped for a small static
 * deflection, with rolling, braking and lateral tyre friction in the ground plane. The nose wheel
 * steers; a tail wheel steers too (a steerable tailwheel). Differential braking on the mains pivots
 * the aircraft about a locked wheel, which is how a real one turns round on a narrow strip.
 *
 * <p>All contact points sit at {@code y = 0} in the body frame, the bottom of the hull's box, so the
 * rest pose is level for every class and matches SBW's parked visuals. A gear that is not down
 * turns the same points into skids: a belly landing.
 *
 * <p>Friction is saturated linearly below {@link #SLIP} m/s rather than as a hard sign, so a wheel
 * at rest feels no force at all and nothing chatters at the sub-step.
 */
public final class WingGear {

    /** Static deflection the springs are tuned for, m. */
    static final double DEFLECTION = 0.05;
    /** Slip speed at which friction saturates, m/s. */
    static final double SLIP = 0.1;
    /** Skid friction of a belly contact. */
    static final double BELLY_FRICTION = 0.5;
    /** Gear position above which the wheels carry the aircraft. */
    static final double GEAR_CARRIES = 0.5;

    private final WingAirframe af;
    /** Body-frame contact points: nose/tail, port main, starboard main. */
    private final double[][] wheels;
    private final double k, c;

    private final Vector3d rw = new Vector3d();
    private final Vector3d ww = new Vector3d();
    private final Vector3d vc = new Vector3d();
    private final Vector3d dir = new Vector3d();
    private final Vector3d lat = new Vector3d();
    private final Vector3d f = new Vector3d();
    private final Vector3d tq = new Vector3d();

    public WingGear(WingAirframe af, double g) {
        this.af = af;
        double front = af.wheelbase * (1.0 - af.mainFraction), back = af.wheelbase * af.mainFraction;
        double half = 0.5 * af.track;
        if (af.tailWheel) {
            this.wheels = new double[][] {{0.0, 0.0, -front}, {half, 0.0, back}, {-half, 0.0, back}};
        } else {
            this.wheels = new double[][] {{0.0, 0.0, front}, {half, 0.0, -back}, {-half, 0.0, -back}};
        }
        double kTotal = af.mass * g / DEFLECTION;
        this.k = kTotal / 3.0;
        this.c = 2.0 * StrictMath.sqrt(kTotal * af.mass) / 3.0;
    }

    /** Steering angle available at ground speed {@code v}, rad. */
    public static double steerLimit(WingAirframe af, double v) {
        double fade = Math.max(0.0, Math.min(1.0, v / af.steerFadeSpeed));
        return af.steerMax + (StrictMath.toRadians(5.0) - af.steerMax) * fade;
    }

    /**
     * Add the ground's force (world frame) and moment (world frame, about {@code s.p}) for this
     * sub-step, and update the weight-on-wheels observables and the touchdown record.
     */
    void contact(WingState s, WingControl u, WingEnv env, Vector3d forceWorld, Vector3d torqueWorld) {
        double ground = env.groundY();
        int wow = 0;
        if (Double.isFinite(ground)) {
            boolean wheelsCarry = s.gear >= GEAR_CARRIES;
            s.q.transform(ww.set(s.w));
            double vg = StrictMath.sqrt(s.v.x * s.v.x + s.v.z * s.v.z);
            double delta = clamp(u.steer, -1.0, 1.0) * steerLimit(af, vg);
            for (int i = 0; i < 3; i++) {
                double[] b = wheels[i];
                s.q.transform(rw.set(b[0], b[1], b[2]));
                double depth = ground - (s.p.y + rw.y);
                if (depth <= 0.0) continue;
                vc.set(ww).cross(rw).add(s.v);
                double n = Math.max(0.0, k * depth - c * vc.y);
                if (n <= 0.0) continue;
                wow |= 1 << i;
                // Rolling direction: the steered wheel turns its frame, the mains do not.
                double d = i == 0 && wheelsCarry ? (af.tailWheel ? -delta : delta) : 0.0;
                s.q.transform(dir.set(-StrictMath.sin(d), 0.0, StrictMath.cos(d)));
                s.q.transform(lat.set(StrictMath.cos(d), 0.0, StrictMath.sin(d)));
                flatten(dir);
                flatten(lat);
                double muL, muT;
                if (wheelsCarry) {
                    double brake = i == 1 ? u.brakeL : i == 2 ? u.brakeR : 0.0;
                    muL = af.rollFriction + af.brakeFriction * clamp(brake, 0.0, 1.0);
                    muT = i == 0 && u.caster ? 0.0 : af.lateralFriction;
                } else {
                    muL = muT = BELLY_FRICTION;
                }
                double vl = vc.dot(dir), vt = vc.dot(lat);
                f.set(0.0, n, 0.0)
                        .fma(-muL * n * sat(vl), dir)
                        .fma(-muT * n * sat(vt), lat);
                forceWorld.add(f);
                torqueWorld.add(tq.set(rw).cross(f));
            }
        }
        if (s.wow == 0 && wow != 0) {
            s.touchdowns++;
            s.tdSink = -s.v.y;
            s.tdPitch = pitch(s);
            s.tdRoll = roll(s);
            s.tdGear = s.gear;
        }
        s.wow = wow;
    }

    private static void flatten(Vector3d v) {
        v.y = 0.0;
        double len = v.length();
        if (len > 1.0E-9) v.div(len);
    }

    private static double sat(double v) {
        return clamp(v / SLIP, -1.0, 1.0);
    }

    private static double clamp(double x, double lo, double hi) {
        return x < lo ? lo : (x > hi ? hi : x);
    }

    /** Nose-up pitch of the body, rad. */
    public static double pitch(WingState s) {
        Vector3d fwd = s.q.transform(new Vector3d(0.0, 0.0, 1.0));
        return StrictMath.asin(clamp(fwd.y, -1.0, 1.0));
    }

    /** Bank angle, rad, positive right wing down. */
    public static double roll(WingState s) {
        Vector3d left = s.q.transform(new Vector3d(1.0, 0.0, 0.0));
        Vector3d up = s.q.transform(new Vector3d(0.0, 1.0, 0.0));
        return StrictMath.atan2(left.y, up.y);
    }

    /** What a contact did to the hull. */
    public enum Verdict { CLEAN, HARD, BELLY }

    /**
     * Judge the last touchdown by SBW's own rules for an aircraft (gear locked, roll at most 20,
     * pitch at most 30 degrees) plus a sink limit, since SBW's strike never sees our contacts.
     */
    public static Verdict judge(WingAirframe af, WingState s) {
        if (s.tdGear < 0.85) return Verdict.BELLY;
        if (s.tdSink > af.maxSink || Math.abs(s.tdRoll) > StrictMath.toRadians(20.0)
                || Math.abs(s.tdPitch) > StrictMath.toRadians(30.0)) {
            return Verdict.HARD;
        }
        return Verdict.CLEAN;
    }

    /** Fraction of the weight the mains carry at rest. */
    static double mainShare(WingAirframe af) {
        return 1.0 - af.mainFraction;
    }

    /**
     * Ground roll from rest to {@code vTo} at full throttle, level attitude, brakes off, m. The
     * planners size a departure with it; W14 pins it against the sim.
     */
    public static double groundRoll(WingAirframe af, double g, double rho, double flap, double vTo) {
        double v = 0.0, x = 0.0, dt = 0.02;
        double cl = AeroModel.cl(af, 0.0, flap), cd = AeroModel.cd(af, 0.0, flap, 1.0, 0.0, false);
        double weight = af.mass * g;
        for (int i = 0; i < 20000 && v < vTo; i++) {
            double q = 0.5 * rho * v * v * af.area;
            double n = Math.max(0.0, weight - q * cl);
            double a = (Propulsion.maxThrust(af, v) - q * cd - af.rollFriction * n) / af.mass;
            if (a <= 1.0E-3) return Double.POSITIVE_INFINITY;
            v += a * dt;
            x += v * dt;
        }
        return x;
    }

    /** Liftoff comes this much past rotation speed: the wing has to lift the weight off the mains. */
    public static final double LIFTOFF_FACTOR = 1.25;

    /**
     * Liftoff speed with takeoff flaps: past rotation speed by {@link #LIFTOFF_FACTOR}, and never
     * before the wing at the attitude the wheels allow carries the weight. A tricycle rotates to its
     * rotation pitch; a tail dragger stands level here (the hull's parked pose), so it lifts off level.
     */
    public static double liftoffSpeed(WingAirframe af, double g, double rho) {
        double pitch = af.tailWheel ? 0.0 : af.rotatePitch;
        double cl = AeroModel.cl(af, pitch, af.flapTakeoff);
        double lift = cl > 1.0E-6 ? StrictMath.sqrt(2.0 * af.mass * g / (rho * af.area * cl)) : Double.POSITIVE_INFINITY;
        return Math.max(LIFTOFF_FACTOR * af.vRotate, lift);
    }

    /** Roll to liftoff with takeoff flaps, m: what a departure must have room for. */
    public static double liftoffRoll(WingAirframe af, double g, double rho) {
        return groundRoll(af, g, rho, af.flapTakeoff, liftoffSpeed(af, g, rho));
    }

    /**
     * Distance to stop from {@code v0} with full wheel brakes, idle, level, flaps {@code flap}, the
     * airbrake out and {@code reverse} of the class's reverse thrust, m.
     */
    public static double stopDistance(WingAirframe af, double g, double rho, double v0, double flap,
                                      double reverse) {
        double v = v0, x = 0.0, dt = 0.02;
        double cl = AeroModel.cl(af, 0.0, flap), cd = AeroModel.cd(af, 0.0, flap, 1.0, 1.0, false);
        double weight = af.mass * g;
        double mu = af.rollFriction + af.brakeFriction * mainShare(af);
        for (int i = 0; i < 20000 && v > 0.2; i++) {
            double q = 0.5 * rho * v * v * af.area;
            double n = Math.max(0.0, weight - q * cl);
            double a = (q * cd + mu * n + reverse * af.reverseThrust * af.staticThrust) / af.mass;
            v -= a * dt;
            x += v * dt;
        }
        return x;
    }
}
