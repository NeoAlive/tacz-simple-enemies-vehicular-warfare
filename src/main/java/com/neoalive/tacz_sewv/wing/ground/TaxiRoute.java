package com.neoalive.tacz_sewv.wing.ground;

import java.util.ArrayList;
import java.util.List;

import com.neoalive.tacz_sewv.heli.guidance.DubinsPlanar;
import com.neoalive.tacz_sewv.wing.physics.WingAirframe;
import com.neoalive.tacz_sewv.wing.physics.WingGear;

/**
 * A taxi route on a strip: a polyline sampled every {@link #STEP} metres with a speed at each point,
 * built analytically rather than searched. The strip is a rectangle Check Clearance already proved
 * empty, so the only questions are geometric: get onto the lane, run along it, get off it onto the
 * goal pose, all forward (aircraft do not reverse) and all inside the strip.
 *
 * <p>Each leg is the shortest Dubins path at the widest radius that keeps the hull inside the strip,
 * tried at the nose wheel's radius, a tighter one, then the radius of a pivot about a braked main
 * wheel. The ground controller brakes the inside main whenever the route curves tighter than the
 * nose wheel can steer, so a pivot needs no flag of its own here.
 */
public final class TaxiRoute {

    /** Sample spacing, m. */
    public static final double STEP = 0.5;
    /** Lateral and braking acceleration the speed profile allows, as fractions of g. */
    static final double LATERAL_G = 0.1, BRAKE_G = 0.05;
    /** Creep speed for a pivot and the last few metres, m/s. */
    public static final double CREEP = 1.2;
    /** The last stretch before the goal is crept, m. */
    static final double FINAL_CREEP = 6.0;

    public final double[] x, z, dx, dz, speed;
    /** True when no radius fitted inside the strip and the route had to cut a corner. */
    public final boolean tight;

    private TaxiRoute(List<double[]> pts, boolean tight) {
        int n = pts.size();
        x = new double[n];
        z = new double[n];
        dx = new double[n];
        dz = new double[n];
        speed = new double[n];
        for (int i = 0; i < n; i++) {
            double[] p = pts.get(i);
            x[i] = p[0];
            z[i] = p[1];
            dx[i] = p[2];
            dz[i] = p[3];
            speed[i] = p[4];
        }
        this.tight = tight;
    }

    public int size() {
        return x.length;
    }

    /** Index of the sample nearest (px, pz), searched forward from {@code from}. */
    public int nearest(double px, double pz, int from) {
        int best = Math.max(0, Math.min(from, size() - 1));
        double bestD = Double.POSITIVE_INFINITY;
        for (int i = best; i < size(); i++) {
            double d = (x[i] - px) * (x[i] - px) + (z[i] - pz) * (z[i] - pz);
            if (d < bestD) {
                bestD = d;
                best = i;
            } else if (d > bestD + 400.0) {
                break;
            }
        }
        return best;
    }

    /** Nose-wheel turn radius at taxi speed, with room to correct. */
    public static double noseRadius(WingAirframe af) {
        double delta = WingGear.steerLimit(af, CREEP);
        return 1.15 * af.wheelbase / StrictMath.tan(delta);
    }

    /** Radius of a pivot about a braked main wheel, with room to correct. */
    public static double pivotRadius(WingAirframe af) {
        double back = af.wheelbase * af.mainFraction;
        return 1.3 * StrictMath.sqrt(0.25 * af.track * af.track + back * back);
    }

    /**
     * Route from pose (x0, z0, heading h0) to (x1, z1, h1); headings are {@code atan2(dx, dz)}.
     * The whole route is tried at each radius in turn, widest first, and the first that keeps the
     * hull inside the strip and out of every {@code keepOut} box wins.
     *
     * @param half    the hull's half width, kept inside the strip and out of the boxes
     * @param keepOut boxes {along0, along1, across0, across1} the hull must stay out of
     * @param g       gravity, for the speed profile
     */
    public static TaxiRoute build(Runway rw, WingAirframe af, double g, double half, List<double[]> keepOut,
                                  double x0, double z0, double h0, double x1, double z1, double h1) {
        double margin = Math.min(half, 0.5 * rw.width() - 0.5);
        double nose = noseRadius(af), pivot = pivotRadius(af);
        double[] radii = {nose, 0.5 * (nose + pivot), pivot};
        double[] out = new double[5];
        for (double r : radii) {
            List<DubinsPlanar.Path> legs = new ArrayList<>();
            boolean ok = true;
            for (double[][] leg : legs(rw, r, x0, z0, h0, x1, z1, h1)) {
                DubinsPlanar.Path pick = null;
                for (DubinsPlanar.Path cand : candidates(leg, r)) {
                    if (fits(rw, cand, margin, keepOut, half, out)) {
                        pick = cand;
                        break;
                    }
                }
                if (pick == null) {
                    ok = false;
                    break;
                }
                legs.add(pick);
            }
            if (ok) return sample(legs, af, g, false);
        }
        List<DubinsPlanar.Path> legs = new ArrayList<>();
        for (double[][] leg : legs(rw, pivot, x0, z0, h0, x1, z1, h1)) legs.add(candidates(leg, pivot).get(0));
        return sample(legs, af, g, true);
    }

    private static List<DubinsPlanar.Path> candidates(double[][] leg, double r) {
        double[] p = leg[0], q = leg[1];
        return DubinsPlanar.candidates(p[0], p[1], p[2], p[3], q[0], q[1], q[2], q[3], r);
    }

    /** Onto the lane, along it, off it: each leg's end poses {x, z, dx, dz} at radius {@code r}. */
    private static List<double[][]> legs(Runway rw, double r, double x0, double z0, double h0,
                                                double x1, double z1, double h1) {
        double a0 = rw.along(x0, z0), a1 = rw.along(x1, z1);
        double c0 = rw.across(x0, z0), c1 = rw.across(x1, z1);
        double travel = Math.signum(a1 - a0);
        if (travel == 0.0) travel = 1.0;
        double tx = rw.dirX() * travel, tz = rw.dirZ() * travel;
        double lead = 2.0 * r;
        double lane = rw.laneAcross();
        double aligned = StrictMath.cos(StrictMath.toRadians(20.0));
        boolean startOnLane = Math.abs(c0 - lane) < 1.5
                && StrictMath.sin(h0) * tx + StrictMath.cos(h0) * tz > aligned;
        boolean goalOnLane = Math.abs(c1 - lane) < 1.5
                && StrictMath.sin(h1) * tx + StrictMath.cos(h1) * tz > aligned;
        double entry = startOnLane ? a0 : a0 + travel * lead;
        double exit = goalOnLane ? a1 : a1 - travel * lead;

        List<double[]> poses = new ArrayList<>();
        poses.add(new double[] {x0, z0, StrictMath.sin(h0), StrictMath.cos(h0)});
        if ((exit - entry) * travel > 0.0) {
            if (!startOnLane) poses.add(new double[] {rw.x(entry, lane), rw.z(entry, lane), tx, tz});
            if (!goalOnLane) poses.add(new double[] {rw.x(exit, lane), rw.z(exit, lane), tx, tz});
        }
        poses.add(new double[] {x1, z1, StrictMath.sin(h1), StrictMath.cos(h1)});
        List<double[][]> legs = new ArrayList<>();
        for (int k = 0; k + 1 < poses.size(); k++) legs.add(new double[][] {poses.get(k), poses.get(k + 1)});
        return legs;
    }

    private static TaxiRoute sample(List<DubinsPlanar.Path> legs, WingAirframe af, double g, boolean tight) {
        List<double[]> pts = new ArrayList<>();
        double[] out = new double[5];
        for (int k = 0; k < legs.size(); k++) {
            DubinsPlanar.Path leg = legs.get(k);
            int n = Math.max(1, (int) StrictMath.ceil(leg.length() / STEP));
            for (int i = k == 0 ? 0 : 1; i <= n; i++) {
                leg.sample(leg.length() * i / n, out);
                pts.add(new double[] {out[0], out[1], out[2], out[3], curveSpeed(af, g, out[4])});
            }
        }
        profile(pts, g);
        return new TaxiRoute(pts, tight);
    }

    private static boolean fits(Runway rw, DubinsPlanar.Path path, double margin, List<double[]> keepOut,
                                double half, double[] out) {
        for (double s = 0.0; s <= path.length(); s += STEP) {
            path.sample(s, out);
            double a = rw.along(out[0], out[1]), c = rw.across(out[0], out[1]);
            if (!rw.inside(a, c, margin)) return false;
            for (double[] b : keepOut) {
                if (a > b[0] - half && a < b[1] + half && c > b[2] - half && c < b[3] + half) return false;
            }
        }
        return true;
    }

    private static double curveSpeed(WingAirframe af, double g, double kappa) {
        double k = Math.abs(kappa);
        double v = k < 1.0E-6 ? af.taxiSpeed : Math.min(af.taxiSpeed, StrictMath.sqrt(LATERAL_G * g / k));
        if (k > 1.0 / noseRadius(af)) v = Math.min(v, CREEP);
        return Math.max(CREEP, v);
    }

    /** Braking limits backward from a stop at the goal, then a creep over the last few metres. */
    private static void profile(List<double[]> pts, double g) {
        int n = pts.size();
        double brake = BRAKE_G * g;
        pts.get(n - 1)[4] = 0.0;
        double fromEnd = 0.0;
        for (int i = n - 2; i >= 0; i--) {
            double[] a = pts.get(i), b = pts.get(i + 1);
            double ds = StrictMath.sqrt((a[0] - b[0]) * (a[0] - b[0]) + (a[1] - b[1]) * (a[1] - b[1]));
            fromEnd += ds;
            double cap = StrictMath.sqrt(b[4] * b[4] + 2.0 * brake * ds);
            a[4] = Math.min(a[4], cap);
            if (fromEnd < FINAL_CREEP) a[4] = Math.min(a[4], CREEP);
        }
    }
}
