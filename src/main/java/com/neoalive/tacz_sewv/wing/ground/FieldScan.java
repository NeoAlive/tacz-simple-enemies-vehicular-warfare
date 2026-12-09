package com.neoalive.tacz_sewv.wing.ground;

import java.util.List;
import java.util.function.DoubleBinaryOperator;

import com.neoalive.tacz_sewv.wing.physics.WingAirframe;
import com.neoalive.tacz_sewv.wing.physics.WingGear;

/**
 * A search for somewhere to put an aircraft down: rings out from below it, inside the distance it can
 * glide, testing eight headings at each candidate for a line long enough to land and stop on that is
 * flat, dry and loaded, with an approach end clear of the glidepath. Incremental: each {@link #step}
 * reads at most its budget of columns, so a whole search is spread over a few ticks.
 *
 * <p>Pure. The world side hands in the surface height ({@code -infinity} where unloaded) and a dry test.
 */
public final class FieldScan {

    /** Ring and candidate spacing, m; samples along a line, m. */
    static final double RING = 24.0, SAMPLE = 2.0;
    /** Flatness: largest step between samples, and largest range over the line, m. */
    static final double MAX_STEP = 1.0, MAX_RANGE = 2.5;
    /** How far back the approach end is checked, m, and the clearance it needs over the path, m. */
    static final double APPROACH_CHECK = 48.0, APPROACH_CLEAR = 2.0;
    /** Share of the still-air glide distance a search counts on, and the farthest it looks, m. */
    static final double REACH = 0.8, MAX_REACH = 400.0;

    public interface Dry {
        boolean dry(double x, double z);
    }

    /** A line found: the strip it makes, how flat it is, and whether it is full length. */
    public record Site(Runway runway, double range, boolean full) {}

    private final double cx, cz, reach, length, width, tanG;
    private final DoubleBinaryOperator height;
    private final Dry dry;
    private double ring, angle;
    private int heading;
    private Site best, fallback;
    private boolean done;
    private int reads;

    /**
     * @param x, z     where the search is centred (under the aircraft)
     * @param agl      height above the ground there, m
     * @param height   surface height, -infinity where unloaded
     */
    public FieldScan(WingAirframe af, double g, double rho, double x, double z, double agl,
                     DoubleBinaryOperator height, Dry dry) {
        this.cx = x;
        this.cz = z;
        double ld = com.neoalive.tacz_sewv.wing.physics.AeroModel.bestGlide(af)[0];
        this.reach = Math.max(RING, Math.min(MAX_REACH, REACH * agl * ld));
        this.length = requiredLength(af, g, rho);
        this.width = Math.max(4.0, af.track + 2.0);
        this.tanG = StrictMath.tan(af.glideslope);
        this.height = height;
        this.dry = dry;
    }

    /** A field strip long enough to aim, float and stop on, m. */
    public static double requiredLength(WingAirframe af, double g, double rho) {
        double stop = WingGear.stopDistance(af, g, rho, af.approachSpeed, 1.0, 0.0);
        return 2.0 * stop + af.flareHeight / StrictMath.tan(af.glideslope) + 20.0;
    }

    public boolean done() {
        return done;
    }

    public int reads() {
        return reads;
    }

    /** The best full-length line, else the flattest dry one, else null. */
    public Site result() {
        return best != null ? best : fallback;
    }

    /** Read at most {@code budget} columns; true when the search is finished. */
    public boolean step(int budget) {
        int start = reads;
        while (!done && reads - start < budget) {
            double cxp = cx + StrictMath.sin(angle) * ring, czp = cz + StrictMath.cos(angle) * ring;
            test(cxp, czp, heading * Math.PI / 4.0);
            if (++heading == 8) {
                heading = 0;
                double around = ring < 1.0 ? 2.0 * Math.PI : RING / ring;
                angle += around;
                if (angle >= 2.0 * Math.PI - 1.0E-9) {
                    angle = 0.0;
                    ring += RING;
                    // The nearest ring that holds a full-length line is good enough: nearer is safer.
                    if (best != null || ring > reach) done = true;
                }
            }
        }
        return done;
    }

    private double read(double x, double z) {
        reads++;
        return height.applyAsDouble(x, z);
    }

    /** Coarse pass spacing along the centre line, m. */
    static final double COARSE = 8.0;

    private void test(double mx, double mz, double h) {
        double dx = StrictMath.sin(h), dz = StrictMath.cos(h), rx = -dz, rz = dx;
        double half = 0.5 * length;
        // Coarse: the longest flat, dry, loaded run on the centre line, a few reads.
        int nc = (int) StrictMath.ceil(length / COARSE);
        int runStart = 0, bestStart = -1, bestLen = 0;
        double lo = Double.NaN, hi = Double.NaN;
        for (int i = 0; i <= nc; i++) {
            double a = -half + i * COARSE;
            double sx = mx + dx * a, sz = mz + dz * a;
            double v = read(sx, sz);
            boolean ok = Double.isFinite(v) && dry.dry(sx, sz);
            if (!ok) {
                runStart = i + 1;
                lo = hi = Double.NaN;
            } else if (Double.isNaN(lo) || Math.max(hi, v) - Math.min(lo, v) > MAX_RANGE) {
                runStart = i;
                lo = hi = v;
            } else {
                lo = Math.min(lo, v);
                hi = Math.max(hi, v);
            }
            if (ok && i - runStart > bestLen) {
                bestLen = i - runStart;
                bestStart = runStart;
            }
            // Not enough strip left for a run worth having.
            if ((nc - runStart) * COARSE < 0.5 * length && bestLen * COARSE < 0.5 * length) return;
        }
        if (bestStart < 0 || bestLen * COARSE < 0.5 * length) return;

        // Fine: three lines across the hull's width every two metres over that run.
        double from = -half + Math.max(0, bestStart - 1) * COARSE, to = Math.min(half, -half + (bestStart + bestLen + 1) * COARSE);
        double top = Double.NEGATIVE_INFINITY, low = Double.POSITIVE_INFINITY, prev = Double.NaN;
        double first = Double.NaN, good = 0.0;
        for (double a = from; a <= to + 1.0E-9; a += SAMPLE) {
            double y = Double.NEGATIVE_INFINITY;
            boolean ok = true;
            for (int k = -1; k <= 1 && ok; k++) {
                double sx = mx + dx * a + rx * k * 0.5 * width, sz = mz + dz * a + rz * k * 0.5 * width;
                double v = read(sx, sz);
                ok = Double.isFinite(v) && dry.dry(sx, sz);
                y = Math.max(y, v);
            }
            boolean flat = ok && (Double.isNaN(prev) || Math.abs(y - prev) <= MAX_STEP)
                    && Math.max(top, y) - Math.min(low, y) <= MAX_RANGE;
            if (!flat) {
                if (!Double.isNaN(first)) break;
                if (ok) {
                    prev = y;
                    top = low = y;
                }
                continue;
            }
            if (Double.isNaN(first)) first = a;
            prev = y;
            top = Math.max(top, y);
            low = Math.min(low, y);
            good = a - first + SAMPLE;
        }
        if (Double.isNaN(first) || good < 0.5 * length) return;
        good = Math.min(good, length);
        boolean full = good >= length - SAMPLE;
        double tx = mx + dx * first, tz = mz + dz * first;
        // The approach end: nothing standing into the glidepath behind the threshold. A short fallback
        // skips it: a last-resort site with a rough run-up beats none.
        for (double back = RING; full && back <= APPROACH_CHECK; back += RING) {
            double v = read(tx - dx * back, tz - dz * back);
            // Below the path with room to spare; level ground at the threshold's height is always fine.
            if (Double.isFinite(v) && v > top + Math.max(0.5, back * tanG - APPROACH_CLEAR)) return;
        }
        Runway rw = new Runway(tx, top, tz, dx, dz, good, width, 0.0, false, good, 0.0, List.of());
        Site site = new Site(rw, top - low, full);
        if (full) {
            if (best == null || site.range() < best.range()) best = site;
        } else if (fallback == null || good > fallback.runway().length()) {
            fallback = site;
        }
    }
}
