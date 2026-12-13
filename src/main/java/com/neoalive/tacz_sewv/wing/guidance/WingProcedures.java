package com.neoalive.tacz_sewv.wing.guidance;

import org.joml.Quaterniond;
import org.joml.Vector3d;

import com.neoalive.tacz_sewv.heli.physics.McPose;
import com.neoalive.tacz_sewv.wing.avoid.TerrainGuard;
import com.neoalive.tacz_sewv.wing.physics.AeroModel;
import com.neoalive.tacz_sewv.wing.physics.WingAirframe;
import com.neoalive.tacz_sewv.wing.physics.WingState;

/**
 * The fixed-wing procedures and their factory. Free navigation is unscheduled (see {@link WingProcedure}):
 * a transit is "fly along the bearing to the point", an orbit is "fly the tangent of the circle at
 * the point of it nearest to you". The controller's L1 law then does the rest, including crabbing
 * into wind, which a heading-based steer cannot.
 */
public final class WingProcedures {

    private WingProcedures() {}

    public static WingProcedure create(WingProcedureId id, WingAirframe af, double g) {
        return switch (id) {
            case TRANSIT -> new Transit(af, false);
            case RTB -> new Transit(af, true);
            case PATROL -> new Patrol(af, g);
            case SAFETY_HOLD -> new SafetyHold(af, g);
            case INGRESS -> new Ingress(af, g);
            case ATTACK_DIVE -> new AttackDive(af, g);
            case ATTACK_LEVEL -> new AttackLevel(af, g, false);
            case ATTACK_MARK -> new AttackLevel(af, g, true);
            case BREAK -> new Break(af, g);
            case FORMATION -> new Formation(af, g);
            default -> {
                WingProcedure ground = GroundProcedures.create(id, af, g);
                if (ground == null) ground = LandingProcedures.create(id, af, g);
                yield ground != null ? ground : new Orbit(af, g);
            }
        };
    }

    /**
     * Orbit radius an airframe flies at cruise: the circle its bank and turn-rate limits allow at
     * 85 % of the effective bank (a tight, working orbit, not a lazy one), and never less than its
     * traffic-pattern radius.
     */
    public static double orbitRadius(WingAirframe af, double g) {
        double v = af.cruiseSpeed;
        double bank = Math.min(af.bankMax, StrictMath.atan(af.turnRateMax * v / g));
        return Math.max(af.patternRadius, v * v / (g * StrictMath.tan(0.85 * bank)));
    }

    /**
     * Tightest turn radius at cruise: the bank the airframe may hold, capped by its turn-rate limit.
     * The range fence is shrunk by it so a turn-back started on the fence stays inside the limit.
     */
    public static double minTurnRadius(WingAirframe af, double g) {
        return turnRadiusAt(af, g, af.cruiseSpeed);
    }

    /** Seconds of flight a turn-back spends rolling into its bank, which carries the hull on outward. */
    static final double ROLL_IN_SECONDS = 0.4;

    /**
     * Room a turn-back at airspeed {@code v} needs: the turn radius (bank or turn-rate limited, so it
     * grows with v squared) plus the straight flight while rolling into it.
     */
    public static double turnRadiusAt(WingAirframe af, double g, double v) {
        v = Math.max(v, 1.0);
        double bank = levelTurnBank(af, g, v);
        double r = Math.max(v * v / (g * StrictMath.tan(Math.max(bank, 0.05))), v / af.turnRateMax);
        return r + ROLL_IN_SECONDS * v;
    }

    /** Load factor the wing can make at airspeed v (alpha limit, structural limit). */
    public static double loadAvailable(WingAirframe af, double g, double v) {
        double q = 0.5 * WingAirframe.RHO0 * v * v;
        return Math.min(af.nMax, AeroModel.cl(af, af.alphaMax, 0.0) * q * af.area / (af.mass * g));
    }

    /**
     * Steepest bank a level turn can hold at v: the lift limit, not the bank limit, binds a fast
     * jet at ordinary speeds (a fighter at 50 m/s banked 75 degrees but turned at 48 degrees/s,
     * sinking, because its wing could not make the 3.9 g that bank needs).
     */
    public static double levelTurnBank(WingAirframe af, double g, double v) {
        double n = loadAvailable(af, g, v);
        return n > 1.0 ? Math.min(af.bankMax, StrictMath.acos(1.0 / n)) : 0.0;
    }

    /**
     * Fence radius for a hard limit {@code max}: from here, flying straight out, a turn of radius r
     * stays inside {@code max - margin}. Zero when the turn alone does not fit.
     */
    public static double fenceRadius(double max, double r, double margin) {
        double out = max - r - margin;
        return out <= r ? 0.0 : StrictMath.sqrt(out * out - r * r);
    }

    /** Planned points keep this far inside the fence, so plans never trip the hard return. */
    static final double FENCE_INSET = 10.0;

    /** (x, z) pulled inside the fence less {@code inset}, written to {@code out}. */
    static double[] fenced(WingSituation sit, double x, double z, double inset, double[] out) {
        out[0] = x;
        out[1] = z;
        if (!sit.hasFence) return out;
        double lim = Math.max(0.0, sit.fenceR - inset - FENCE_INSET);
        double dx = x - sit.fenceX, dz = z - sit.fenceZ, d = StrictMath.sqrt(dx * dx + dz * dz);
        if (d > lim) {
            out[0] = sit.fenceX + (d > 1.0E-6 ? dx / d * lim : 0.0);
            out[1] = sit.fenceZ + (d > 1.0E-6 ? dz / d * lim : 0.0);
        }
        return out;
    }

    /** How far from (ax, az) along (dx, dz) (unit) before leaving the fence less the inset; +inf with no fence. */
    static double fenceReach(WingSituation sit, double ax, double az, double dx, double dz, double inset) {
        if (!sit.hasFence) return Double.POSITIVE_INFINITY;
        double lim = Math.max(0.0, sit.fenceR - inset - FENCE_INSET);
        double ox = ax - sit.fenceX, oz = az - sit.fenceZ;
        double b = ox * dx + oz * dz, c = ox * ox + oz * oz - lim * lim;
        double disc = b * b - c;
        return disc < 0.0 ? 0.0 : Math.max(0.0, -b + StrictMath.sqrt(disc));
    }

    /** Seconds of flight at run speed a gun/rocket dive needs on its line. */
    private static final double DIVE_SECONDS = 4.0;
    /** Dive angle the entry height is briefed for, rad. */
    private static final double DIVE_ENTRY_ANGLE = StrictMath.toRadians(28.0);
    /** Entry height bounds above the target's ground, m. */
    private static final double DIVE_ENTRY_MIN = 40.0, DIVE_ENTRY_MAX = 140.0;

    /**
     * Engage range for an aimed (gun / rocket / nose-launched) run: never less than
     * {@link #DIVE_SECONDS} at run speed, because the line is where the nose gets onto the target and
     * a fast jet given a fixed bubble spends the whole run rotating. Bombs keep their release range.
     */
    public static double runEngageRange(WingAirframe af, double configured) {
        return Math.max(configured, DIVE_SECONDS * af.runSpeed);
    }

    /** Height above the target's ground a dive of that engage range is entered from. */
    public static double diveEntryAgl(double engageRange) {
        return Math.max(DIVE_ENTRY_MIN, Math.min(DIVE_ENTRY_MAX, StrictMath.tan(DIVE_ENTRY_ANGLE) * engageRange));
    }

    /** Altitude the snapshot asks for, or the current one when it has none. */
    static double altitude(WingState s, WingSituation sit) {
        double y = Double.isNaN(sit.cruiseY) ? s.p.y : sit.cruiseY;
        return Math.min(y, sit.ceilingY);
    }

    /** Fly the bearing from the aircraft to (x, z), at the snapshot's altitude and cruise speed. */
    static WingReference toward(double t, WingState s, double x, double z, double y, double speed) {
        double dx = x - s.p.x, dz = z - s.p.z;
        double d = StrictMath.sqrt(dx * dx + dz * dz);
        double ux, uz;
        if (d > 1.0E-3) {
            ux = dx / d;
            uz = dz / d;
        } else {
            double vh = StrictMath.sqrt(s.v.x * s.v.x + s.v.z * s.v.z);
            ux = vh > 1.0E-3 ? s.v.x / vh : 0.0;
            uz = vh > 1.0E-3 ? s.v.z / vh : 1.0;
        }
        return WingReference.flypath(t, new Vector3d(s.p.x, y, s.p.z), new Vector3d(ux * speed, 0.0, uz * speed),
                new Vector3d());
    }

    /**
     * Chase (x, z) at height y by pointing the nose at it (NOSE_AIM): bank in proportion to the error
     * plus a rudder term, about twice as quick as L1, which is tuned to settle gently onto a line and
     * was still several degrees off when a short bomb leg reached its release. The aim is raised by
     * the angle of attack and an altitude correction, so the flight path holds the height.
     */
    static WingReference chase(double t, WingState s, double x, double z, double y, double speed) {
        double dx = x - s.p.x, dz = z - s.p.z, d = StrictMath.sqrt(dx * dx + dz * dz);
        if (d < 1.0E-3) return toward(t, s, x, z, y, speed);
        Vector3d body = new Quaterniond(s.q).conjugate().transform(new Vector3d(s.v));
        double alpha = StrictMath.atan2(-body.y, Math.max(body.z, 1.0));
        double climb = Math.max(-0.1, Math.min(0.1, (y - s.p.y) / Math.max(d, 50.0)));
        double el = alpha + StrictMath.atan(climb);
        double c = StrictMath.cos(el);
        Vector3d aim = new Vector3d(dx / d * c, StrictMath.sin(el), dz / d * c);
        return WingReference.noseAim(t, new Vector3d(s.p), new Vector3d(dx / d * speed, 0.0, dz / d * speed), aim);
    }

    /** {@link #circle}, for the guards. */
    public static WingReference circleAbout(double t, WingState s, double cx, double cz, double r, double y, double speed,
                                            boolean clockwise) {
        return circle(t, s, cx, cz, r, y, speed, clockwise);
    }

    /**
     * The circle about (cx, cz) of radius r at the point nearest the aircraft: position there,
     * tangent velocity, centripetal acceleration. {@code clockwise} (seen from above) is a right turn.
     */
    static WingReference circle(double t, WingState s, double cx, double cz, double r, double y, double speed,
                                boolean clockwise) {
        double dx = s.p.x - cx, dz = s.p.z - cz;
        double d = StrictMath.sqrt(dx * dx + dz * dz);
        double c = d > 1.0E-3 ? dx / d : 1.0, sn = d > 1.0E-3 ? dz / d : 0.0;
        double dir = clockwise ? 1.0 : -1.0;
        double ac = speed * speed / r;
        return WingReference.flypath(t, new Vector3d(cx + r * c, y, cz + r * sn),
                new Vector3d(-dir * speed * sn, 0.0, dir * speed * c), new Vector3d(-ac * c, 0.0, -ac * sn));
    }

    // --- Procedures -------------------------------------------------------------------------------

    /** Straight to the destination (or, as RTB, to the anchor); RTB then circles it. */
    static final class Transit implements WingProcedure {

        private final WingAirframe af;
        private final boolean home;

        Transit(WingAirframe af, boolean home) {
            this.af = af;
            this.home = home;
        }

        @Override
        public WingProcedureId id() {
            return home ? WingProcedureId.RTB : WingProcedureId.TRANSIT;
        }

        @Override
        public boolean canBegin(WingState s, WingSituation sit) {
            return home ? sit.hasAnchor : sit.hasDestination;
        }

        @Override
        public void begin(WingState s, WingSituation sit, double t) {}

        @Override
        public WingReference refAt(double t, WingState s, WingSituation sit) {
            if (!home && sit.moveOrder) {
                // planMove already constrained the waypoint used for the arrival distance.
                return toward(t, s, sit.destX, sit.destZ, WingProcedures.altitude(s, sit), af.cruiseSpeed);
            }
            double[] f = fenced(sit, home ? sit.anchorX : sit.destX, home ? sit.anchorZ : sit.destZ,
                    home ? 0.0 : sit.orbitRadius, new double[2]);
            double x = f[0], z = f[1];
            double y = WingProcedures.altitude(s, sit);
            if (home && distance(s, x, z) < WingModeSelector.ARRIVE * sit.orbitRadius) {
                return circle(t, s, x, z, sit.orbitRadius, y, af.cruiseSpeed, sit.clockwise);
            }
            return toward(t, s, x, z, y, af.cruiseSpeed);
        }

        @Override
        public boolean isComplete(WingState s, WingSituation sit, double t) {
            if (home) return false; // RTB holds over the anchor until the leash releases it
            return !sit.hasDestination || distance(s, sit.destX, sit.destZ) <= WingModeSelector.arrivalRadius(sit, sit.orbitRadius);
        }
    }

    /** Circle the destination when there is one, else the hold centre, at a size drawn per sortie. Never completes. */
    static final class Orbit implements WingProcedure {

        /** The centre moves only once the point it circles has drifted this share of the radius. */
        private static final double RELATCH = 0.5;
        private final WingAirframe af;
        private double scale = 1.0;
        private double cx = Double.NaN, cz = Double.NaN;

        Orbit(WingAirframe af, double g) {
            this.af = af;
        }

        @Override
        public WingProcedureId id() {
            return WingProcedureId.ORBIT;
        }

        @Override
        public void begin(WingState s, WingSituation sit, double t) {
            scale = 0.9 + 0.6 * draw(sit, 30);
            cx = cz = Double.NaN;
        }

        @Override
        public WingReference refAt(double t, WingState s, WingSituation sit) {
            double r = scale * sit.orbitRadius;
            // A flight's circle, sized for its wingmen, but never wider than the range fence allows.
            if (!Double.isNaN(sit.orbitMin)) {
                r = Math.max(r, sit.hasFence ? Math.min(sit.orbitMin, sit.fenceR - 2.0 * FENCE_INSET) : sit.orbitMin);
            }
            // Latched: a centre that follows a moving ally every tick never lets the circle settle,
            // and a flight's wingmen chase every change of it.
            double px = sit.hasDestination ? sit.destX : sit.holdX, pz = sit.hasDestination ? sit.destZ : sit.holdZ;
            if (sit.moveOrder || Double.isNaN(cx) || StrictMath.hypot(px - cx, pz - cz) > RELATCH * r) {
                cx = px;
                cz = pz;
            }
            double[] c = fenced(sit, cx, cz, r, new double[2]);
            double speed = Double.isNaN(sit.speedCap) ? af.cruiseSpeed : Math.min(af.cruiseSpeed, sit.speedCap);
            return circle(t, s, c[0], c[1], r, WingProcedures.altitude(s, sit), speed, sit.clockwise);
        }

        @Override
        public boolean isComplete(WingState s, WingSituation sit, double t) {
            return false;
        }
    }

    /**
     * Wingman of an idle flight. The slot rides the leader's track: a line when it flies straight,
     * its own circle about the leader's turn centre when it turns. The wingman flies that path with
     * the reference abeam (as the orbit does) and closes the gap to the slot with speed. A pursuit
     * of the slot swung wide and never caught up; a tangent line through the slot left it on the
     * leader's circle. Never completes.
     */
    static final class Formation implements WingProcedure {

        /** Along-track gain, 1/s, and the turn radius past which the leader counts as flying straight. */
        private static final double CLOSURE = 0.25, STRAIGHT = 5000.0;
        private final WingAirframe af;
        private final double slow;

        Formation(WingAirframe af, double g) {
            this.af = af;
            this.slow = 1.3 * AeroModel.stallSpeed(af, g, WingAirframe.RHO0, 0.0);
        }

        @Override
        public WingProcedureId id() {
            return WingProcedureId.FORMATION;
        }

        @Override
        public boolean canBegin(WingState s, WingSituation sit) {
            return sit.formation;
        }

        @Override
        public void begin(WingState s, WingSituation sit, double t) {}

        @Override
        public WingReference refAt(double t, WingState s, WingSituation sit) {
            double lh = StrictMath.sqrt(sit.leadVx * sit.leadVx + sit.leadVz * sit.leadVz);
            if (lh < 1.0) return toward(t, s, sit.slotX, sit.slotZ, sit.slotY, af.cruiseSpeed);
            double ux = sit.leadVx / lh, uz = sit.leadVz / lh;
            double fast = 0.95 * af.vMax;
            double a = StrictMath.sqrt(sit.leadAx * sit.leadAx + sit.leadAz * sit.leadAz);
            double rLead = a > 1.0E-3 ? lh * lh / a : Double.POSITIVE_INFINITY;
            if (rLead > STRAIGHT) {
                // Straight: the line through the slot along the leader's track, the reference point
                // abeam the aircraft so speed alone closes the gap along it.
                double along = (sit.slotX - s.p.x) * ux + (sit.slotZ - s.p.z) * uz;
                double speed = Math.max(slow, Math.min(fast, lh + CLOSURE * along));
                return WingReference.flypath(t, new Vector3d(sit.slotX - ux * along, sit.slotY, sit.slotZ - uz * along),
                        new Vector3d(ux * speed, sit.leadVy, uz * speed), new Vector3d());
            }
            // Turning: the slot rides its own circle about the leader's turn centre. Fly that circle
            // (reference abeam, as the orbit does) and close the arc to the slot with speed.
            double cx = sit.leadX + sit.leadAx / a * rLead, cz = sit.leadZ + sit.leadAz / a * rLead;
            double rSlot = Math.max(1.0, StrictMath.hypot(sit.slotX - cx, sit.slotZ - cz));
            double sense = Math.signum(sit.leadVx * sit.leadAz - sit.leadVz * sit.leadAx);
            double phiA = StrictMath.atan2(s.p.z - cz, s.p.x - cx), phiS = StrictMath.atan2(sit.slotZ - cz, sit.slotX - cx);
            double arc = rSlot * sense * StrictMath.IEEEremainder(phiS - phiA, 2.0 * Math.PI);
            double speed = Math.max(slow, Math.min(fast, lh * rSlot / rLead + CLOSURE * arc));
            double c = StrictMath.cos(phiA), sn = StrictMath.sin(phiA), pull = speed * speed / rSlot;
            return WingReference.flypath(t, new Vector3d(cx + rSlot * c, sit.slotY, cz + rSlot * sn),
                    new Vector3d(-sense * sn * speed, sit.leadVy, sense * c * speed), new Vector3d(-c * pull, 0.0, -sn * pull));
        }

        public boolean isComplete(WingState s, WingSituation sit, double t) {
            return !sit.formation;
        }

        @Override
        public boolean fireWindow(WingState s, WingSituation sit) {
            return false;
        }
    }

    /**
     * RU/US with nobody to answer to: legs between waypoints around the hold centre, each chosen
     * by a hash of the pilot, the leg number and the sortie seed. Never completes.
     */
    static final class Patrol implements WingProcedure {

        private final WingAirframe af;
        private int leg;
        private double wx, wz;

        Patrol(WingAirframe af, double g) {
            this.af = af;
        }

        @Override
        public WingProcedureId id() {
            return WingProcedureId.PATROL;
        }

        @Override
        public void begin(WingState s, WingSituation sit, double t) {
            leg = 0;
            waypoint(sit);
        }

        private void waypoint(WingSituation sit) {
            long h = mix(Integer.toUnsignedLong(sit.pilotId) << 32 ^ Integer.toUnsignedLong(leg) ^ sit.sortie);
            double angle = ((h >>> 11) * 0x1.0p-53) * 2.0 * Math.PI;
            double r = sit.orbitRadius * (1.0 + 1.5 * (((h >>> 3) & 0xFF) / 255.0));
            double[] w = fenced(sit, sit.holdX + r * StrictMath.cos(angle), sit.holdZ + r * StrictMath.sin(angle),
                    sit.orbitRadius, new double[2]);
            wx = w[0];
            wz = w[1];
        }

        @Override
        public WingReference refAt(double t, WingState s, WingSituation sit) {
            if (distance(s, wx, wz) < sit.orbitRadius) {
                leg++;
                waypoint(sit);
            }
            return toward(t, s, wx, wz, WingProcedures.altitude(s, sit), af.cruiseSpeed);
        }

        @Override
        public boolean isComplete(WingState s, WingSituation sit, double t) {
            return false;
        }
    }

    /**
     * Guidance went stale (the pilot goal stopped feeding it): circle where we are, no lower than
     * we are, until fresh guidance replaces it. Deliberately needs nothing from the snapshot.
     */
    static final class SafetyHold implements WingProcedure {

        private final WingAirframe af;
        private final double g;
        private double cx, cz, y;

        SafetyHold(WingAirframe af, double g) {
            this.af = af;
            this.g = g;
        }

        @Override
        public WingProcedureId id() {
            return WingProcedureId.SAFETY_HOLD;
        }

        @Override
        public void begin(WingState s, WingSituation sit, double t) {
            double r = orbitRadius(af, g);
            double vh = StrictMath.sqrt(s.v.x * s.v.x + s.v.z * s.v.z);
            // Centre the circle a radius to the turning side, so the aircraft is already on it.
            double ux = vh > 1.0E-3 ? s.v.x / vh : 0.0, uz = vh > 1.0E-3 ? s.v.z / vh : 1.0;
            double side = sit.clockwise ? 1.0 : -1.0; // starboard of (ux, uz) is (-uz, ux)
            cx = s.p.x + side * -uz * r;
            cz = s.p.z + side * ux * r;
            y = Math.max(s.p.y, Double.isNaN(sit.cruiseY) ? s.p.y : sit.cruiseY);
        }

        @Override
        public WingReference refAt(double t, WingState s, WingSituation sit) {
            return circle(t, s, cx, cz, orbitRadius(af, g), y, af.cruiseSpeed, sit.clockwise);
        }

        @Override
        public boolean isComplete(WingState s, WingSituation sit, double t) {
            return false;
        }
    }

    // --- Combat ----------------------------------------------------------------------------------

    /** Run alignment the goal's {@code established} flag already uses, and the break's turn-back gate. */
    static final double TURN_ALIGN = StrictMath.toRadians(35.0);
    /** Ground probed ahead for the run's pull-up test, m (the legacy 24-block ridge probe). */
    private static final double PULLUP_PROBE = 24.0;

    /** Altitude above ground, from the snapshot's ground sample. */
    static double agl(WingState s, WingSituation sit) {
        return Double.isInfinite(sit.groundBelow) ? Double.POSITIVE_INFINITY : s.p.y - sit.groundBelow;
    }

    /** Highest ground under the hull or within {@code range} ahead (the floor samples). */
    static double groundRef(WingSituation sit, double range) {
        double g = sit.groundBelow;
        for (int i = 0; i < sit.floor.length && (i + 1) * sit.floorStep <= range + sit.floorStep; i++) g = Math.max(g, sit.floor[i]);
        return g;
    }

    /** Unsigned angle between the ground track and the bearing to (x, z), rad. */
    static double headingError(WingState s, double x, double z) {
        double vh = StrictMath.sqrt(s.v.x * s.v.x + s.v.z * s.v.z);
        double dx = x - s.p.x, dz = z - s.p.z, d = StrictMath.sqrt(dx * dx + dz * dz);
        if (vh < 1.0E-3 || d < 1.0E-3) return 0.0;
        double c = (s.v.x * dx + s.v.z * dz) / (vh * d);
        return StrictMath.acos(Math.max(-1.0, Math.min(1.0, c)));
    }

    /** The run altitude, never above the ceiling; the current height when none was briefed. */
    static double runAltitude(WingState s, WingSituation sit) {
        return Math.min(Double.isNaN(sit.runY) ? s.p.y : sit.runY, sit.ceilingY);
    }

    /** Inbound leg past the engage bubble: at least two L1 lengths, 2.5 turn radii, or this much flight, s. */
    private static final double SETTLE_SECONDS = 5.0;
    /** Approach axis offset from the straight-in bearing, rad. */
    private static final double IP_OFFSET_MIN = StrictMath.toRadians(15.0), IP_OFFSET_MAX = StrictMath.toRadians(60.0);
    /** Extend-and-turn locks its line once the track is this close to the aim bearing. */
    private static final double TURN_IN_ALIGN = StrictMath.toRadians(3.0);
    /** Already in the inbound corridor within this heading error: no need to fly to the IP first. */
    private static final double CORRIDOR_ALIGN = StrictMath.toRadians(30.0);

    /** The L1 distance the controller tracks a line with at cruise, m. */
    static double l1Distance(WingAirframe af) {
        return Math.max(20.0, af.l1Period * af.l1Zeta * af.cruiseSpeed / Math.PI);
    }

    /**
     * Closing on the target through an initial point (IP): a point on a run-in axis drawn per sortie
     * (offset 15 to 60 degrees either side of straight in), far enough out that the aircraft is
     * settled on the line before the bubble. Flown to the IP, then along the line through the aim
     * point (the led bomb point for a level delivery), so a run always starts lined up and every pass
     * comes from a different direction. Overflying the aim without a run re-plans on a new axis.
     * Never completes: the selector moves it on to a run.
     */
    static final class Ingress implements WingProcedure {

        private final WingAirframe af;
        private final double turnRadius;
        private double ux, uz, ipDist, want, ox, oz;
        private boolean captured, extend, outbound;
        private int attempt;

        Ingress(WingAirframe af, double g) {
            this.af = af;
            this.turnRadius = turnRadiusAt(af, g, af.cruiseSpeed);
        }

        @Override
        public WingProcedureId id() {
            return WingProcedureId.INGRESS;
        }

        @Override
        public boolean canBegin(WingState s, WingSituation sit) {
            return sit.targetValid;
        }

        @Override
        public void begin(WingState s, WingSituation sit, double t) {
            attempt = 0;
            plan(s, sit);
        }

        static double aimX(WingSituation sit) {
            return sit.levelDelivery ? sit.bombAimX : sit.targetX;
        }

        static double aimZ(WingSituation sit) {
            return sit.levelDelivery ? sit.bombAimZ : sit.targetZ;
        }

        private void plan(WingState s, WingSituation sit) {
            double ax = aimX(sit), az = aimZ(sit);
            double bx = s.p.x - ax, bz = s.p.z - az, b = StrictMath.sqrt(bx * bx + bz * bz);
            if (b < 1.0E-3) {
                double vh = StrictMath.sqrt(s.v.x * s.v.x + s.v.z * s.v.z);
                bx = vh > 1.0E-3 ? -s.v.x / vh : 0.0;
                bz = vh > 1.0E-3 ? -s.v.z / vh : -1.0;
            } else {
                bx /= b;
                bz /= b;
            }
            int k = 10 + 3 * attempt;
            double side = draw(sit, k) < 0.5 ? -1.0 : 1.0;
            double off = side * (IP_OFFSET_MIN + (IP_OFFSET_MAX - IP_OFFSET_MIN) * draw(sit, k + 1));
            // A fighter rolls onto the line inside two turn radii; a gunship that cannot roll in needs its orbit.
            double rollOut = af.nMax >= 3.0 ? 2.0 * turnRadius : 2.5 * sit.orbitRadius;
            double settle = Math.max(Math.max(2.0 * l1Distance(af), SETTLE_SECONDS * af.cruiseSpeed), rollOut);
            want = sit.engageRange + settle * (1.0 + 0.5 * draw(sit, k + 2));
            // Inside the range fence: the drawn axis if its whole inbound leg fits, else the axis
            // with the longest leg that does (nearest the drawn one on a tie).
            double best = -1.0;
            for (int i = 0; i < 25; i++) {
                double a = i == 0 ? off : off + (i % 2 == 0 ? 1.0 : -1.0) * ((i + 1) / 2) * (Math.PI / 12.0);
                double c = StrictMath.cos(a), sn = StrictMath.sin(a);
                double cx = -(bx * c - bz * sn), cz = -(bx * sn + bz * c);
                double leg = Math.min(want, fenceReach(sit, ax, az, -cx, -cz, 0.0));
                if (leg > best + 1.0) {
                    best = leg;
                    ux = cx;
                    uz = cz;
                }
                if (leg >= want) break;
            }
            ipDist = best;
            captured = false;
            // No axis has room for the leg (a tight range fence): extend away from the aim along the
            // drawn bearing to the fence, turn back, and lock the line from wherever the turn ends,
            // so it starts with no lateral offset. Flying to an IP inside its own turn circle orbits it.
            extend = best < want;
            outbound = extend;
            double c = StrictMath.cos(off), sn = StrictMath.sin(off);
            ox = bx * c - bz * sn;
            oz = bx * sn + bz * c;
        }

        @Override
        public WingReference refAt(double t, WingState s, WingSituation sit) {
            double ax = aimX(sit), az = aimZ(sit);
            double y = runAltitude(s, sit);
            double along = (s.p.x - ax) * ux + (s.p.z - az) * uz;
            if (captured && along > sit.overflyMargin) {
                attempt++;
                plan(s, sit);
                along = (s.p.x - ax) * ux + (s.p.z - az) * uz;
            }
            if (extend && !captured) {
                if (outbound) {
                    double out = (s.p.x - ax) * ox + (s.p.z - az) * oz;
                    boolean atFence = sit.hasFence
                            && StrictMath.hypot(s.p.x - sit.fenceX, s.p.z - sit.fenceZ) >= sit.fenceR - 2.0 * FENCE_INSET;
                    if (out >= Math.min(want, fenceReach(sit, ax, az, ox, oz, FENCE_INSET)) || atFence) outbound = false;
                    else return toward(t, s, s.p.x + ox * 500.0, s.p.z + oz * 500.0, y, af.cruiseSpeed);
                }
                double err = headingError(s, ax, az);
                if (err > TURN_IN_ALIGN) {
                    // The aim inside our turn circle cannot be turned onto: extend again, away from it.
                    if (distance(s, ax, az) < 2.0 * turnRadius && err > StrictMath.toRadians(60.0)) {
                        double d0 = distance(s, ax, az);
                        double vh = StrictMath.sqrt(s.v.x * s.v.x + s.v.z * s.v.z);
                        ox = d0 > 1.0 ? (s.p.x - ax) / d0 : s.v.x / Math.max(vh, 1.0E-3);
                        oz = d0 > 1.0 ? (s.p.z - az) / d0 : s.v.z / Math.max(vh, 1.0E-3);
                        outbound = true;
                        return toward(t, s, s.p.x + ox * 500.0, s.p.z + oz * 500.0, y, af.cruiseSpeed);
                    }
                    return chase(t, s, ax, az, y, af.cruiseSpeed);
                }
                double d = distance(s, ax, az);
                ux = (ax - s.p.x) / Math.max(d, 1.0E-3);
                uz = (az - s.p.z) / Math.max(d, 1.0E-3);
                ipDist = d;
                captured = true;
                along = -d;
            }
            if (!captured) {
                double leg = Math.min(ipDist, fenceReach(sit, ax, az, -ux, -uz, 0.0));
                double ipx = ax - ux * leg, ipz = az - uz * leg;
                double cross = Math.abs((s.p.x - ax) * -uz + (s.p.z - az) * ux);
                double capture = Math.max(1.5 * sit.orbitRadius, 0.3 * (leg - sit.engageRange));
                boolean atIp = distance(s, ipx, ipz) < capture;
                boolean inCorridor = along < -sit.engageRange && along > -1.2 * ipDist && cross < capture
                        && headingError(s, ax, az) < CORRIDOR_ALIGN;
                captured = atIp || inCorridor;
                if (!captured) return toward(t, s, ipx, ipz, y, af.cruiseSpeed);
            }
            return WingReference.flypath(t, new Vector3d(ax + ux * along, y, az + uz * along),
                    new Vector3d(ux * af.cruiseSpeed, 0.0, uz * af.cruiseSpeed), new Vector3d());
        }

        @Override
        public boolean isComplete(WingState s, WingSituation sit, double t) {
            return false;
        }
    }

    /** Shared run bookkeeping: the axis is latched at begin and every exit is measured along it. */
    abstract static class Run implements WingProcedure {

        final WingAirframe af;
        final double g;
        double axisX, axisZ, startX, startZ;
        private double lastTx, lastTz;

        Run(WingAirframe af, double g) {
            this.af = af;
            this.g = g;
        }

        @Override
        public boolean sticky() {
            return true;
        }

        @Override
        public boolean canBegin(WingState s, WingSituation sit) {
            return sit.targetValid;
        }

        /** Where the axis is laid to: the target, or for a bomb the led ground point. */
        abstract double axisX(WingSituation sit);

        abstract double axisZ(WingSituation sit);

        @Override
        public void begin(WingState s, WingSituation sit, double t) {
            double dx = axisX(sit) - s.p.x, dz = axisZ(sit) - s.p.z, d = StrictMath.sqrt(dx * dx + dz * dz);
            double vh = StrictMath.sqrt(s.v.x * s.v.x + s.v.z * s.v.z);
            axisX = d > 1.0E-3 ? dx / d : (vh > 1.0E-3 ? s.v.x / vh : 0.0);
            axisZ = d > 1.0E-3 ? dz / d : (vh > 1.0E-3 ? s.v.z / vh : 1.0);
            startX = s.p.x;
            startZ = s.p.z;
            lastTx = sit.targetX;
            lastTz = sit.targetZ;
        }

        /**
         * Passed the target on the locked axis, the ground coming up faster than the pull-up can
         * absorb, or off the end of the run. A completed bomb stick is deliberately not an exit:
         * the last bomb goes well short of the target, and breaking there pulls up before overflying it.
         */
        @Override
        public boolean isComplete(WingState s, WingSituation sit, double t) {
            if (sit.targetValid) {
                lastTx = sit.targetX;
                lastTz = sit.targetZ;
            }
            double plane = (s.p.x - startX) * axisX + (s.p.z - startZ) * axisZ;
            double target = (lastTx - startX) * axisX + (lastTz - startZ) * axisZ;
            if (plane > target + sit.overflyMargin) return true;
            // What the pull-out crosses: the corridor ahead, straight and along the current turn.
            // Towers to the side are the break's (a straight climb until it is above them); ending
            // every dive above them kept a gun run out of reach of a target among tall trees.
            double clearance = s.p.y - groundRef(sit, Math.max(PULLUP_PROBE, s.v.length() * af.tRecover));
            double drop = Math.max(Math.max(0.0, -s.v.y) * sit.pullupLead,
                    TerrainGuard.pullOutDrop(af, g, s.v.length(), s.v.y));
            if (clearance <= sit.minAttackClearance + drop) return true;
            return StrictMath.hypot(s.p.x - startX, s.p.z - startZ) >= sit.runLength;
        }
    }

    /**
     * Gun, rocket or nose-launched missile run: point the weapon line at the led aim point
     * (NOSE_AIM), at run speed, no deeper than the store's delivery angle. The controller's speed
     * hold brakes the dive on its own (the airbrake opens when the throttle is closed and still
     * too fast), which is what buys the gun tracking time.
     */
    static final class AttackDive extends Run {

        /** Boresight error that starts a roll-in, and the one it hands back to nose aiming at, rad. */
        private static final double ROLL_IN_ENTER = StrictMath.toRadians(40.0), ROLL_IN_EXIT = StrictMath.toRadians(18.0);
        private static final Vector3d FORWARD = new Vector3d(0.0, 0.0, 1.0);
        private boolean rollIn;

        AttackDive(WingAirframe af, double g) {
            super(af, g);
        }

        @Override
        public WingProcedureId id() {
            return WingProcedureId.ATTACK_DIVE;
        }

        @Override
        double axisX(WingSituation sit) {
            return sit.targetX;
        }

        @Override
        double axisZ(WingSituation sit) {
            return sit.targetZ;
        }

        /** The nose direction to fly: the goal's boresight-corrected one, clamped to the dive limit. */
        Vector3d aim(WingState s, WingSituation sit) {
            Vector3d a = sit.hasAimDir ? new Vector3d(sit.aimDirX, sit.aimDirY, sit.aimDirZ)
                    : new Vector3d(sit.targetX - s.p.x, sit.targetY - s.p.y, sit.targetZ - s.p.z);
            if (a.lengthSquared() < 1.0E-9) a.set(axisX, 0.0, axisZ);
            a.normalize();
            double h = StrictMath.sqrt(a.x * a.x + a.z * a.z);
            double el = StrictMath.atan2(a.y, h);
            if (el < -sit.maxDive && h > 1.0E-6) {
                double c = StrictMath.cos(sit.maxDive);
                a.set(a.x / h * c, -StrictMath.sin(sit.maxDive), a.z / h * c);
            }
            return a;
        }

        @Override
        public WingReference refAt(double t, WingState s, WingSituation sit) {
            Vector3d a = aim(s, sit);
            Vector3d v = new Vector3d(axisX * af.runSpeed, 0.0, axisZ * af.runSpeed);
            if (af.nMax >= 3.0) {
                // Far off the nose: put the lift vector on the aim point and pull (a roll-in), rather
                // than pushing the nose round on negative g. Inverted when the target is below.
                Vector3d ab = new Quaterniond(s.q).conjugate().transform(new Vector3d(a));
                double off = ab.angle(FORWARD);
                rollIn = off > (rollIn ? ROLL_IN_EXIT : ROLL_IN_ENTER);
                if (rollIn) {
                    double phi = StrictMath.toRadians(McPose.toEuler(s.q, null).rollDeg());
                    double n = Math.min(Math.min(0.8 * af.nMax, af.breakG), 1.0 + 3.0 * off);
                    return WingReference.attitude(t, new Vector3d(s.p), v, phi + StrictMath.atan2(-ab.x, ab.y), n);
                }
            }
            return WingReference.noseAim(t, new Vector3d(s.p), v, a);
        }

        @Override
        public boolean fireWindow(WingState s, WingSituation sit) {
            Vector3d nose = s.q.transform(new Vector3d(0.0, 0.0, 1.0));
            return nose.angle(aim(s, sit)) < Math.max(af.coneHi - af.coneLo, StrictMath.toRadians(4.0));
        }
    }

    /**
     * Level bombing pass (and the grid-mark pass, which is the same thing aimed at dirt): fly the
     * locked axis as a LINE through the led ground aim point at the briefed height, slowed for the
     * release and back to cruise once the stick is gone. Steering by line, not by heading, is what
     * removes the lateral offset that is the whole miss for a store aimed by when it is released.
     * The release itself is the goal's (it solves the drop from the hull's own velocity).
     */
    static final class AttackLevel extends Run {

        /** Pursue the aim point until it is inside this fraction of the release lead. */
        private static final double PURSUIT_LEAD = 0.7;
        private final boolean mark;
        private final double vSlow;
        private boolean held;
        private double holdX = Double.NaN, holdZ = Double.NaN;

        AttackLevel(WingAirframe af, double g, boolean mark) {
            super(af, g);
            this.mark = mark;
            this.vSlow = Math.max(1.3 * AeroModel.stallSpeed(af, g, WingAirframe.RHO0, 0.0), 0.85 * af.runSpeed);
        }

        @Override
        public WingProcedureId id() {
            return mark ? WingProcedureId.ATTACK_MARK : WingProcedureId.ATTACK_LEVEL;
        }

        @Override
        double axisX(WingSituation sit) {
            return sit.levelDelivery ? sit.bombAimX : sit.targetX;
        }

        @Override
        double axisZ(WingSituation sit) {
            return sit.levelDelivery ? sit.bombAimZ : sit.targetZ;
        }

        @Override
        public WingReference refAt(double t, WingState s, WingSituation sit) {
            double lx = axisX(sit), lz = axisZ(sit);
            double along = (s.p.x - lx) * axisX + (s.p.z - lz) * axisZ;
            double speed = sit.stickComplete || !sit.levelDelivery ? af.cruiseSpeed : vSlow;
            double y = runAltitude(s, sit);
            // Until the release is near, chase the aim point itself: a level bomb lands where the
            // velocity points, so pursuit lines the impact up at any distance, where a line still
            // being converged onto throws it sideways (15 m on a short fenced leg). Inside the lead,
            // hold the track: chasing a point passing under the nose is a jink at the release.
            if (!sit.stickComplete && distance(s, lx, lz) > PURSUIT_LEAD * releaseLead(s, sit)) {
                if (!held) return chase(t, s, lx, lz, y, speed);
            }
            if (!held) {
                double vh = StrictMath.sqrt(s.v.x * s.v.x + s.v.z * s.v.z);
                if (vh > 1.0E-3) {
                    holdX = s.v.x / vh;
                    holdZ = s.v.z / vh;
                }
                held = true;
            }
            if (!Double.isNaN(holdX)) {
                return WingReference.flypath(t, new Vector3d(s.p.x, y, s.p.z), new Vector3d(holdX * speed, 0.0, holdZ * speed),
                        new Vector3d());
            }
            return WingReference.flypath(t, new Vector3d(lx + axisX * along, y, lz + axisZ * along),
                    new Vector3d(axisX * speed, 0.0, axisZ * speed), new Vector3d());
        }

        /** Ground distance a bomb dropped now travels before impact (no drag, g of the world). */
        private double releaseLead(WingState s, WingSituation sit) {
            double h = Math.max(0.0, s.p.y - (Double.isInfinite(sit.groundBelow) ? s.p.y : sit.groundBelow));
            double vh = StrictMath.sqrt(s.v.x * s.v.x + s.v.z * s.v.z);
            double vy = s.v.y;
            return vh * (vy + StrictMath.sqrt(vy * vy + 2.0 * g * h)) / g;
        }
    }

    /**
     * Reverse for the next pass. Extend along the exit track, climbing to buy back height, with a few
     * hard jinks first when the airframe can pull them; then reverse by a manoeuvre drawn per sortie:
     * <ul>
     * <li><b>Split-S</b>: roll inverted, pull through the vertical, level out the other way. Needs
     *     the height the pull-through loses plus a margin, and a fighter's g.</li>
     * <li><b>Wingover</b>: pull up, roll past ninety and let the nose slice down onto the target side.
     *     Needs speed and room under the ceiling.</li>
     * <li><b>Hard turn</b>: the max-performance level turn back (L1 saturates the bank).</li>
     * </ul>
     * Turning back straight away from overhead puts the target inside the turn circle, so the
     * extension comes first whatever the reversal. Every aerobatic phase has a time cap that falls
     * back to the hard turn, and the terrain guard overrides all of it. Over when headed back at the
     * target at the height the next run starts from (or the ceiling).
     */
    static final class Break implements WingProcedure {

        private enum Phase { EXTEND, ROLL, PULL, CLIMB, SLICE, TURN }

        /** Extend to this multiple of the engage range before turning back (drawn in [MIN, MIN+SPAN]). */
        private static final double EXTEND_MIN = 0.9, EXTEND_SPAN = 0.6;
        /** Never extend longer than this, s (a target that keeps pace must not drag us off). */
        private static final double EXTEND_MAX = 15.0;
        /** Aerobatic phases end on this cap, s, and fall back to the hard turn. */
        private static final double PHASE_MAX = 8.0;
        private static final double SPLIT_S_ROLLED = StrictMath.toRadians(150.0);
        private static final double SPLIT_S_DIPPED = StrictMath.toRadians(-25.0), SPLIT_S_OUT = StrictMath.toRadians(-3.0);
        private static final double WINGOVER_PITCH = StrictMath.toRadians(35.0), WINGOVER_BANK = StrictMath.toRadians(110.0);
        private static final double WINGOVER_NOSE_LOW = StrictMath.toRadians(-15.0);

        private final WingAirframe af;
        private final double g;
        private double began, phaseBegan;
        private double tx, tz, ex, ez, extend;
        private double side, jinkBank, jinkPeriod, jinkEnd, pick;
        private boolean dipped, wantSplitS;
        private Phase phase;

        Break(WingAirframe af, double g) {
            this.af = af;
            this.g = g;
        }

        @Override
        public WingProcedureId id() {
            return WingProcedureId.BREAK;
        }

        @Override
        public boolean sticky() {
            return true;
        }

        @Override
        public void begin(WingState s, WingSituation sit, double t) {
            began = phaseBegan = t;
            tx = sit.targetX;
            tz = sit.targetZ;
            double vh = StrictMath.sqrt(s.v.x * s.v.x + s.v.z * s.v.z);
            ex = vh > 1.0E-3 ? s.v.x / vh : 0.0;
            ez = vh > 1.0E-3 ? s.v.z / vh : 1.0;
            extend = EXTEND_MIN + EXTEND_SPAN * draw(sit, 20);
            side = draw(sit, 21) < 0.5 ? -1.0 : 1.0;
            // A flight leader flies a plain reversal its wingmen can hold slot through.
            int jinks = af.nMax >= 3.0 && !sit.flightLead ? (int) (4.0 * draw(sit, 22)) : 0;
            jinkPeriod = 0.8 + 0.6 * draw(sit, 23);
            jinkBank = StrictMath.toRadians(55.0 + 25.0 * draw(sit, 24));
            jinkEnd = began + jinks * jinkPeriod;
            pick = draw(sit, 25);
            wantSplitS = af.nMax >= 4.0 && pick < 0.4 && !sit.flightLead;
            dipped = false;
            phase = Phase.EXTEND;
        }

        private double recoverY(WingSituation sit) {
            double y = Double.isNaN(sit.cruiseY) ? Double.NEGATIVE_INFINITY : sit.cruiseY;
            if (!Double.isInfinite(sit.groundBelow)) y = Math.max(y, sit.groundBelow + sit.entryAgl);
            return Math.min(y, sit.ceilingY);
        }

        private double pullG() {
            return Math.min(0.85 * af.nMax, af.breakG);
        }

        /**
         * Height above ground a split-S needs: the half loop at the pull g and the roll's sink, sized
         * at the top speed since the dive accelerates through the bottom, plus a margin. Inverted, the
         * terrain guard has to roll upright before it can pull, so it cannot save one begun too low.
         */
        private double splitSNeed() {
            double n = Math.max(1.5, pullG());
            return 2.0 * af.vMax * af.vMax / (g * (n - 1.0)) + 0.5 * af.vMax + 3.0 * TerrainGuard.CLEARANCE;
        }

        /** Height over the highest thing the split-S will pass over (it reverses within about its own loss). */
        private double obstacleAgl(WingState s, WingSituation sit) {
            return s.p.y - groundRef(sit, splitSNeed());
        }

        private void to(Phase next, double t) {
            phase = next;
            phaseBegan = t;
        }

        /** The reversal for this pass, drawn once the extension is over and the height is known. */
        private Phase reversal(WingState s, WingSituation sit, double t) {
            double v = s.v.length();
            boolean splitS = wantSplitS && obstacleAgl(s, sit) >= splitSNeed() && !Double.isInfinite(sit.groundBelow);
            boolean wingover = af.nMax >= 3.0 && v >= 0.9 * af.cruiseSpeed && s.p.y + 60.0 < sit.ceilingY;
            // Among rooftops, on the range fence, or leading a flight, only the plain turn: the
            // aerobatics carry on outward and down, and a flight cannot follow them in slot.
            if (s.p.y < sit.localTop + 2.0 * TerrainGuard.CLEARANCE || sit.flightLead) return Phase.TURN;
            if (sit.hasFence && StrictMath.hypot(s.p.x - sit.fenceX, s.p.z - sit.fenceZ) >= sit.fenceR - 2.0 * FENCE_INSET) {
                return Phase.TURN;
            }
            if (splitS) return Phase.ROLL;
            if (wingover && pick < 0.75) {
                // Slice toward the target's side of the extension track.
                double cross = ex * (tz - s.p.z) - ez * (tx - s.p.x);
                side = cross > 0.0 ? 1.0 : -1.0;
                return Phase.CLIMB;
            }
            return Phase.TURN;
        }

        @Override
        public WingReference refAt(double t, WingState s, WingSituation sit) {
            if (sit.targetValid) {
                tx = sit.targetX;
                tz = sit.targetZ;
            }
            double y = Math.max(recoverY(sit), Math.min(s.p.y, sit.ceilingY));
            // A split-S is drawn before the height for it exists: the extension climbs to it.
            boolean splitRoom = !wantSplitS || Double.isInfinite(sit.groundBelow) || obstacleAgl(s, sit) >= splitSNeed();
            if (wantSplitS && !Double.isInfinite(sit.groundBelow)) {
                y = Math.max(y, Math.min(s.p.y - obstacleAgl(s, sit) + splitSNeed() + 5.0, sit.ceilingY));
            }
            double v = s.v.length();
            double gamma = StrictMath.asin(Math.max(-1.0, Math.min(1.0, s.v.y / Math.max(v, 1.0))));
            Vector3d here = new Vector3d(s.p);
            Vector3d vel = new Vector3d(s.v).normalize(af.cruiseSpeed);
            // Among rooftops nothing but a straight climb: jinks and reversals turn into them.
            boolean low = s.p.y < sit.localTop + TerrainGuard.CLEARANCE;
            if (low) {
                y = Math.max(y, Math.min(sit.localTop + 2.0 * TerrainGuard.CLEARANCE, sit.ceilingY));
                jinkEnd = Math.min(jinkEnd, t);
            }
            if (phase == Phase.EXTEND) {
                boolean far = distance(s, tx, tz) >= extend * sit.engageRange;
                boolean climbed = agl(s, sit) >= 0.5 * sit.entryAgl || s.p.y >= sit.ceilingY - 2.0;
                boolean fence = sit.hasFence && StrictMath.hypot(s.p.x - sit.fenceX, s.p.z - sit.fenceZ) >= sit.fenceR - FENCE_INSET;
                if (((far && climbed && splitRoom && t >= jinkEnd) || fence || t - began > EXTEND_MAX) && (!low || fence)) {
                    to(reversal(s, sit, t), t);
                }
            } else if (phase != Phase.TURN && t - phaseBegan > PHASE_MAX) {
                to(Phase.TURN, t);
            }
            switch (phase) {
                case EXTEND -> {
                    if (t < jinkEnd) {
                        // A jink is a level weave: no steeper than the wing can hold level, or each
                        // reversal sinks (a light plane jinking at 80 degrees ended among the towers).
                        double sign = ((int) ((t - began) / jinkPeriod) % 2 == 0) ? side : -side;
                        double bank = Math.min(jinkBank, levelTurnBank(af, g, v));
                        double n = Math.min(loadAvailable(af, g, v), 1.05 / StrictMath.cos(bank));
                        return WingReference.attitude(t, here, vel, sign * bank, n);
                    }
                    return toward(t, s, s.p.x + ex * 500.0, s.p.z + ez * 500.0, y, af.cruiseSpeed);
                }
                case ROLL -> {
                    double roll = StrictMath.toRadians(McPose.toEuler(s.q, null).rollDeg());
                    if (Math.abs(roll) >= SPLIT_S_ROLLED) to(Phase.PULL, t);
                    return WingReference.attitude(t, here, vel, side * Math.PI, 0.3);
                }
                case PULL -> {
                    if (gamma < SPLIT_S_DIPPED) dipped = true;
                    if (dipped && gamma > SPLIT_S_OUT) {
                        to(Phase.TURN, t);
                        return toward(t, s, tx, tz, y, af.cruiseSpeed);
                    }
                    return WingReference.attitude(t, here, vel, Double.NaN, pullG());
                }
                case CLIMB -> {
                    if (gamma >= WINGOVER_PITCH) to(Phase.SLICE, t);
                    return WingReference.attitude(t, here, vel, 0.0, Math.min(0.8 * af.nMax, pullG()));
                }
                case SLICE -> {
                    // Over the top and coming round: done. Or the nose has dropped well below the
                    // horizon whatever the heading: a wingover ends near level, not in a dive.
                    if ((gamma < 0.0 && headingError(s, tx, tz) < StrictMath.toRadians(70.0)) || gamma < WINGOVER_NOSE_LOW) {
                        to(Phase.TURN, t);
                        return toward(t, s, tx, tz, y, af.cruiseSpeed);
                    }
                    return WingReference.attitude(t, here, vel, side * WINGOVER_BANK, 1.5);
                }
                default -> {
                    return toward(t, s, tx, tz, y, af.cruiseSpeed);
                }
            }
        }

        @Override
        public boolean isComplete(WingState s, WingSituation sit, double t) {
            boolean high = agl(s, sit) >= sit.entryAgl || s.p.y >= sit.ceilingY - 2.0;
            return phase == Phase.TURN && high && headingError(s, tx, tz) < TURN_ALIGN;
        }

        @Override
        public boolean fireWindow(WingState s, WingSituation sit) {
            return false;
        }
    }

    /** A draw in [0, 1) from the sortie seed; each salt is an independent stream. */
    static double draw(WingSituation sit, int salt) {
        return (mix(sit.sortie ^ (0xD1B54A32D192ED03L * salt)) >>> 11) * 0x1.0p-53;
    }

    static double distance(WingState s, double x, double z) {
        double dx = x - s.p.x, dz = z - s.p.z;
        return StrictMath.sqrt(dx * dx + dz * dz);
    }

    /** One SplitMix64 step (the golden-gamma add keeps key 0 off a fixed point). */
    static long mix(long key) {
        long z = key + 0x9E3779B97F4A7C15L;
        z ^= z >>> 30;
        z *= 0xBF58476D1CE4E5B9L;
        z ^= z >>> 27;
        z *= 0x94D049BB133111EBL;
        z ^= z >>> 31;
        return z;
    }
}
