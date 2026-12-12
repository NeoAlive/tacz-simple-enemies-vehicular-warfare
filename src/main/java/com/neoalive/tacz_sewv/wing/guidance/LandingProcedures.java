package com.neoalive.tacz_sewv.wing.guidance;

import java.util.ArrayList;
import java.util.List;

import org.joml.Vector3d;

import com.neoalive.tacz_sewv.heli.guidance.DubinsPlanar;
import com.neoalive.tacz_sewv.heli.guidance.Procedures;
import com.neoalive.tacz_sewv.wing.ground.Runway;
import com.neoalive.tacz_sewv.wing.physics.AeroModel;
import com.neoalive.tacz_sewv.wing.physics.WingAirframe;
import com.neoalive.tacz_sewv.wing.physics.WingGear;
import com.neoalive.tacz_sewv.wing.physics.WingState;

/**
 * The arrival: a circuit onto a stabilised final, the flare, the rollout, and the go-around that can
 * interrupt any of it. The circuit, final, flare and go-around are one procedure with phases rather
 * than four, because they share one plan (the path and its height and speed profiles) and a bounce
 * at the flare must not throw it away; the rollout is its own, picked once the mains carry the hull.
 */
public final class LandingProcedures {

    /** Planned path sample spacing, m. */
    static final double STEP = 2.0;
    /** Stabilised approach: gates apply below this height, m. */
    static final double GATE_AGL = 60.0;
    /** Gates: speed band (m/s below, above), vertical path error (deg), lateral (lane half-widths). */
    static final double GATE_SLOW = 3.0, GATE_FAST = 6.0, GATE_VERT_DEG = 1.0, GATE_LATERAL = 1.5;
    /** Approach assist on final: m per tick at most, and at most this share of the error. */
    static final double ASSIST_STEP = 0.12, ASSIST_SHARE = 0.1, ASSIST_BLEND = 0.03;
    /** The flare ends at this sink, m/s. */
    static final double TOUCH_SINK = 0.6;
    /** A go-around climbs back into the circuit at this share of the pattern height. */
    static final double GO_AROUND_REJOIN = 0.6;
    /** Bank a circuit is planned on, rad. */
    static final double PATTERN_BANK = StrictMath.toRadians(25.0);
    /** Rollout: braking it plans with, as a share of g; a touch and go is still taken above this share of Vapp. */
    static final double ROLLOUT_DECEL_G = 0.3, TOUCH_AND_GO_ABOVE = 0.6;
    /** Short-field braking the assist may add on top of the brakes, as a share of g. */
    static final double SHORT_ASSIST_G = 0.6;
    /** Rollout centre-line pull, m per tick. */
    static final double ROLLOUT_PULL = 0.1;

    private LandingProcedures() {}

    static WingProcedure create(WingProcedureId id, WingAirframe af, double g) {
        return switch (id) {
            case LAND_PATTERN -> new Land(af, g, false);
            case EMERGENCY_GLIDE -> new Land(af, g, true);
            case ROLLOUT -> new Rollout(af, g);
            default -> null;
        };
    }

    public static double assistedLength(double speed) {
        return Math.max(80, Math.min(140, 4 * speed));
    }

    /** Length of the straight final, m. */
    public static double finalLength(WingAirframe af, double g) {
        if (af.finalLength > 0.0) return af.finalLength;
        return Math.max(180.0, 4.0 * patternRadius(af, g));
    }

    /** Circuit turn radius at downwind speed and the circuit bank, m. */
    public static double patternRadius(WingAirframe af, double g) {
        double v = downwindSpeed(af, g);
        // The circuit bank, and never tighter than the turn-rate limit lets the airframe fly.
        return Math.max(af.patternRadius, Math.max(v * v / (g * StrictMath.tan(PATTERN_BANK)), 1.15 * v / af.turnRateMax));
    }

    static double downwindSpeed(WingAirframe af, double g) {
        return Math.max(af.approachSpeed + 6.0, 1.35 * AeroModel.stallSpeed(af, g, WingAirframe.RHO0, 0.5));
    }

    /** The land procedure's phase, for telemetry and the selector's hysteresis. */
    public enum Phase { SPIRAL, PATTERN, FINAL, FLARE, GO_AROUND }

    /** A dead-stick circuit is planned on this share of the still-air glide ratio. */
    static final double DEAD_STICK_GLIDE = 0.7;
    /** Without an engine the gear and flaps wait until the field is made, m above it. */
    static final double DEAD_GEAR_AGL = 30.0, DEAD_FLAP_AGL = 20.0;
    /** A dead stick aims this far into its field, as a share of it. */
    static final double DEAD_AIM = 0.33;

    /** Circuit, final, flare and go-around on one plan. */
    public static final class Land implements WingProcedure {
        private final WingAirframe af;
        private final double g, radius, finalLen, vsFull, glide;
        private final boolean deadStick;
        private Phase phase = Phase.PATTERN;
        private int goArounds;
        // The plan: samples along the path and its profiles.
        private double[] px, pz, pdx, pdz, pk, py, pv;
        private int idx;
        /** Arc length (sample index) of the final approach fix and where flaps and gear go. */
        private int iFaf, iGear, iFlap, iAim;
        private double aimX, aimZ, aimY, dirX, dirZ;
        private double flareT0 = Double.NaN, flareH0, flareV0, flareT, flareSpeed0;
        private double goStartY;
        private boolean goGearUp;

        Land(WingAirframe af, double g, boolean deadStick) {
            this.af = af;
            this.g = g;
            this.deadStick = deadStick;
            this.glide = AeroModel.bestGlide(af)[0];
            this.radius = patternRadius(af, g);
            this.finalLen = finalLength(af, g);
            this.vsFull = AeroModel.stallSpeed(af, g, WingAirframe.RHO0, 1.0);
        }

        @Override
        public WingProcedureId id() {
            return deadStick ? WingProcedureId.EMERGENCY_GLIDE : WingProcedureId.LAND_PATTERN;
        }

        public Phase phase() {
            return phase;
        }

        public int goArounds() {
            return goArounds;
        }

        @Override
        public boolean canBegin(WingState s, WingSituation sit) {
            return sit.runway != null && !Double.isNaN(sit.landAim);
        }

        @Override
        public void begin(WingState s, WingSituation sit, double t) {
            plan(s, sit);
            if (deadStick && tooHigh(s)) phase = Phase.SPIRAL;
        }

        /** More height than the planned circuit can glide off: spiral it away over the field first. */
        private boolean tooHigh(WingState s) {
            double length = 0.0;
            for (int i = 1; i <= iAim; i++) length += STEP;
            return s.p.y - aimY > 1.3 * length / (DEAD_STICK_GLIDE * glide);
        }

        private void plan(WingState s, WingSituation sit) {
            plan(s, sit, false);
        }

        /** {@code direct}: no circuit, straight onto a short final (a dead stick running out of height). */
        private void plan(WingState s, WingSituation sit, boolean direct) {
            Runway rw = sit.runway;
            dirX = rw.dirX();
            dirZ = rw.dirZ();
            double lane = rw.laneAcross();
            // Without an engine there is no second try: aim a third of the way in, so a shortfall still lands on it.
            double aimAlong = deadStick ? Math.max(sit.landAim, DEAD_AIM * rw.length()) : sit.landAim;
            aimX = rw.x(aimAlong, lane);
            aimZ = rw.z(aimAlong, lane);
            aimY = rw.y();
            double tan = StrictMath.tan(af.glideslope);
            double finalHere = direct ? Math.min(finalLen, 2.0 * radius) : finalLen;
            if (sit.assistedRunway && !deadStick) {
                finalHere = sit.finalDistance >= 40 ? sit.finalDistance : assistedLength(af.approachSpeed);
            }
            double fafAlong = aimAlong - finalHere;
            double fafX = rw.x(fafAlong, lane), fafZ = rw.z(fafAlong, lane);
            double fafY = aimY + finalHere * tan;
            double patternY = Math.max(aimY + af.patternAgl, fafY);

            double h = GroundProcedures.heading(s);
            double hx = StrictMath.sin(h), hz = StrictMath.cos(h);
            double along = rw.along(s.p.x, s.p.z), across = rw.across(s.p.x, s.p.z) - lane;
            boolean aligned = hx * dirX + hz * dirZ > StrictMath.cos(StrictMath.toRadians(40.0));
            boolean straightIn = direct || (sit.assistedRunway && aligned && along <= fafAlong + 1
                    && Math.abs(across) < 0.2 * (aimAlong - along)) || (aligned && along < fafAlong - radius && Math.abs(across) < 0.4 * (aimAlong - along));

            List<double[]> pts = new ArrayList<>();
            double[] out = new double[5];
            if (straightIn) {
                add(pts, DubinsPlanar.shortest(s.p.x, s.p.z, hx, hz, fafX, fafZ, dirX, dirZ, radius), out);
            } else {
                double side = across >= 0.0 ? 1.0 : -1.0;
                double off = 2.0 * radius * side;
                double dwStart = Math.max(aimAlong + radius, Math.min(along, aimAlong + 4.0 * radius));
                double sx = rw.x(dwStart, lane + off), sz = rw.z(dwStart, lane + off);
                double bx = rw.x(fafAlong, lane + off), bz = rw.z(fafAlong, lane + off);
                add(pts, DubinsPlanar.shortest(s.p.x, s.p.z, hx, hz, sx, sz, -dirX, -dirZ, radius), out);
                add(pts, DubinsPlanar.shortest(sx, sz, -dirX, -dirZ, bx, bz, -dirX, -dirZ, radius), out);
                add(pts, DubinsPlanar.shortest(bx, bz, -dirX, -dirZ, fafX, fafZ, dirX, dirZ, radius), out);
            }
            int faf = pts.size() - 1;
            // Final, then on past the aim to the far end: the flare and float run along it.
            add(pts, DubinsPlanar.shortest(fafX, fafZ, dirX, dirZ,
                    rw.x(rw.length(), lane), rw.z(rw.length(), lane), dirX, dirZ, radius), out);

            int n = pts.size();
            px = new double[n];
            pz = new double[n];
            pdx = new double[n];
            pdz = new double[n];
            pk = new double[n];
            py = new double[n];
            pv = new double[n];
            for (int i = 0; i < n; i++) {
                double[] p = pts.get(i);
                px[i] = p[0];
                pz[i] = p[1];
                pdx[i] = p[2];
                pdz[i] = p[3];
                pk[i] = p[4];
            }
            iFaf = faf;
            // Heights: the circuit at pattern height, descending through the base turn to the fix,
            // then the glidepath to the aim and level past it.
            int baseStart = straightIn ? 0 : Math.max(0, faf - (int) StrictMath.ceil(Math.PI * radius / STEP));
            double startY = Math.max(s.p.y, straightIn ? fafY : patternY);
            for (int i = 0; i < n; i++) {
                if (i <= baseStart) {
                    py[i] = straightIn ? startY + (fafY - startY) * i / Math.max(1.0, faf) : patternY;
                } else if (i <= faf) {
                    double f = (i - baseStart) / (double) Math.max(1, faf - baseStart);
                    py[i] = (straightIn ? startY + (fafY - startY) * i / Math.max(1.0, faf) : patternY + (fafY - patternY) * f);
                } else {
                    double fromAim = rw.along(px[i], pz[i]) - aimAlong;
                    py[i] = aimY + Math.max(0.0, -fromAim) * tan;
                }
            }
            iAim = n - 1;
            for (int i = faf; i < n; i++) {
                if (rw.along(px[i], pz[i]) >= aimAlong) {
                    iAim = i;
                    break;
                }
            }
            if (deadStick) {
                // No engine: one straight glide line from here to the aim, whatever the circuit's shape.
                for (int i = 0; i < n; i++) py[i] = i >= iAim ? aimY : s.p.y + (aimY - s.p.y) * i / (double) iAim;
            }
            // Speeds: downwind, slowing through the base to approach speed at the fix.
            double vDw = downwindSpeed(af, g);
            for (int i = 0; i < n; i++) {
                if (deadStick) pv[i] = af.bestGlide; // range is everything without an engine
                else if (i <= baseStart) pv[i] = straightIn ? af.approachSpeed + 4.0 : vDw;
                else if (i <= faf) pv[i] = vDw + (af.approachSpeed - vDw) * (i - baseStart) / (double) Math.max(1, faf - baseStart);
                else pv[i] = af.approachSpeed;
            }
            // Gear down at least three gear-times of flying before the fix; flaps half before that.
            int gearLead = (int) StrictMath.ceil(3.0 * af.gearTime * vDw / STEP);
            iGear = deadStick ? faf : Math.max(0, Math.min(baseStart, faf - gearLead));
            iFlap = Math.max(0, iGear - gearLead);
            idx = 0;
            phase = Phase.PATTERN;
            flareT0 = Double.NaN;
        }

        private static void add(List<double[]> pts, DubinsPlanar.Path path, double[] out) {
            int n = Math.max(1, (int) StrictMath.ceil(path.length() / STEP));
            for (int i = pts.isEmpty() ? 0 : 1; i <= n; i++) {
                path.sample(path.length() * i / n, out);
                pts.add(new double[] {out[0], out[1], out[2], out[3], out[4]});
            }
        }

        private int nearest(WingState s) {
            int best = idx;
            double bestD = Double.POSITIVE_INFINITY;
            int end = Math.min(px.length, idx + 200);
            for (int i = idx; i < end; i++) {
                double d = (px[i] - s.p.x) * (px[i] - s.p.x) + (pz[i] - s.p.z) * (pz[i] - s.p.z);
                if (d < bestD) {
                    bestD = d;
                    best = i;
                }
            }
            return best;
        }

        private double agl(WingState s) {
            return s.p.y - aimY;
        }

        @Override
        public WingReference refAt(double t, WingState s, WingSituation sit) {
            lastAgl = s.p.y - aimY;
            if (phase == Phase.GO_AROUND) return goAround(t, s, sit);
            if (phase == Phase.SPIRAL) {
                if (!tooHighNow(s)) {
                    plan(s, sit);
                } else {
                    return spiral(t, s);
                }
            }
            idx = nearest(s);
            if (deadStick && phase == Phase.PATTERN && !shortened && short_(s)) {
                // Not enough height for the circuit: cut it, straight onto a short final.
                plan(s, sit, true);
                shortened = true;
                idx = nearest(s);
            }
            if (phase == Phase.PATTERN && idx >= iFaf) phase = Phase.FINAL;
            if (phase == Phase.FINAL) {
                if (agl(s) <= af.flareHeight) beginFlare(t, s);
                else if (!stable(s, sit)) {
                    startGoAround(s);
                    return goAround(t, s, sit);
                }
            }
            if (phase == Phase.FLARE) return flare(t, s);
            int i = idx;
            double v = pv[i];
            int j = Math.min(px.length - 1, i + 1);
            double slope = (py[j] - py[i]) / STEP;
            double y = py[i];
            if (sit.assistedRunway && phase == Phase.PATTERN && !deadStick) {
                for (int k = 0; k < sit.floor.length && k * sit.floorStep < 120; k++) {
                    if (sit.floor[k] > aimY + 2) y = Math.max(y, sit.floor[k] + 8 - k * sit.floorStep * 0.15);
                }
                if (y > py[i]) slope = Math.max(0, slope);
            }
            if (deadStick) {
                // Pitch for best glide and take the sink that gives; energy is managed by path and drag.
                y = s.p.y;
                slope = -1.0 / glide;
                lastNeed = Math.max(0.0, s.p.y - aimY) / Math.max(STEP, (iAim - i) * STEP);
            }
            Vector3d p = new Vector3d(px[i], y, pz[i]);
            Vector3d vel = new Vector3d(pdx[i] * v, slope * v, pdz[i] * v);
            // Curvature feedforward: the turn's centripetal acceleration, toward its centre.
            double k = pk[i];
            Vector3d acc = new Vector3d(pdz[i] * k * v * v, 0.0, -pdx[i] * k * v * v);
            return WingReference.flypath(t, p, vel, acc);
        }

        private boolean shortened;

        /** The height left will not glide the path left. */
        private boolean short_(WingState s) {
            double left = Math.max(0, iAim - idx) * STEP;
            return s.p.y - aimY < left / (0.8 * glide);
        }

        private boolean tooHighNow(WingState s) {
            // The straight distance to the fix, round the base, down the final: what the circuit will need.
            double toFix = StrictMath.hypot(px[iFaf] - s.p.x, pz[iFaf] - s.p.z);
            double need = (toFix + Math.PI * radius + finalLen) / (DEAD_STICK_GLIDE * glide);
            return s.p.y - aimY > 1.2 * need;
        }

        /** Circling the aim at best glide, giving height away. */
        private WingReference spiral(double t, WingState s) {
            double ex = s.p.x - aimX, ez = s.p.z - aimZ;
            double d = Math.max(1.0, StrictMath.sqrt(ex * ex + ez * ez));
            double ux = ex / d, uz = ez / d;
            double v = af.bestGlide;
            Vector3d p = new Vector3d(aimX + ux * radius, s.p.y - 10.0, aimZ + uz * radius);
            Vector3d vel = new Vector3d(uz * v, 0.0, -ux * v);
            Vector3d acc = new Vector3d(-ux * v * v / radius, 0.0, -uz * v * v / radius);
            return WingReference.flypath(t, p, vel, acc);
        }

        /** Stabilised: on speed, on the path, configured; or it is a go-around. */
        private boolean stable(WingState s, WingSituation sit) {
            if (deadStick) return true;
            if (sit.laneBlocked || !sit.towerCleared) return false;
            if (sit.assistedRunway && s.gear >= 0.9 && s.v.length() <= af.approachSpeed * 1.3
                    && Math.abs(sit.runway.across(s.p.x, s.p.z) - sit.runway.laneAcross()) < sit.runway.laneHalf()) return true;
            // The upper half of the final is for settling onto it; the gates judge the lower half.
            double gate = Math.max(5.0, Math.min(GATE_AGL, 0.5 * finalLen * StrictMath.tan(af.glideslope)));
            if (agl(s) > gate) return true;
            double speed = s.v.length();
            if (speed < af.approachSpeed - GATE_SLOW || speed > af.approachSpeed + GATE_FAST) return false;
            if (s.gear < 0.9 || s.flap < 0.85) return false;
            double rx = -dirZ, rz = dirX;
            double lateral = Math.abs((s.p.x - aimX) * rx + (s.p.z - aimZ) * rz);
            if (lateral > GATE_LATERAL * Math.max(4.0, sit.runway.laneHalf())) return false;
            double dist = Math.max(1.0, -((s.p.x - aimX) * dirX + (s.p.z - aimZ) * dirZ));
            double pathY = aimY + dist * StrictMath.tan(af.glideslope);
            return Math.abs(s.p.y - pathY) <= dist * StrictMath.tan(StrictMath.toRadians(GATE_VERT_DEG)) + 1.5;
        }

        private void beginFlare(double t, WingState s) {
            phase = Phase.FLARE;
            flareT0 = t;
            flareH0 = agl(s);
            flareV0 = s.v.y;
            flareT = Math.max(2.0, 2.0 * flareH0 / (Math.abs(flareV0) + TOUCH_SINK));
            flareSpeed0 = s.v.length();
        }

        private WingReference flare(double t, WingState s) {
            double tau = Math.min(t - flareT0, flareT);
            double[] q = Procedures.quintic(flareH0, flareV0, 0.0, 0.0, -TOUCH_SINK, 0.0, flareT, tau);
            if (t - flareT0 > flareT) q = new double[] {-TOUCH_SINK * (t - flareT0 - flareT), -TOUCH_SINK, 0.0};
            // Bleed toward just above the stall: the wing then needs alpha, and the nose comes up.
            double vEnd = Math.min(flareSpeed0, 1.1 * vsFull);
            double v = flareSpeed0 + (vEnd - flareSpeed0) * Math.min(1.0, tau / flareT);
            double along = (s.p.x - aimX) * dirX + (s.p.z - aimZ) * dirZ;
            Vector3d p = new Vector3d(aimX + dirX * along, aimY + q[0], aimZ + dirZ * along);
            Vector3d vel = new Vector3d(dirX * v, q[1], dirZ * v);
            return WingReference.flypath(t, p, vel, new Vector3d());
        }

        private void startGoAround(WingState s) {
            phase = Phase.GO_AROUND;
            goArounds++;
            goStartY = s.p.y;
            goGearUp = false;
        }

        private WingReference goAround(double t, WingState s, WingSituation sit) {
            double target = aimY + af.patternAgl;
            if (s.v.y > 1.0 && s.p.y > goStartY + 5.0) goGearUp = true;
            if (s.p.y >= aimY + GO_AROUND_REJOIN * af.patternAgl && s.v.y > 0.0) {
                plan(s, sit);
                return refAt(t, s, sit);
            }
            double h = GroundProcedures.heading(s);
            double hx = StrictMath.sin(h), hz = StrictMath.cos(h);
            // Straight ahead along the strip's line, climbing at the best rate the speed allows.
            double ux = 0.5 * (hx + dirX), uz = 0.5 * (hz + dirZ);
            double ul = Math.max(1.0E-6, StrictMath.sqrt(ux * ux + uz * uz));
            double v = af.approachSpeed + 6.0;
            // Unscheduled: the reference sits on the aircraft, so the speed is held, not chased.
            Vector3d p = new Vector3d(s.p.x, target, s.p.z);
            Vector3d vel = new Vector3d(ux / ul * v, 0.2 * v, uz / ul * v);
            return WingReference.flypath(t, p, vel, new Vector3d());
        }

        @Override
        public boolean isComplete(WingState s, WingSituation sit, double t) {
            return false;
        }

        /** Height over the aim at the last reference, for the dead-stick configuration. */
        private double lastAgl = Double.POSITIVE_INFINITY;

        /** Dead stick: the slope the height left needs over the path left (height over distance). */
        private double lastNeed;
        private boolean deadGear;
        private double deadFlap;

        /** How much steeper than the clean glide the dead stick has to come down. */
        private double excess() {
            return lastNeed * glide;
        }

        @Override
        public boolean gearDown() {
            if (deadStick) {
                // Bands with hysteresis: drag costs far more glide than the margin that asked for it.
                double e = excess();
                if (e > 1.5) deadGear = true;
                else if (e < 1.2) deadGear = false;
                return phase == Phase.FLARE || lastAgl < DEAD_GEAR_AGL || deadGear;
            }
            if (phase == Phase.GO_AROUND) return !goGearUp;
            return idx >= iGear || phase != Phase.PATTERN;
        }

        @Override
        public double flap() {
            if (deadStick) {
                double e = excess();
                if (e > 2.5) deadFlap = 1.0;
                else if (e > 1.9) deadFlap = Math.max(deadFlap, 0.5);
                else if (e < 1.6) deadFlap = Math.min(deadFlap, e < 1.3 ? 0.0 : 0.5);
                if (phase == Phase.FLARE) return 1.0;
                return Math.max(deadFlap, lastAgl < DEAD_FLAP_AGL ? 0.5 : 0.0);
            }
            if (phase == Phase.GO_AROUND) return 0.5;
            if (phase != Phase.PATTERN || idx >= iGear) return 1.0;
            return idx >= iFlap ? 0.5 : 0.0;
        }

        @Override
        public double brake() {
            return deadStick && excess() > 3.2 && phase != Phase.FLARE ? 1.0 : 0.0;
        }

        @Override
        public Guard guard() {
            return phase == Phase.PATTERN || phase == Phase.SPIRAL ? Guard.FULL : Guard.OFF;
        }

        @Override
        public boolean inFence() {
            return false;
        }

        @Override
        public void assist(WingState s, WingSituation sit) {
            if (phase != Phase.FINAL && phase != Phase.FLARE) return;
            if (agl(s) < 1.0 || s.onGround()) return;
            double along = (s.p.x - aimX) * dirX + (s.p.z - aimZ) * dirZ;
            double rx = -dirZ, rz = dirX;
            double lateral = (s.p.x - aimX) * rx + (s.p.z - aimZ) * rz;
            if (Math.abs(lateral) > GATE_LATERAL * Math.max(4.0, sit.runway.laneHalf())) return;
            double latStep = Math.min(ASSIST_STEP, ASSIST_SHARE * Math.abs(lateral)) * Math.signum(lateral);
            s.p.x -= rx * latStep;
            s.p.z -= rz * latStep;
            if (phase == Phase.FLARE) return;
            double pathY = aimY + Math.max(0.0, -along) * StrictMath.tan(af.glideslope);
            double err = pathY - s.p.y;
            s.p.y += Math.min(ASSIST_STEP, ASSIST_SHARE * Math.abs(err)) * Math.signum(err);
            double speed = s.v.length();
            double vy = -speed * StrictMath.sin(af.glideslope);
            s.v.x += (dirX * speed - s.v.x) * ASSIST_BLEND;
            s.v.z += (dirZ * speed - s.v.z) * ASSIST_BLEND;
            s.v.y += (vy - s.v.y) * ASSIST_BLEND;
        }
    }

    /** On the mains: down the centre line, braking to stop by the planned point; a touch and go if it will not. */
    public static final class Rollout implements WingProcedure {
        private final WingAirframe af;
        private final double g;
        private boolean go;

        Rollout(WingAirframe af, double g) {
            this.af = af;
            this.g = g;
        }

        @Override
        public WingProcedureId id() {
            return WingProcedureId.ROLLOUT;
        }

        public boolean goingAround() {
            return go;
        }

        @Override
        public void begin(WingState s, WingSituation sit, double t) {
            go = false;
        }

        @Override
        public WingReference refAt(double t, WingState s, WingSituation sit) {
            Runway rw = sit.runway;
            double vg = GroundProcedures.groundSpeed(s);
            double lane = rw.laneAcross();
            double a = rw.along(s.p.x, s.p.z);
            double left = rw.length() - a;
            double stop = WingGear.stopDistance(af, g, WingAirframe.RHO0, Math.max(vg, 0.0), 1.0, 1.0);
            // A short field is stopped by the assist, never left with a touch and go.
            if (!go && !sit.shortField && vg > TOUCH_AND_GO_ABOVE * af.approachSpeed && 1.1 * stop > left) go = true;
            double look = Math.max(15.0, 1.5 * Math.abs(vg));
            Vector3d carrot = new Vector3d(rw.x(a + look, lane), s.p.y, rw.z(a + look, lane));
            if (go) {
                Vector3d vel = new Vector3d(rw.dirX() * af.vMax, 0.0, rw.dirZ() * af.vMax);
                return WingReference.ground(t, carrot, vel, vg >= af.vRotate && !af.tailWheel ? af.rotatePitch : Double.NaN, 0.0);
            }
            double toStop = Math.max(0.0, (Double.isNaN(sit.stopBy) ? rw.length() : sit.stopBy) - a);
            // Taxi speed by the stop point; inside the last stretch the floor gives way, so it does stop.
            double floor = af.taxiSpeed * Math.min(1.0, toStop / 20.0);
            double decel = sit.shortField ? 4.0 * ROLLOUT_DECEL_G : ROLLOUT_DECEL_G;
            double target = Math.max(floor, StrictMath.sqrt(2.0 * decel * g * toStop));
            double v = Math.min(target, vg);
            double reverse = af.reverseThrust > 0.0 && vg > 1.5 * af.taxiSpeed ? 1.0 : 0.0;
            Vector3d vel = new Vector3d(rw.dirX() * v, 0.0, rw.dirZ() * v);
            return WingReference.ground(t, carrot, vel, Double.NaN, reverse);
        }

        @Override
        public boolean isComplete(WingState s, WingSituation sit, double t) {
            return !go && s.onGround() && GroundProcedures.groundSpeed(s) <= af.taxiSpeed + 0.5;
        }

        @Override
        public void assist(WingState s, WingSituation sit) {
            if (!s.onGround() || go) return;
            Runway rw = sit.runway;
            double a = rw.along(s.p.x, s.p.z);
            GroundProcedures.pull(s, rw.x(a, rw.laneAcross()), rw.z(a, rw.laneAcross()), ROLLOUT_PULL);
            if (!sit.shortField || Double.isNaN(sit.stopBy)) return;
            // Short field: what the brakes cannot do in the strip left, the assist does, up to a cap.
            double vg = GroundProcedures.groundSpeed(s);
            if (vg <= af.taxiSpeed) return;
            double toStop = Math.max(1.0, sit.stopBy - a);
            double needed = vg * vg / (2.0 * toStop);
            double natural = vg * vg / (2.0 * Math.max(1.0, WingGear.stopDistance(af, g, WingAirframe.RHO0, vg, 1.0, 1.0)));
            double extra = Math.min(SHORT_ASSIST_G * g, Math.max(0.0, 1.1 * needed - natural));
            double cut = Math.min(vg - af.taxiSpeed, extra / 20.0);
            double h = GroundProcedures.heading(s);
            s.v.x -= StrictMath.sin(h) * cut;
            s.v.z -= StrictMath.cos(h) * cut;
        }

        @Override
        public boolean gearDown() {
            return true;
        }

        @Override
        public double flap() {
            return go ? af.flapTakeoff : 1.0;
        }

        @Override
        public double brake() {
            return go ? 0.0 : 1.0;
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
}
