package com.neoalive.tacz_sewv.wing.avoid;

import java.util.function.DoubleBinaryOperator;

import com.neoalive.tacz_sewv.wing.guidance.WingSituation;

/**
 * Fills the snapshot's ground samples ahead. Each sample is the highest column over its whole
 * segment, not one column at its end: a tower narrower than a segment (37 blocks at 50 m/s) sat
 * between point samples and the guard never saw it. In the near field it walks two paths, the
 * straight line and the arc the current turn rate is flying (a banked turn curves into columns the
 * straight line never crosses), each across a corridor that widens with range; the far field is the
 * centreline and the wingtips. Heights come from {@code height(x, z)}, -infinity when unloaded.
 */
public final class FloorSampler {

    /** Dense sampling covers this much flight ahead, s. */
    static final double DENSE_SECONDS = 6.0;
    /** Corridor half width, m, and its spread per metre of range in the dense field. */
    static final double HALF_WIDTH = 4.0, SPREAD = 0.06;
    /** The arc is followed through at most this much turn, rad. */
    static final double MAX_ARC = Math.PI;

    private FloorSampler() {}

    /**
     * Samples from (x, z) along (ux, uz) (unit) at ground speed {@code vh} (m/s), turning at
     * {@code turnRate} rad/s (positive rotates the heading from +x toward +z).
     */
    public static void fill(WingSituation sit, double x, double z, double ux, double uz, double vh, double turnRate,
                            DoubleBinaryOperator height) {
        double step = Math.max(8.0, vh * WingSituation.FLOOR_SECONDS_PER_SAMPLE);
        sit.floorStep = step;
        sit.floor = new double[WingSituation.FLOOR_SAMPLES];
        double dense = Math.max(64.0, vh * DENSE_SECONDS);
        double k = Double.isFinite(turnRate) && vh > 1.0 ? turnRate / vh : 0.0;
        boolean arc = Math.abs(k) * dense > 0.05;
        // The arc walker: position and heading, advanced in alongStep increments.
        double axp = x, azp = z, ahx = ux, ahz = uz, walked = 0.0;
        for (int i = 0; i < sit.floor.length; i++) {
            double d0 = i * step, d1 = (i + 1) * step;
            boolean near = d0 < dense;
            double alongStep = near ? 3.0 : 8.0;
            double best = Double.NEGATIVE_INFINITY;
            for (double d = d0 + alongStep; d <= d1 + 1.0E-6; d += alongStep) {
                double w = HALF_WIDTH + (near ? SPREAD * d : 0.0);
                double latStep = near ? 4.0 : w;
                best = Math.max(best, row(x + ux * d, z + uz * d, ux, uz, w, latStep, height));
                if (near && arc) {
                    double ds = d - walked;
                    double turn = Math.abs(k) * walked < MAX_ARC ? k * ds : 0.0;
                    double c = StrictMath.cos(turn), sn = StrictMath.sin(turn);
                    double nx = ahx * c - ahz * sn, nz = ahx * sn + ahz * c;
                    axp += 0.5 * (ahx + nx) * ds;
                    azp += 0.5 * (ahz + nz) * ds;
                    ahx = nx;
                    ahz = nz;
                    walked = d;
                    best = Math.max(best, row(axp, azp, ahx, ahz, w, latStep, height));
                }
            }
            sit.floor[i] = best;
        }
    }

    /**
     * Highest column within {@code radius} of (x, z), sampled every {@code spacing} metres: the
     * rooftops a pull-out and the turns after it will have to clear, in every direction, not just
     * ahead. A dive into a street lined with towers otherwise ends at street level.
     */
    public static double localTop(double x, double z, double radius, double spacing, DoubleBinaryOperator height) {
        return localTop(x, z, radius, spacing, Double.POSITIVE_INFINITY, height, (sx, sy, sz) -> true);
    }

    /** Whether the block at (x, y, z) is solid. */
    @FunctionalInterface
    public interface Solid {
        boolean at(double x, double y, double z);
    }

    /**
     * As above, but a column topping out at or above {@code cap} counts only if it is solid at
     * {@code cap}: a tower beside the run is a wall to clear, a floating island over it is not, and
     * counting the island would put the floor above the run's own entry and void every dive.
     */
    public static double localTop(double x, double z, double radius, double spacing, double cap,
                                  DoubleBinaryOperator height, Solid solid) {
        double best = Double.NEGATIVE_INFINITY;
        for (double dx = -radius; dx <= radius + 1.0E-6; dx += spacing) {
            for (double dz = -radius; dz <= radius + 1.0E-6; dz += spacing) {
                if (dx * dx + dz * dz > radius * radius) continue;
                double h = height.applyAsDouble(x + dx, z + dz);
                if (h < cap || solid.at(x + dx, cap, z + dz)) best = Math.max(best, h);
            }
        }
        return best;
    }

    /** Highest column on the row across (hx, hz) through (cx, cz), half width {@code w}. */
    private static double row(double cx, double cz, double hx, double hz, double w, double latStep, DoubleBinaryOperator height) {
        double best = Double.NEGATIVE_INFINITY;
        for (double o = -w; o <= w + 1.0E-6; o += latStep) best = Math.max(best, height.applyAsDouble(cx - hz * o, cz + hx * o));
        return best;
    }
}
