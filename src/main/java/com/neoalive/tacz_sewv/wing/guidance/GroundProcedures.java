package com.neoalive.tacz_sewv.wing.guidance;

import org.joml.Quaterniond;
import org.joml.Vector3d;

import com.neoalive.tacz_sewv.wing.ground.TaxiRoute;
import com.neoalive.tacz_sewv.wing.physics.AeroModel;
import com.neoalive.tacz_sewv.wing.physics.WingAirframe;
import com.neoalive.tacz_sewv.wing.physics.WingGear;
import com.neoalive.tacz_sewv.wing.physics.WingState;

/**
 * The strip procedures up to the climb-out: taxi, holding, pushback, the takeoff roll and the
 * climb-out. Each one that touches the ground also carries its assist, a small bounded correction
 * after each tick, as the formation and aim assists do; the caps are the constants below.
 */
public final class GroundProcedures {

    /** Taxi: cross-track pull toward the route, m per tick, and only below this speed, m/s. */
    static final double TAXI_PULL = 0.05, TAXI_PULL_BELOW = 8.0;
    /** Settling onto a stand or a route's end: m and rad per tick, within this distance, m. */
    static final double SETTLE_STEP = 0.03, SETTLE_YAW = StrictMath.toRadians(1.0), SETTLE_WITHIN = 2.0;
    /** Takeoff roll: cross-track pull toward the centre line, m per tick, below 0.8 Vr. */
    static final double ROLL_PULL = 0.1;
    /** The tug: m and rad per tick. */
    static final double TOW_STEP = 0.1, TOW_YAW = StrictMath.toRadians(1.5);
    /** Largest swing of the nose off the final heading during a tow, rad. */
    static final double TOW_SWING = StrictMath.toRadians(25.0);
    /** A takeoff is rejected once the roll still needed, with this margin, no longer fits the strip left. */
    static final double REJECT_MARGIN = 1.1;
    /** Airborne this long, and climbing, before the gear comes up, s. */
    static final double GEAR_UP_AFTER = 0.5;
    /** The roll hands to the climb-out at this height, m. */
    public static final double ROLL_DONE_AGL = 15.0;
    /** Flaps come in above this height, m. */
    static final double FLAPS_UP_AGL = 60.0;

    private GroundProcedures() {}

    static WingProcedure create(WingProcedureId id, WingAirframe af, double g) {
        return switch (id) {
            case TAXI -> new Taxi(af);
            case HOLD_SHORT, PARKED, LINEUP -> new Hold(id);
            case PUSHBACK -> new Pushback();
            case TAKEOFF_ROLL -> new TakeoffRoll(af, g);
            case CLIMBOUT -> new Climbout(af, g);
            default -> null;
        };
    }

    // --- shared geometry ------------------------------------------------------------------------

    public static double heading(WingState s) {
        Vector3d f = s.q.transform(new Vector3d(0.0, 0.0, 1.0));
        return StrictMath.atan2(f.x, f.z);
    }

    public static void alignForDeparture(WingState s, double heading) {
        s.q.rotationY(heading);
        s.v.zero();
        s.w.zero();
        s.gear = 1;
        s.wow = 7;
    }

    static double groundSpeed(WingState s) {
        double h = heading(s);
        return s.v.x * StrictMath.sin(h) + s.v.z * StrictMath.cos(h);
    }

    static double wrap(double a) {
        while (a > Math.PI) a -= 2.0 * Math.PI;
        while (a < -Math.PI) a += 2.0 * Math.PI;
        return a;
    }

    /** Turn the hull about the vertical by {@code a} rad (heading increases). */
    static void yaw(WingState s, double a) {
        s.q.premul(new Quaterniond().rotationY(a));
        s.v.rotateY(a);
    }

    /** Move the hull {@code step} m toward (x, z) at most, leaving the vertical alone. */
    static double pull(WingState s, double x, double z, double step) {
        double dx = x - s.p.x, dz = z - s.p.z;
        double d = StrictMath.sqrt(dx * dx + dz * dz);
        if (d < 1.0E-9) return 0.0;
        double k = Math.min(step, d) / d;
        s.p.x += dx * k;
        s.p.z += dz * k;
        return d;
    }

    /** Ease the hull onto pose (x, z, h) when close and slow: the replacement for a park pin. */
    static void settle(WingState s, double x, double z, double h) {
        if (Double.isNaN(x) || Double.isNaN(h)) return;
        double dx = x - s.p.x, dz = z - s.p.z;
        if (dx * dx + dz * dz > SETTLE_WITHIN * SETTLE_WITHIN || Math.abs(groundSpeed(s)) > 1.5) return;
        pull(s, x, z, SETTLE_STEP);
        double err = wrap(h - heading(s));
        yaw(s, Math.max(-SETTLE_YAW, Math.min(SETTLE_YAW, err)));
    }

    /** A brakes-on hold where the hull stands. */
    static WingReference hold(double t, WingState s) {
        double h = heading(s);
        Vector3d ahead = new Vector3d(s.p).add(5.0 * StrictMath.sin(h), 0.0, 5.0 * StrictMath.cos(h));
        return WingReference.ground(t, ahead, new Vector3d(), Double.NaN, 0.0);
    }

    // --- procedures -----------------------------------------------------------------------------

    /** Follow the situation's taxi route to its end, at its speeds. */
    static final class Taxi implements WingProcedure {
        private final WingAirframe af;
        private int idx;
        private TaxiRoute route;

        Taxi(WingAirframe af) {
            this.af = af;
        }

        @Override
        public WingProcedureId id() {
            return WingProcedureId.TAXI;
        }

        @Override
        public void begin(WingState s, WingSituation sit, double t) {
            idx = 0;
            route = sit.taxiRoute;
        }

        @Override
        public WingReference refAt(double t, WingState s, WingSituation sit) {
            if (sit.taxiRoute != route) {
                route = sit.taxiRoute;
                idx = 0;
            }
            if (route == null || route.size() == 0) return hold(t, s);
            idx = route.nearest(s.p.x, s.p.z, idx);
            double look = Math.max(3.0, Math.max(1.5 * af.wheelbase, 0.8 * Math.abs(groundSpeed(s))));
            int c = Math.min(route.size() - 1, idx + (int) StrictMath.ceil(look / TaxiRoute.STEP));
            double v = route.speed[idx];
            if (sit.taxiStep > 0) {
                double limit = 20 * sit.taxiStep;
                if (sit.acceleratedTaxi && v >= af.taxiSpeed - 0.01) v = Math.max(v, limit);
                else v = Math.min(v, limit);
            }
            double dEnd = StrictMath.hypot(route.x[route.size() - 1] - s.p.x, route.z[route.size() - 1] - s.p.z);
            if (dEnd < 0.6) v = 0.0;
            Vector3d carrot = new Vector3d(route.x[c], s.p.y, route.z[c]);
            if (c == route.size() - 1 && dEnd < look) {
                // Past the end the carrot runs on along the final heading, so the nose stays on it.
                carrot.add(route.dx[c] * look, 0.0, route.dz[c] * look);
            }
            Vector3d vel = new Vector3d(route.dx[idx] * v, 0.0, route.dz[idx] * v);
            return WingReference.ground(t, carrot, vel, Double.NaN, 0.0);
        }

        @Override
        public boolean isComplete(WingState s, WingSituation sit, double t) {
            if (route == null || route.size() == 0) return true;
            int n = route.size() - 1;
            double yawErr = wrap(StrictMath.atan2(route.dx[n], route.dz[n]) - heading(s));
            return StrictMath.hypot(route.x[n] - s.p.x, route.z[n] - s.p.z) < 0.6 && Math.abs(groundSpeed(s)) < 0.3
                    && Math.abs(yawErr) < StrictMath.toRadians(3.0);
        }

        @Override
        public void assist(WingState s, WingSituation sit) {
            if (route == null || route.size() < 2 || !s.onGround()) return;
            int n = route.size() - 1;
            settle(s, route.x[n], route.z[n], StrictMath.atan2(route.dx[n], route.dz[n]));
            if (Math.abs(groundSpeed(s)) > TAXI_PULL_BELOW) return;
            int i = route.nearest(s.p.x, s.p.z, idx);
            // Toward the route line only: the component across the route's direction.
            double ex = route.x[i] - s.p.x, ez = route.z[i] - s.p.z;
            double across = -ex * route.dz[i] + ez * route.dx[i];
            double step = Math.min(TAXI_PULL, 0.1 * Math.abs(across));
            double sign = Math.signum(across);
            s.p.x += -route.dz[i] * step * sign;
            s.p.z += route.dx[i] * step * sign;
        }

        @Override
        public boolean gearDown() {
            return true;
        }

        @Override
        public Guard guard() {
            return Guard.OFF;
        }

        @Override
        public boolean inFence() {
            return false;
        }
    }

    /** Brakes on where it stands: holding short, lined up, or parked (settling onto its stand). */
    static final class Hold implements WingProcedure {
        private final WingProcedureId id;

        Hold(WingProcedureId id) {
            this.id = id;
        }

        @Override
        public WingProcedureId id() {
            return id;
        }

        @Override
        public void begin(WingState s, WingSituation sit, double t) {}

        @Override
        public WingReference refAt(double t, WingState s, WingSituation sit) {
            return hold(t, s);
        }

        @Override
        public boolean isComplete(WingState s, WingSituation sit, double t) {
            return false;
        }

        @Override
        public void assist(WingState s, WingSituation sit) {
            if (id == WingProcedureId.PARKED && s.onGround()) settle(s, sit.standX, sit.standZ, sit.standHeading);
            if (id == WingProcedureId.LINEUP && s.onGround()) settle(s, sit.lineupX, sit.lineupZ, sit.lineupHeading);
        }

        @Override
        public boolean gearDown() {
            return true;
        }

        @Override
        public Guard guard() {
            return Guard.OFF;
        }

        @Override
        public boolean inFence() {
            return false;
        }
    }

    /** A tug pushes the hull back off its stand onto the lineup: the assist is the tug. */
    static final class Pushback implements WingProcedure {
        @Override
        public WingProcedureId id() {
            return WingProcedureId.PUSHBACK;
        }

        /** Where the tow started and how far it has to go, for the nose's swing. */
        private double d0 = Double.NaN, swing;

        @Override
        public void begin(WingState s, WingSituation sit, double t) {
            d0 = Double.NaN;
        }

        @Override
        public WingReference refAt(double t, WingState s, WingSituation sit) {
            return WingReference.tow(t, s.p);
        }

        @Override
        public boolean isComplete(WingState s, WingSituation sit, double t) {
            return StrictMath.hypot(sit.lineupX - s.p.x, sit.lineupZ - s.p.z) < 0.3
                    && Math.abs(wrap(sit.lineupHeading - heading(s))) < StrictMath.toRadians(2.0);
        }

        @Override
        public void assist(WingState s, WingSituation sit) {
            if (Double.isNaN(sit.lineupX)) return;
            double before = s.p.distance(sit.lineupX, s.p.y, sit.lineupZ);
            if (Double.isNaN(d0)) {
                d0 = Math.max(before, 1.0E-6);
                // The tug leads the nose toward the side it is going to, then straightens it.
                double h = sit.lineupHeading;
                double lat = (sit.lineupX - s.p.x) * -StrictMath.cos(h) + (sit.lineupZ - s.p.z) * StrictMath.sin(h);
                swing = -Math.signum(lat) * Math.min(TOW_SWING, StrictMath.atan2(Math.abs(lat), d0));
            }
            double progress = Math.max(0.0, Math.min(1.0, 1.0 - before / d0));
            double want = sit.lineupHeading + swing * StrictMath.sin(Math.PI * progress);
            double yawErr = wrap(want - heading(s));
            double px = s.p.x, pz = s.p.z;
            pull(s, sit.lineupX, sit.lineupZ, sit.taxiStep > 0 ? sit.taxiStep : TOW_STEP);
            yaw(s, Math.max(-TOW_YAW, Math.min(TOW_YAW, yawErr)));
            s.v.set((s.p.x - px) * 20.0, s.v.y, (s.p.z - pz) * 20.0);
            s.w.zero();
            if (before < 1.0E-6) s.v.set(0.0, s.v.y, 0.0);
        }

        @Override
        public boolean gearDown() {
            return true;
        }

        @Override
        public Guard guard() {
            return Guard.OFF;
        }

        @Override
        public boolean inFence() {
            return false;
        }
    }

    /** Full power down the centre line from the lineup, rotate at Vr, lift off, gear up on a positive climb. */
    static final class TakeoffRoll implements WingProcedure {
        private final WingAirframe af;
        private final double vClimb, lof, vLof;
        private double ox, oz, dx, dz;
        private double liftoffAt = Double.NaN, lastContact = Double.NaN;
        private double prevT = Double.NaN, prevV, accel;
        private boolean rotating;
        private boolean rejected;
        private boolean gearUp;

        TakeoffRoll(WingAirframe af, double g) {
            this.af = af;
            double vs = AeroModel.stallSpeed(af, g, WingAirframe.RHO0, af.flapTakeoff);
            this.vClimb = Math.max(1.3 * vs, 1.1 * af.vRotate);
            this.lof = WingGear.liftoffRoll(af, g, WingAirframe.RHO0);
            this.vLof = WingGear.liftoffSpeed(af, g, WingAirframe.RHO0);
        }

        @Override
        public WingProcedureId id() {
            return WingProcedureId.TAKEOFF_ROLL;
        }

        @Override
        public boolean sticky() {
            return true;
        }

        @Override
        public void begin(WingState s, WingSituation sit, double t) {
            ox = Double.isNaN(sit.lineupX) ? s.p.x : sit.lineupX;
            oz = Double.isNaN(sit.lineupZ) ? s.p.z : sit.lineupZ;
            double h = Double.isNaN(sit.lineupHeading) ? heading(s) : sit.lineupHeading;
            dx = StrictMath.sin(h);
            dz = StrictMath.cos(h);
            if (sit.runway != null && sit.wheels && s.v.length() < 2) alignForDeparture(s, h);
            liftoffAt = Double.NaN;
            lastContact = t;
            prevT = Double.NaN;
            accel = 0.0;
            rotating = false;
            rejected = false;
            gearUp = false;
        }

        private double along(WingState s) {
            return (s.p.x - ox) * dx + (s.p.z - oz) * dz;
        }

        @Override
        public WingReference refAt(double t, WingState s, WingSituation sit) {
            double a = along(s);
            double vg = groundSpeed(s);
            if (s.onGround()) lastContact = t;
            // Flying once the wheels have been clear a moment at flying speed; a bounce stays a roll.
            boolean flying = t - lastContact > 0.3 && vg > 0.95 * vLof;
            if (!flying) {
                liftoffAt = Double.NaN;
                // Still needed to lift off, at roughly constant acceleration, against what is left.
                double left = sit.runwayRemaining(s.p.x, s.p.z, dx, dz);
                double need = lof * Math.max(0.0, 1.0 - (vg * vg) / (vLof * vLof));
                if (!rejected && vg < af.vRotate && REJECT_MARGIN * need > left) rejected = true;
                double look = Math.max(15.0, 1.5 * Math.abs(vg));
                Vector3d carrot = new Vector3d(ox + dx * (a + look), s.p.y, oz + dz * (a + look));
                if (rejected) {
                    return WingReference.ground(t, carrot, new Vector3d(), Double.NaN, 1.0);
                }
                Vector3d vel = new Vector3d(dx * af.vMax, 0.0, dz * af.vMax);
                // Rotate early enough to reach the rotation pitch as the speed reaches liftoff.
                if (Double.isNaN(prevT) || t > prevT + 1.0E-9) {
                    if (!Double.isNaN(prevT)) accel += 0.2 * ((vg - prevV) / (t - prevT) - accel);
                    prevT = t;
                    prevV = vg;
                }
                double lead = Math.max(0.0, accel) * af.rotatePitch
                        / com.neoalive.tacz_sewv.wing.control.GroundController.ROTATE_RATE;
                if (vg >= Math.max(0.85 * af.vRotate, Math.min(af.vRotate, vLof - lead))) rotating = true;
                double pitch = af.tailWheel ? 0.0 : rotating ? af.rotatePitch : Double.NaN;
                return WingReference.ground(t, carrot, vel, pitch, 0.0);
            }
            if (Double.isNaN(liftoffAt)) liftoffAt = t;
            if (!gearUp && t - liftoffAt > GEAR_UP_AFTER && s.v.y > 1.0) gearUp = true;
            Vector3d p = new Vector3d(ox + dx * a, s.p.y + 20.0, oz + dz * a);
            Vector3d vel = new Vector3d(dx * vClimb, 0.15 * vClimb, dz * vClimb);
            return WingReference.flypath(t, p, vel, new Vector3d());
        }

        @Override
        public boolean isComplete(WingState s, WingSituation sit, double t) {
            if (rejected) return s.onGround() && Math.abs(groundSpeed(s)) < 0.3;
            return !s.onGround() && s.p.y - sit.groundBelow >= ROLL_DONE_AGL;
        }

        public boolean rejected() {
            return rejected;
        }

        @Override
        public void assist(WingState s, WingSituation sit) {
            if (!s.onGround() || groundSpeed(s) > 0.8 * af.vRotate) return;
            double a = along(s);
            pull(s, ox + dx * a, oz + dz * a, ROLL_PULL);
        }

        @Override
        public boolean gearDown() {
            return !gearUp;
        }

        @Override
        public double flap() {
            return af.flapTakeoff;
        }

        @Override
        public double brake() {
            return rejected ? 1.0 : 0.0;
        }

        @Override
        public Guard guard() {
            return Guard.OFF;
        }

        @Override
        public boolean inFence() {
            return false;
        }
    }

    /** Straight out on the departure heading at climb speed, flaps in above 60 m, toward cruise height. */
    static final class Climbout implements WingProcedure {
        private final WingAirframe af;
        private final double vClimb;
        private double dx, dz;

        Climbout(WingAirframe af, double g) {
            this.af = af;
            this.vClimb = Math.max(1.4 * AeroModel.stallSpeed(af, g, WingAirframe.RHO0, 0.0), 1.15 * af.vRotate);
        }

        @Override
        public WingProcedureId id() {
            return WingProcedureId.CLIMBOUT;
        }

        @Override
        public void begin(WingState s, WingSituation sit, double t) {
            double h = Double.isNaN(sit.lineupHeading) ? heading(s) : sit.lineupHeading;
            dx = StrictMath.sin(h);
            dz = StrictMath.cos(h);
        }

        @Override
        public WingReference refAt(double t, WingState s, WingSituation sit) {
            double top = Double.isNaN(sit.cruiseY) ? s.p.y + 30.0 : sit.cruiseY;
            double y = Math.min(s.p.y + 30.0, Math.max(top, s.p.y));
            Vector3d p = new Vector3d(s.p.x, y, s.p.z);
            Vector3d vel = new Vector3d(dx * vClimb, 0.0, dz * vClimb);
            return WingReference.flypath(t, p, vel, new Vector3d());
        }

        @Override
        public boolean isComplete(WingState s, WingSituation sit, double t) {
            return false;
        }

        private double agl = Double.NaN;

        @Override
        public double flap() {
            return Double.isNaN(agl) || agl < FLAPS_UP_AGL ? af.flapTakeoff : 0.0;
        }

        @Override
        public void assist(WingState s, WingSituation sit) {
            agl = s.p.y - sit.groundBelow;
        }

        @Override
        public boolean inFence() {
            return false;
        }
    }
}
