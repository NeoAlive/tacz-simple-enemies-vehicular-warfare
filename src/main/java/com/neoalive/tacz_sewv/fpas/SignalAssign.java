package com.neoalive.tacz_sewv.fpas;

import java.util.ArrayList;
import java.util.List;
import java.util.function.BiPredicate;

/**
 * Who shoots what. Rounds of nearest pairing: each round every ally takes its nearest enemy nobody
 * has claimed yet, the ally with the fewest options left picking first and the closest pair
 * breaking ties, until no ally can take another. Allies left with
 * nothing once the enemies run out double up on their nearest one. So two allies against two enemies
 * split them, one ally against two takes both in order, three against one all take the one.
 * {@code able[a][e]} false keeps that pair apart entirely (a rifleman and a tank). Deterministic:
 * ties break on index.
 */
public final class SignalAssign {

    private SignalAssign() {}

    public static List<List<Integer>> assign(double[][] allies, double[][] enemies) {
        boolean[][] able = new boolean[allies.length][enemies.length];
        for (boolean[] row : able) java.util.Arrays.fill(row, true);
        return assign(allies, enemies, able);
    }

    /** @return per ally, enemy indices in the order they should be engaged (empty if it can take none) */
    public static List<List<Integer>> assign(double[][] allies, double[][] enemies, boolean[][] able) {
        int na = allies.length, ne = enemies.length;
        List<List<Integer>> out = new ArrayList<>(na);
        for (int i = 0; i < na; i++) out.add(new ArrayList<>());
        if (na == 0 || ne == 0) return out;
        boolean[] taken = new boolean[ne];
        boolean progress = true;
        while (progress) {
            progress = false;
            boolean[] moved = new boolean[na];
            while (true) {
                int bestA = -1, bestE = -1, bestOptions = Integer.MAX_VALUE;
                double best = Double.MAX_VALUE;
                for (int a = 0; a < na; a++) {
                    if (moved[a]) continue;
                    // The ally with the fewest targets left picks first, so a choosier unit is not starved.
                    int options = 0;
                    for (int e = 0; e < ne; e++) if (!taken[e] && able[a][e]) options++;
                    if (options == 0 || options > bestOptions) continue;
                    if (options < bestOptions) {
                        bestOptions = options;
                        best = Double.MAX_VALUE;
                    }
                    for (int e = 0; e < ne; e++) {
                        if (taken[e] || !able[a][e]) continue;
                        double d = d2(allies[a], enemies[e]);
                        if (d < best) {
                            best = d;
                            bestA = a;
                            bestE = e;
                        }
                    }
                }
                if (bestA < 0) break;
                moved[bestA] = true;
                taken[bestE] = true;
                out.get(bestA).add(bestE);
                progress = true;
            }
        }
        for (int a = 0; a < na; a++) {
            if (!out.get(a).isEmpty()) continue;
            int bestE = -1;
            double best = Double.MAX_VALUE;
            for (int e = 0; e < ne; e++) {
                if (!able[a][e]) continue;
                double d = d2(allies[a], enemies[e]);
                if (d < best) {
                    best = d;
                    bestE = e;
                }
            }
            if (bestE >= 0) out.get(a).add(bestE);
        }
        return out;
    }

    /** Fraction of the range a unit stops at, so it is just inside it on arrival. */
    public static final double STANDOFF_FRACTION = 0.85;

    /**
     * Where a unit at (ux, uz) stops for a contact at (tx, tz): on its own side, short by the range.
     * Already in range, it stays where it is.
     */
    public static double[] standoff(double ux, double uz, double tx, double tz, double range) {
        double dx = ux - tx, dz = uz - tz;
        double d = Math.hypot(dx, dz);
        double r = range * STANDOFF_FRACTION;
        if (d <= range) return new double[] {ux, uz};
        return new double[] {tx + dx / d * r, tz + dz / d * r};
    }

    /** Ring offsets tried around a blocked standoff bearing, nearest first. */
    private static final double[] RING_STEPS_DEG = {10, -10, 20, -20, 30, -30, 45, -45, 60, -60};
    private static final double INWARD_STEP = 4.0;
    private static final int INWARD_STEPS = 5;

    /**
     * {@link #standoff}, moved to the nearest point {@code ok} accepts: along the ring first, then
     * back toward the unit. The raw point when nothing passes, or when the unit is already in range.
     */
    public static double[] settle(double ux, double uz, double tx, double tz, double range,
                                  BiPredicate<Double, Double> ok) {
        double[] raw = standoff(ux, uz, tx, tz, range);
        if ((raw[0] == ux && raw[1] == uz) || ok.test(raw[0], raw[1])) return raw;
        double r = range * STANDOFF_FRACTION;
        double base = Math.atan2(raw[1] - tz, raw[0] - tx);
        for (double deg : RING_STEPS_DEG) {
            double a = base + Math.toRadians(deg);
            double x = tx + Math.cos(a) * r, z = tz + Math.sin(a) * r;
            if (ok.test(x, z)) return new double[] {x, z};
        }
        double dx = ux - raw[0], dz = uz - raw[1];
        double d = Math.hypot(dx, dz);
        for (int i = 1; i <= INWARD_STEPS && i * INWARD_STEP < d; i++) {
            double x = raw[0] + dx / d * i * INWARD_STEP, z = raw[1] + dz / d * i * INWARD_STEP;
            if (ok.test(x, z)) return new double[] {x, z};
        }
        return raw;
    }

    static double d2(double[] p, double[] q) {
        double dx = p[0] - q[0], dz = p[1] - q[1];
        return dx * dx + dz * dz;
    }
}
