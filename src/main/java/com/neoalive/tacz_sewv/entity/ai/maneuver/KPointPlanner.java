package com.neoalive.tacz_sewv.entity.ai.maneuver;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.PriorityQueue;

import com.neoalive.tacz_sewv.entity.ai.maneuver.ManeuverPlanner.Input;
import com.neoalive.tacz_sewv.entity.ai.maneuver.ManeuverPlanner.Tables;
import com.neoalive.tacz_sewv.entity.ai.maneuver.WheelTurnModel.Start;
import com.neoalive.tacz_sewv.entity.ai.maneuver.WheelTurnModel.Table;

/**
 * K-point turn for a wheeled hull wedged in a pocket its turning circle cannot leave in three arcs.
 *
 * <p>{@link ManeuverPlanner#planMultiPoint} knows three full-lock arcs of 30 degrees and up; a LAV with a 10-block
 * radius between a lamp post and a house corner has under a block of travel either way and needs many short ones.
 * From a neutral rudder even a 12 degree arc takes about four blocks while the rudder settles, so every segment is
 * dry-steered: the executor holds its key with no throttle for {@link #PRESTEER_TICKS} first, and the arc is
 * modelled from the settled table ({@code Start.SAME}). This is a weighted A* over those short full-lock arcs
 * (forward or astern, either lock, {@link #SWEEPS_DEG}), swept through the same {@link SweepCheck} and sampled
 * exactly as {@link ManeuverPlanner#worldSamples} samples a tight plan, so search, clearance and executor share one
 * model. It ends when the hull
 * faces the target within {@link #GOAL_RAD} with {@link #EXIT_RUN} blocks clear ahead, so the normal driver takes
 * over from there.
 *
 * <p>Pure and deterministic: StrictMath, ties by insertion order, no world reads. Bounded by {@link Limits}: the
 * sweep checks are the cost, so they have their own cap, and a node's arc is swept only when it is popped (lazy
 * collision checking), so the cost follows the nodes expanded rather than the nodes generated.
 */
public final class KPointPlanner {

    static final double[] SWEEPS_DEG = {4.0, 8.0, 16.0, 32.0};
    /** Standing steer before each segment, so the arc starts at full lock. */
    public static final int PRESTEER_TICKS = 12;
    static final double GOAL_RAD = StrictMath.toRadians(20.0);
    static final double EXIT_RUN = 4.0;
    static final double REVERSAL_TICKS = 5.0;
    /** Greedy on purpose: in the village pocket 4 cut the pickup's search 11x for a plan 30% longer. */
    static final double WEIGHT = 4.0;
    static final double POS_BIN = 0.5;
    static final double PSI_BIN = StrictMath.toRadians(10.0);
    private static final double[] SWEEPS = new double[SWEEPS_DEG.length];

    static {
        for (int i = 0; i < SWEEPS.length; i++) SWEEPS[i] = StrictMath.toRadians(SWEEPS_DEG[i]);
    }

    /** @param radius no sample further than this from the start: a pocket escape stays local */
    public record Limits(int maxSegments, int maxNodes, int maxChecks, double maxTicks, double radius, double weight) {
        public static Limits forHull(double halfLength) {
            return new Limits(30, 1500, 500, 1200.0, Math.max(12.0, 3.0 * halfLength), WEIGHT);
        }
    }

    /** The plan, or null, and what it cost. */
    public record Result(Maneuver maneuver, int nodes, int checks) {}

    private static final class Node {
        final Node parent;
        final int dir;
        final boolean bowLeft;
        final double sweep;
        final int depth;
        /** Pose per speed: index 0 the planning speed, then {@link ManeuverPlanner#SAMPLE_SPEEDS}. */
        final double[][] pose;
        final double g;
        final double f;
        final int order;
        /** This segment's clearance samples per sample speed, swept only when the node is popped (lazy). */
        final double[][][] world;

        Node(Node parent, int dir, boolean bowLeft, double sweep, int depth, double[][] pose, double g, double f,
             int order, double[][][] world) {
            this.parent = parent;
            this.dir = dir;
            this.bowLeft = bowLeft;
            this.sweep = sweep;
            this.depth = depth;
            this.pose = pose;
            this.g = g;
            this.f = f;
            this.order = order;
            this.world = world;
        }

        boolean keyLeft() {
            return this.bowLeft == (this.dir > 0);
        }
    }

    private KPointPlanner() {}

    public static Result plan(Input in, SweepCheck check, Limits lim) {
        if (!(in.rMin() > 0.0) || Double.isInfinite(in.rMin())) return new Result(null, 0, 0);
        int speeds = ManeuverPlanner.SAMPLE_SPEEDS.length + 1;
        Tables[] tables = new Tables[speeds];
        tables[0] = new Tables(in, in.planSpeed());
        for (int i = 1; i < speeds; i++) tables[i] = new Tables(in, ManeuverPlanner.SAMPLE_SPEEDS[i - 1]);
        double omega = Math.abs(tables[0].byStart[Start.REST.ordinal()].omega);
        if (!(omega > 1.0E-6)) return new Result(null, 0, 0);

        int[] checks = {0};
        double[][] rootPose = new double[speeds][];
        for (int i = 0; i < speeds; i++) rootPose[i] = new double[] {0.0, 0.0, 0.0, 0.0};
        if (Math.abs(headingError(in, rootPose[0])) <= GOAL_RAD) return new Result(null, 0, 0);

        PriorityQueue<Node> open = new PriorityQueue<>((x, y) -> {
            int c = Double.compare(x.f, y.f);
            return c != 0 ? c : Integer.compare(x.order, y.order);
        });
        Map<Long, Double> best = new HashMap<>();
        int order = 0;
        open.add(new Node(null, 0, false, 0.0, 0, rootPose, 0.0, lim.weight() * heuristic(in, rootPose[0], omega), order++,
                null));
        int nodes = 0;
        while (!open.isEmpty()) {
            Node n = open.poll();
            if (++nodes > lim.maxNodes()) break;
            if (n.world != null && !verify(n, check, checks, lim)) {
                // Lazy collision check failed: release the state so another route to it can still get in.
                long key = key(n);
                Double seen = best.get(key);
                if (seen != null && seen == n.g) best.remove(key);
                if (checks[0] >= lim.maxChecks()) break;
                continue;
            }
            if (n.depth > 0 && goal(in, n, check, checks, lim)) {
                return new Result(build(n), nodes, checks[0]);
            }
            if (checks[0] >= lim.maxChecks()) break;
            if (n.depth >= lim.maxSegments()) continue;
            for (int dir : new int[] {1, -1}) {
                for (boolean bowLeft : new boolean[] {true, false}) {
                    if (n.depth > 0 && n.dir == dir && n.bowLeft == bowLeft) continue;
                    for (double sweep : SWEEPS) {
                        Node child = expand(in, tables, n, dir, bowLeft, sweep, lim, omega, order);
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
        }
        return new Result(null, nodes, checks[0]);
    }

    /** Geometry only: the sweep check waits until the node is popped ({@link #verify}). */
    private static Node expand(Input in, Tables[] tables, Node n, int dir, boolean bowLeft, double sweep,
                               Limits lim, double omega, int order) {
        // Dry-steered: every segment starts settled on its own key.
        Start start = Start.SAME;
        double[][] pose = new double[n.pose.length][];
        double[][][] worlds = new double[n.pose.length - 1][][];
        for (int i = 0; i < pose.length; i++) {
            Table t = tables[i].byStart[start.ordinal()];
            double[] p = n.pose[i].clone();
            if (i > 0) {
                double[][] world = ManeuverPlanner.segmentWorldSamples(in, t, p, sweep, dir < 0, bowLeft);
                if (world == null || !within(in, world, lim.radius())) return null;
                worlds[i - 1] = world;
            }
            if (!ManeuverPlanner.advance(p, t, sweep, dir, bowLeft)) return null;
            pose[i] = p;
        }
        for (double[] p : pose) p[3] += PRESTEER_TICKS;
        if (pose[0][3] > lim.maxTicks()) return null;
        double g = n.g + (pose[0][3] - n.pose[0][3]) + (n.depth > 0 && n.dir != dir ? REVERSAL_TICKS : 0.0);
        return new Node(n, dir, bowLeft, sweep, n.depth + 1, pose, g, g + lim.weight() * heuristic(in, pose[0], omega),
                order, worlds);
    }

    private static boolean verify(Node n, SweepCheck check, int[] checks, Limits lim) {
        for (double[][] w : n.world) {
            if (checks[0] >= lim.maxChecks()) return false;
            checks[0]++;
            if (!check.clear(w[0], w[1], w[2], w[3], n.dir < 0)) return false;
        }
        return true;
    }

    /** Facing the target, and a straight run ahead clear at every sample speed. */
    private static boolean goal(Input in, Node n, SweepCheck check, int[] checks, Limits lim) {
        if (Math.abs(headingError(in, n.pose[0])) > GOAL_RAD) return false;
        for (int i = 1; i < n.pose.length; i++) {
            if (checks[0] >= lim.maxChecks()) return false;
            checks[0]++;
            double[][] run = straightRun(in, n.pose[i]);
            if (!check.clear(run[0], run[1], run[2], run[3], false)) return false;
        }
        return true;
    }

    /** Hull centres along the pose's heading, one per block up to {@link #EXIT_RUN}, in world space. */
    static double[][] straightRun(Input in, double[] p) {
        int k = (int) StrictMath.ceil(EXIT_RUN);
        double lx = in.fz();
        double lz = -in.fx();
        double ca = StrictMath.cos(p[2]);
        double sa = StrictMath.sin(p[2]);
        double hx = ca * in.fx() + sa * lx;
        double hz = ca * in.fz() + sa * lz;
        double x0 = in.x() + p[0] * in.fx() + p[1] * lx;
        double z0 = in.z() + p[0] * in.fz() + p[1] * lz;
        double[] x = new double[k];
        double[] z = new double[k];
        double[] hxs = new double[k];
        double[] hzs = new double[k];
        for (int i = 0; i < k; i++) {
            double d = i + 1.0;
            x[i] = x0 + hx * d;
            z[i] = z0 + hz * d;
            hxs[i] = hx;
            hzs[i] = hz;
        }
        return new double[][] {x, z, hxs, hzs};
    }

    /** Signed heading error at a local pose: to the target bearing, or to {@code phi} when the input has one. */
    static double headingError(Input in, double[] p) {
        double want = in.hasHeading() ? in.phi() : StrictMath.atan2(in.tl() - p[1], in.ta() - p[0]);
        return wrap(want - p[2]);
    }

    private static double heuristic(Input in, double[] p, double omega) {
        return Math.max(0.0, Math.abs(headingError(in, p)) - GOAL_RAD) / omega;
    }

    private static boolean within(Input in, double[][] world, double radius) {
        double r2 = radius * radius;
        for (int i = 0; i < world[0].length; i++) {
            double dx = world[0][i] - in.x();
            double dz = world[1][i] - in.z();
            if (dx * dx + dz * dz > r2) return false;
        }
        return true;
    }

    private static long key(Node n) {
        double[] p = n.pose[0];
        long a = Math.round(p[0] / POS_BIN) & 0xFFFFL;
        long l = Math.round(p[1] / POS_BIN) & 0xFFFFL;
        long s = Math.floorMod(Math.round(wrap(p[2]) / PSI_BIN), 64L);
        return (a << 24) | (l << 8) | (s << 2) | (n.keyLeft() ? 1L : 0L) | (n.dir > 0 ? 2L : 0L);
    }

    private static double wrap(double r) {
        double t = (r + StrictMath.PI) % (2.0 * StrictMath.PI);
        if (t < 0.0) t += 2.0 * StrictMath.PI;
        return t - StrictMath.PI;
    }

    private static Maneuver build(Node end) {
        List<Node> segs = new ArrayList<>();
        for (Node n = end; n.parent != null; n = n.parent) segs.add(0, n);
        int k = segs.size();
        int[] dirs = new int[k];
        boolean[] left = new boolean[k];
        double[] sweep = new double[k];
        for (int i = 0; i < k; i++) {
            dirs[i] = segs.get(i).dir;
            left[i] = segs.get(i).bowLeft;
            sweep[i] = segs.get(i).sweep;
        }
        return new Maneuver(dirs, left, sweep, end.g, end.pose[0][3], true);
    }
}
