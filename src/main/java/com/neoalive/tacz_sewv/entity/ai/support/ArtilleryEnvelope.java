package com.neoalive.tacz_sewv.entity.ai.support;

/**
 * Pure envelope judgement for an artillery lay: can this gun put a round on a point offset
 * {@code (dx, dy, dz)} from its muzzle, and if not, which stop is in the way. No Minecraft,
 * StrictMath only. {@code ./gradlew selfCheckArtillery}.
 */
public final class ArtilleryEnvelope {

    private ArtilleryEnvelope() {}

    public enum Kind {
        /** A root fits the stops (and the traverse). */
        OK,
        /** The arc needs less elevation than the depression stop allows: too close or too far below. */
        DEPRESSION,
        /** The arc needs more elevation than the elevation stop allows: too far or too far above. */
        ELEVATION,
        /** No arc reaches at any elevation. */
        OUT_OF_RANGE,
        /** Bearing outside the turret's yaw stops; the hull has to turn. */
        TRAVERSE,
        /** Guided launcher: closer than its minimum range. */
        MIN_RANGE,
        /** Guided launcher: past its maximum range. */
        MAX_RANGE;

        public boolean fires() {
            return this == OK;
        }
    }

    /**
     * {@code neededDeg}: elevation the lay needs (NaN when none exists), or for TRAVERSE the bearing
     * off the bow. {@code limitDeg}: the stop it hit (NaN when none applies). {@code range}:
     * horizontal distance in blocks.
     */
    public record Verdict(Kind kind, double neededDeg, double limitDeg, double range) {
        public boolean fires() {
            return this.kind.fires();
        }
    }

    /**
     * Ballistic gun. {@code relYawDeg} is the bearing to the target off the hull's bow (-180..180),
     * {@code yawMinDeg}/{@code yawMaxDeg} the turret's traverse stops; pass NaN stops for a turret
     * that turns all the way round.
     */
    public static Verdict ballistic(double dx, double dy, double dz, double v, double g,
                                    double minPitchDeg, double maxPitchDeg,
                                    double relYawDeg, double yawMinDeg, double yawMaxDeg) {
        double range = StrictMath.sqrt(dx * dx + dz * dz);
        double[][] r = BallisticArc.roots(dx, dy, dz, v, g);
        if (r.length == 0) return new Verdict(Kind.OUT_OF_RANGE, Double.NaN, maxPitchDeg, range);
        double low = Double.NaN;
        boolean fits = false;
        for (double[] root : r) {
            double e = BallisticArc.elevDeg(root[0], root[1], root[2]);
            if (e >= minPitchDeg && e <= maxPitchDeg) fits = true;
            low = Double.isNaN(low) ? e : StrictMath.min(low, e);
        }
        if (!fits) {
            if (low < minPitchDeg) return new Verdict(Kind.DEPRESSION, low, minPitchDeg, range);
            return new Verdict(Kind.ELEVATION, low, maxPitchDeg, range);
        }
        Verdict t = traverse(relYawDeg, yawMinDeg, yawMaxDeg, range);
        return t != null ? t : new Verdict(Kind.OK, low, Double.NaN, range);
    }

    /** Self-laying guided launcher (HIMARS): a range band and nothing else. */
    public static Verdict guided(double dx, double dz, double minRange, double maxRange) {
        double range = StrictMath.sqrt(dx * dx + dz * dz);
        if (range < minRange) return new Verdict(Kind.MIN_RANGE, range, minRange, range);
        if (range > maxRange) return new Verdict(Kind.MAX_RANGE, range, maxRange, range);
        return new Verdict(Kind.OK, Double.NaN, Double.NaN, range);
    }

    private static Verdict traverse(double relYawDeg, double yawMinDeg, double yawMaxDeg, double range) {
        if (Double.isNaN(yawMinDeg) || Double.isNaN(yawMaxDeg) || Double.isNaN(relYawDeg)) return null;
        if (yawMaxDeg - yawMinDeg >= 360.0) return null;
        double rel = wrap(relYawDeg);
        if (rel >= yawMinDeg && rel <= yawMaxDeg) return null;
        double limit = rel < yawMinDeg ? yawMinDeg : yawMaxDeg;
        return new Verdict(Kind.TRAVERSE, rel, limit, range);
    }

    /** Degrees into -180..180. */
    public static double wrap(double deg) {
        double d = deg % 360.0;
        if (d > 180.0) d -= 360.0;
        if (d < -180.0) d += 360.0;
        return d;
    }

    /** RPM to whole ticks between rounds, at least one. Non-positive RPM falls back to {@code fallback}. */
    public static int salvoIntervalTicks(double rpm, int fallback) {
        if (!(rpm > 0.0) || !Double.isFinite(rpm)) return fallback;
        return (int) StrictMath.max(1L, (long) StrictMath.ceil(1200.0 / rpm));
    }
}
