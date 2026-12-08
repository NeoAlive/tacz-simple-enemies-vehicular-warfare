package com.neoalive.tacz_sewv.entity.ai.maneuver;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.PriorityQueue;

/**
 * Hybrid A* for a wheeled hull: a search over position AND heading, so every route it returns is one the hull
 * can actually drive, reversing included. The fallback for the cases the grid route, the three-point planner
 * and the k-point turn all give up on (a narrow street a long hull cannot turn into, a dead end it has to back
 * out of), not the everyday path: it costs far more than a grid search.
 *
 * <p>Six motion primitives of {@link Limits#step} blocks: ahead or astern, curving left or right at the
 * hull's turning radius, or straight. The radius is the settled full-lock one with a margin, because the
 * executor follows the route closed-loop (pursuit along each leg) and needs room to correct. States are
 * binned at {@link #POS_BIN} blocks and {@link #PSI_BIN} of heading. Collision is lazy: a primitive's swept
 * samples are checked only when its node is popped, through the same {@link SweepCheck} the other planners use.
 *
 * <p>The answer is a list of {@link Leg}s, one per change of direction, each a polyline the executor pursues.
 * World frame: x, z and the heading as the facing vector's angle, {@code atan2(fz, fx)}. Pure and deterministic:
 * StrictMath, ties by insertion order, no world reads.
 */
public final class HybridPlanner {

    static final double POS_BIN = 1.0;
    static final double PSI_BIN = StrictMath.toRadians(15.0);
    /** Swept samples per block of primitive. */
    static final double SAMPLE_STEP = 0.5;
    static final double REVERSE_COST = 1.5;
    static final double SWITCH_COST = 6.0;
    static final double TURN_COST = 0.1;
    /** The executor needs room to correct: plan on a circle this much wider than full lock. */
    public static final double RADIUS_MARGIN = 1.15;

    /** One stretch driven in one direction: +1 ahead, -1 astern, through the polyline {@code x/z}. */
    public record Leg(int dir, double[] x, double[] z) {}

    public record Result(List<Leg> legs, int nodes, int checks) {
        public boolean found() {
            return this.legs != null;
        }
    }

    /**
     * @param step     primitive length, blocks
     * @param radius   no sample further than this from the start
     * @param weight   heuristic inflation: greedy enough to stay inside the caps
     */
    public record Limits(double step, double radius, int maxNodes, int maxChecks, double weight) {
        public static Limits standard() {
            return new Limits(2.0, 48.0, 3000, 800, 1.5);
        }
    }

    /**
     * @param fx,fz      the hull's facing, any length
     * @param turnRadius the radius the hull turns on; non-positive or NaN refuses
     * @param arrive     a node this close to the goal ends the search
     */
    public record Input(double x, double z, double fx, double fz, double gx, double gz, double arrive,
                        double turnRadius) {}

    private static final class Node {
        final Node parent;
        final double x;
        final double z;
        final double psi;
        final int dir;
        final double g;
        final double f;
        final int order;
        /** This primitive's swept samples {x, z, hx, hz}, checked when popped; null for the root. */
        final double[][] world;

        Node(Node parent, double x, double z, double psi, int dir, double g, double f, int order,
             double[][] world) {
            this.parent = parent;
            this.x = x;
            this.z = z;
            this.psi = psi;
            this.dir = dir;
            this.g = g;
            this.f = f;
            this.order = order;
            this.world = world;
        }
    }

    private HybridPlanner() {}

    public static Result plan(Input in, SweepCheck check, Limits lim) {
        if (!(in.turnRadius() > 0.0) || Double.isInfinite(in.turnRadius())) return new Result(null, 0, 0);
        double r = in.turnRadius() * RADIUS_MARGIN;
        double psi0 = StrictMath.atan2(in.fz(), in.fx());
        PriorityQueue<Node> open = new PriorityQueue<>((a, b) -> {
            int c = Double.compare(a.f, b.f);
            return c != 0 ? c : Integer.compare(a.order, b.order);
        });
        Map<Long, Double> best = new HashMap<>();
        int order = 0;
        Node root = new Node(null, in.x(), in.z(), psi0, 0, 0.0, lim.weight() * h(in, in.x(), in.z()), order++, null);
        if (h(in, in.x(), in.z()) <= in.arrive()) return new Result(List.of(), 0, 0);
        open.add(root);
        int nodes = 0;
        int checks = 0;
        while (!open.isEmpty()) {
            Node n = open.poll();
            if (++nodes > lim.maxNodes()) break;
            if (n.world != null) {
                if (checks >= lim.maxChecks()) break;
                checks++;
                if (!check.clear(n.world[0], n.world[1], n.world[2], n.world[3], n.dir < 0)) {
                    long key = key(n);
                    Double seen = best.get(key);
                    if (seen != null && seen == n.g) best.remove(key);
                    continue;
                }
            }
            if (n.parent != null && h(in, n.x, n.z) <= in.arrive()) {
                return new Result(legs(n), nodes, checks);
            }
            for (int dir : new int[] {1, -1}) {
                for (int steer : new int[] {0, 1, -1}) {
                    Node child = expand(in, n, dir, steer, r, lim, order);
                    if (child == null) continue;
                    order++;
                    long key = key(child);
                    Double seen = best.get(key);
                    if (seen != null && seen <= child.g) continue;
                    best.put(key, child.g);
                    open.add(child);
                }
            }
        }
        return new Result(null, nodes, checks);
    }

    /** Drive one primitive from {@code n}; geometry only, the sweep waits for the pop. */
    private static Node expand(Input in, Node n, int dir, int steer, double r, Limits lim, int order) {
        int k = (int) StrictMath.ceil(lim.step() / SAMPLE_STEP);
        double ds = lim.step() / k;
        double x = n.x;
        double z = n.z;
        double psi = n.psi;
        double[] xs = new double[k];
        double[] zs = new double[k];
        double[] hx = new double[k];
        double[] hz = new double[k];
        double r2 = lim.radius() * lim.radius();
        for (int i = 0; i < k; i++) {
            // The bow swings steer-wise whichever way the hull travels: astern with the bow swinging left is the
            // same circle driven backwards.
            psi += steer * ds / r;
            x += dir * ds * StrictMath.cos(psi);
            z += dir * ds * StrictMath.sin(psi);
            if ((x - in.x()) * (x - in.x()) + (z - in.z()) * (z - in.z()) > r2) return null;
            xs[i] = x;
            zs[i] = z;
            hx[i] = StrictMath.cos(psi);
            hz[i] = StrictMath.sin(psi);
        }
        double g = n.g + lim.step() * (dir < 0 ? REVERSE_COST : 1.0)
                + (n.parent != null && n.dir != dir ? SWITCH_COST : 0.0)
                + (steer != 0 ? TURN_COST * lim.step() : 0.0);
        return new Node(n, x, z, psi, dir, g, g + lim.weight() * h(in, x, z), order,
                new double[][] {xs, zs, hx, hz});
    }

    /** Straight-line distance to the goal: never more than any drivable route, so the search stays sound. */
    private static double h(Input in, double x, double z) {
        return StrictMath.hypot(in.gx() - x, in.gz() - z);
    }

    private static long key(Node n) {
        long a = StrictMath.round(n.x / POS_BIN) & 0xFFFFFL;
        long b = StrictMath.round(n.z / POS_BIN) & 0xFFFFFL;
        long s = Math.floorMod(StrictMath.round(n.psi / PSI_BIN), 24L);
        return (a << 26) | (b << 6) | (s << 1) | (n.dir > 0 ? 1L : 0L);
    }

    /** The route from the root to {@code end}, cut into legs where the direction changes. */
    private static List<Leg> legs(Node end) {
        List<Node> chain = new ArrayList<>();
        for (Node n = end; n.parent != null; n = n.parent) chain.add(0, n);
        List<Leg> out = new ArrayList<>();
        int i = 0;
        while (i < chain.size()) {
            int dir = chain.get(i).dir;
            List<double[]> pts = new ArrayList<>();
            Node start = chain.get(i).parent;
            pts.add(new double[] {start.x, start.z});
            while (i < chain.size() && chain.get(i).dir == dir) {
                double[][] w = chain.get(i).world;
                for (int s = 0; s < w[0].length; s++) pts.add(new double[] {w[0][s], w[1][s]});
                i++;
            }
            double[] xs = new double[pts.size()];
            double[] zs = new double[pts.size()];
            for (int p = 0; p < xs.length; p++) {
                xs[p] = pts.get(p)[0];
                zs[p] = pts.get(p)[1];
            }
            out.add(new Leg(dir, xs, zs));
        }
        return out;
    }
}
