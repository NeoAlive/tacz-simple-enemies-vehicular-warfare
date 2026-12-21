package com.neoalive.tacz_sewv.entity.ai.maneuver;

/**
 * SuperbWarfare's wheeled steering as a pure model. A steered hull follows a bicycle arc: a held key
 * slews the front wheels to full lock in a few ticks, and the arc is then {@code curvature * fraction}
 * whatever the speed, until the tyres run out and SBW opens the lock to hold a lateral limit.
 *
 * <p>The one per hull number is {@code s}, the full lock curvature at a crawl in 1/blocks. The
 * steering state is a fraction of the current lock in [-1, 1], left positive.
 *
 * <p>The slew still matters: a switch to the opposite key takes twice as long as a turn in, so a
 * {@link Table} is the model stepped from one start state until it settles; past its end the hull is
 * at constant curvature and the remainder is summed in closed form tick by tick. The composition
 * equals naive stepping, which {@code ManeuverSelfCheck} asserts.
 *
 * <p>Local frame throughout: {@code a} forward, {@code l} LEFT, {@code psi} left-positive. A
 * table is built for a bow swinging left while driving forward; right is the exact mirror and
 * reverse negates the translation (the bow swings the other way astern, which the mirrored keys
 * cancel), so symmetry holds by construction rather than by matching arithmetic.
 */
public final class WheelTurnModel {

    /** Share of full lock one tick on a key moves the wheels. Hulls take 3 to 8 ticks. */
    static final double SLEW = 0.2;
    /** Lateral limit SBW opens the lock for, blocks per tick squared (about 6 m/s2). */
    static final double LATERAL = 0.015;
    /** Afloat a wheeled hull answers the helm about half as well. */
    static final double FLUID_SHARE = 0.5;
    /** Bends gentler than this are driven straight, or the keys chase every step of a grid path. */
    private static final double STRAIGHT = 0.004;
    /** r_min is quoted at the top of the planning speed band, the widest end. */
    static final double RMIN_SPEED = ManeuverPlanner.PLAN_SPEED_MAX;

    private static final int MAX_TABLE_TICKS = 400;
    private static final double SETTLE_EPS = 1.0E-12;

    /** Rudder state a segment starts from. */
    public enum Start {
        /** No key held (first segment). */
        REST,
        /** Settled on the opposite key (a key switch: every boundary of a three-point turn). */
        OPPOSITE,
        /** Settled on the same key (direction flips, key held: a wiggle). */
        SAME
    }

    private WheelTurnModel() {}

    /** Curvature full lock really gives at speed {@code v}. */
    public static double curvature(double s, double v, boolean fluid) {
        double k = fluid ? s * FLUID_SHARE : s;
        return v > 1.0E-6 ? Math.min(k, LATERAL / (v * v)) : k;
    }

    /** Settled full lock radius at {@link #RMIN_SPEED}. NaN for a NaN or non-positive curvature (refuse to plan). */
    public static double rMin(double s, boolean fluid) {
        if (!(s > 0.0) || Double.isInfinite(s)) return Double.NaN;
        return 1.0 / curvature(s, RMIN_SPEED, fluid);
    }

    /** The model stepped from one start state, bow swinging left, driving forward. */
    public static final class Table {
        final double v;
        final double[] a;
        final double[] l;
        final double[] psi;
        /** Settled yaw per tick (rad, left-positive) after the last entry. */
        final double omega;
        final int n;

        private Table(double v, double[] a, double[] l, double[] psi, int n, double omega) {
            this.v = v;
            this.a = a;
            this.l = l;
            this.psi = psi;
            this.n = n;
            this.omega = omega;
        }
    }

    /** Steering key for {@link #step}: bow left, nothing, bow right (driving ahead). */
    public static final int KEY_LEFT = 1;
    public static final int KEY_NONE = 0;
    public static final int KEY_RIGHT = -1;

    /** One tick of the wheels slewing toward the lock {@code key} asks for. */
    public static double step(double frac, int key) {
        return frac + Math.max(-SLEW, Math.min(SLEW, key - frac));
    }

    /** Steering fraction that holds curvature {@code kappa} (1/blocks, left positive) at speed {@code v}. */
    public static double fractionFor(double kappa, double s, double v, boolean fluid) {
        if (Math.abs(kappa) < STRAIGHT) return 0.0;
        return Math.max(-1.0, Math.min(1.0, kappa / curvature(s, v, fluid)));
    }

    /**
     * Top speed (blocks/tick) for a bend of curvature {@code kappa}: what the tyres hold with some
     * margin, and a crawl once the bend needs nearly full lock.
     */
    public static double turnSpeed(double kappa, double s, boolean fluid) {
        double k = Math.abs(kappa);
        if (k < 1.0E-4) return Double.POSITIVE_INFINITY;
        double grip = StrictMath.sqrt(0.8 * LATERAL / k);
        double frac = Math.min(1.0, k / curvature(s, 0.0, fluid));
        double lock = frac < 0.75 ? Double.POSITIVE_INFINITY : 0.5 * (1.0 - frac) + 0.15;
        return Math.max(0.15, Math.min(grip, lock));
    }

    public static Table table(double s, double v, boolean fluid, Start start) {
        double frac = start == Start.REST ? 0.0 : start == Start.SAME ? 1.0 : -1.0;
        double full = v * curvature(s, v, fluid);
        double[] a = new double[MAX_TABLE_TICKS + 1];
        double[] l = new double[MAX_TABLE_TICKS + 1];
        double[] psi = new double[MAX_TABLE_TICKS + 1];
        int n = 0;
        double omega = 0.0;
        for (int k = 1; k <= MAX_TABLE_TICKS; k++) {
            double before = frac;
            frac = step(frac, KEY_LEFT);
            omega = full * frac;
            psi[k] = psi[k - 1] + omega;
            a[k] = a[k - 1] + v * StrictMath.cos(psi[k]);
            l[k] = l[k - 1] + v * StrictMath.sin(psi[k]);
            n = k;
            if (Math.abs(frac - before) < SETTLE_EPS) break;
        }
        return new Table(v, a, l, psi, n, omega);
    }

    /**
     * End of one segment, relative to its own start pose: {@code {a, l, psi, ticks}}, or null when
     * the sweep cannot be reached (a settled yaw rate of ~0). {@code sweep} is the net yaw change
     * in the bow-swing direction, a magnitude; the segment ends on the first (fractional) tick
     * where that is reached — the same test the executor applies to the measured yaw.
     */
    public static double[] segmentEnd(Table t, double sweep, boolean reverse, boolean bowLeft) {
        double a;
        double l;
        double ticks;
        int k = -1;
        for (int i = 0; i <= t.n; i++) {
            if (t.psi[i] >= sweep) { k = i; break; }
        }
        if (k == 0) {
            a = 0.0;
            l = 0.0;
            ticks = 0.0;
        } else if (k > 0) {
            double f = (sweep - t.psi[k - 1]) / (t.psi[k] - t.psi[k - 1]);
            a = t.a[k - 1] + f * (t.a[k] - t.a[k - 1]);
            l = t.l[k - 1] + f * (t.l[k] - t.l[k - 1]);
            ticks = k - 1 + f;
        } else {
            if (!(t.omega > 1.0E-6)) return null;
            double psiN = t.psi[t.n];
            double rest = sweep - psiN;
            int m = (int) StrictMath.floor(rest / t.omega);
            // sum_{j=1..m} v e^{i(psiN + j w)} = v e^{i psiN} e^{iw} (1 - e^{imw}) / (1 - e^{iw})
            double w = t.omega;
            double nr = 1.0 - StrictMath.cos(m * w);
            double ni = -StrictMath.sin(m * w);
            double dr = 1.0 - StrictMath.cos(w);
            double di = -StrictMath.sin(w);
            double den = dr * dr + di * di;
            double qr = (nr * dr + ni * di) / den;
            double qi = (ni * dr - nr * di) / den;
            double c = StrictMath.cos(psiN + w);
            double s = StrictMath.sin(psiN + w);
            double sumA = t.v * (c * qr - s * qi);
            double sumL = t.v * (c * qi + s * qr);
            double f = (rest - m * w) / w;
            double last = psiN + (m + 1) * w;
            a = t.a[t.n] + sumA + f * t.v * StrictMath.cos(last);
            l = t.l[t.n] + sumL + f * t.v * StrictMath.sin(last);
            ticks = t.n + m + f;
        }
        if (reverse) {
            a = -a;
            l = -l;
        }
        double psi = sweep;
        if (!bowLeft) {
            l = -l;
            psi = -psi;
        }
        return new double[] {a + 0.0, l + 0.0, psi + 0.0, ticks};
    }

    /**
     * The segment stepped tick by tick, as {@code {a[], l[], psi[]}} relative to its start pose,
     * thinned to roughly one point per block plus the end point. For the clearance check only.
     */
    public static double[][] segmentSamples(Table t, double sweep, boolean reverse, boolean bowLeft) {
        double[] end = segmentEnd(t, sweep, reverse, bowLeft);
        if (end == null) return null;
        int total = (int) StrictMath.ceil(end[3]);
        int every = Math.max(1, (int) StrictMath.ceil(1.0 / t.v));
        int cap = total / every + 2;
        double[] sa = new double[cap];
        double[] sl = new double[cap];
        double[] sp = new double[cap];
        int count = 0;
        double sign = reverse ? -1.0 : 1.0;
        double mir = bowLeft ? 1.0 : -1.0;
        double pa = 0.0;
        double pl = 0.0;
        double pp = 0.0;
        for (int k = 1; k < total; k++) {
            if (k <= t.n) {
                pa = t.a[k];
                pl = t.l[k];
                pp = t.psi[k];
            } else {
                // settled: constant curvature, stepped (only the few candidates being cleared get here)
                pp += t.omega;
                pa += t.v * StrictMath.cos(pp);
                pl += t.v * StrictMath.sin(pp);
            }
            if (k % every != 0) continue;
            sa[count] = sign * pa + 0.0;
            sl[count] = mir * sign * pl + 0.0;
            sp[count] = mir * pp + 0.0;
            count++;
        }
        sa[count] = end[0];
        sl[count] = end[1];
        sp[count] = end[2];
        count++;
        return new double[][] {
                java.util.Arrays.copyOf(sa, count), java.util.Arrays.copyOf(sl, count), java.util.Arrays.copyOf(sp, count)};
    }
}
