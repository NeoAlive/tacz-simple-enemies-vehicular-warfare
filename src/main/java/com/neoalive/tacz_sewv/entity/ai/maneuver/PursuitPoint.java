package com.neoalive.tacz_sewv.entity.ai.maneuver;

/**
 * Where a wheeled hull aims: the route polyline from the hull through the remaining nodes, sampled
 * {@link #SPREAD} blocks either side of the lookahead distance and averaged. On a straightened route that is a
 * point on the line; on a grid staircase the average reads the one-block steps as the line they approximate.
 * Pure, so the driver and the self-check run the same code.
 */
public final class PursuitPoint {

    public static final double SPREAD = 3.0;

    private PursuitPoint() {}

    /** {@code {x, z}} for a hull at {@code (hx, hz)} on the route {@code xs/zs} from node {@code from}, or null when there is none. */
    public static double[] along(double[] xs, double[] zs, int from, int to, double hx, double hz, double ld) {
        if (from >= to) return null;
        double sx = 0.0;
        double sz = 0.0;
        for (double d : new double[] {Math.max(0.0, ld - SPREAD), ld, ld + SPREAD}) {
            double[] p = at(xs, zs, from, to, hx, hz, d);
            sx += p[0];
            sz += p[1];
        }
        return new double[] {sx / 3.0, sz / 3.0};
    }

    /**
     * The point {@code d} blocks along the polyline, or its last node when it is shorter. Distance runs from the
     * hull's foot on the leg it is on (previous node to {@code from}), not from the hull: measured from the hull,
     * a hull that cut inside a corner was sent back to the corner node before the next leg.
     */
    public static double[] at(double[] xs, double[] zs, int from, int to, double hx, double hz, double d) {
        double px = hx;
        double pz = hz;
        if (from > 0) {
            double ax = xs[from - 1];
            double az = zs[from - 1];
            double lx = xs[from] - ax;
            double lz = zs[from] - az;
            double len2 = lx * lx + lz * lz;
            if (len2 > 1.0E-9) {
                double t = Math.max(0.0, Math.min(1.0, ((hx - ax) * lx + (hz - az) * lz) / len2));
                px = ax + lx * t;
                pz = az + lz * t;
            }
        }
        double acc = 0.0;
        for (int i = from; i < to; i++) {
            double seg = StrictMath.hypot(xs[i] - px, zs[i] - pz);
            if (seg > 1.0E-9 && acc + seg >= d) {
                double t = (d - acc) / seg;
                return new double[] {px + (xs[i] - px) * t, pz + (zs[i] - pz) * t};
            }
            acc += seg;
            px = xs[i];
            pz = zs[i];
        }
        return new double[] {xs[to - 1], zs[to - 1]};
    }
}
