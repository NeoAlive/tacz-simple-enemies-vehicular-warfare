package com.neoalive.tacz_sewv.entity.ai.maneuver;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.PriorityQueue;
import java.util.Set;

/** Local Hybrid A* for a hull that can counterrotate its tracks. */
public final class TrackedPlanner {
    private static final double TURN = StrictMath.PI / 12;
    private static final int MAX_CHECKS = 600;
    private static final int MAX_NODES = 2400;

    private TrackedPlanner() {}

    public record Pose(double x, double z, double yaw) {
        public double distance(Pose other) {
            return StrictMath.hypot(x - other.x, z - other.z);
        }

        public double turnTo(Pose other) {
            return StrictMath.IEEEremainder(other.yaw - yaw, 2 * StrictMath.PI);
        }
    }

    @FunctionalInterface
    public interface Clearance {
        boolean clear(Pose pose);
    }

    /** Zero direction means pivot. */
    public record Leg(Pose from, Pose to, int direction) {}

    private record Bin(long x, long z, int heading) {}
    private record Node(Pose pose, int heading, Node parent, int motion, double cost, double score, int id) {}

    public static boolean sweep(Pose from, Pose to, double radius, Clearance clearance) {
        return sweep(from, to, radius, 0.4, clearance);
    }

    public static boolean sweep(Pose from, Pose to, double radius, double spacing, Clearance clearance) {
        double angle = from.turnTo(to);
        int steps = Math.max(1, (int) StrictMath.ceil((from.distance(to) + radius * Math.abs(angle)) / spacing));
        for (int i = 1; i <= steps; i++) {
            double t = (double) i / steps;
            if (!clearance.clear(new Pose(from.x + t * (to.x - from.x), from.z + t * (to.z - from.z),
                    from.yaw + t * angle))) return false;
        }
        return true;
    }

    public static List<Leg> plan(Pose start, double gx, double gz, double arrive, double steering,
                                 double radius, Clearance clearance) {
        double pivot = GearChoice.pivotTicks(steering, TURN);
        if (!Double.isFinite(pivot) || !clearance.clear(start)) return List.of();
        PriorityQueue<Node> open = new PriorityQueue<>(Comparator.comparingDouble(Node::score).thenComparingInt(Node::id));
        Set<Bin> closed = new HashSet<>();
        open.add(new Node(start, 0, null, 0, 0, 0, 0));
        int nodes = 1;
        int checks = 0;
        Node escape = null;
        int escapeProbes = 0;
        boolean localOnly = StrictMath.hypot(gx - start.x, gz - start.z) > 40;
        boolean confined = !turnRoom(start, radius, clearance);
        if (localOnly && !confined) return List.of();
        while (!open.isEmpty() && checks < MAX_CHECKS) {
            Node n = open.remove();
            Pose p = n.pose;
            Bin bin = new Bin(Math.round(p.x * 2), Math.round(p.z * 2), Math.floorMod(n.heading, 24));
            if (closed.contains(bin)) continue;
            if (n.parent != null) {
                checks++;
                if (!sweep(n.parent.pose, p, radius, clearance)) continue;
            }
            closed.add(bin);
            if (StrictMath.hypot(gx - p.x, gz - p.z) <= arrive) return legs(n);
            if (confined && escape == null && escapeProbes < 12 && Math.abs(n.motion) == 1
                    && p.distance(start) >= 2 && p.distance(start) <= 12) {
                escapeProbes++;
                if (turnRoom(p, radius, clearance)) {
                    if (localOnly) return legs(n);
                    escape = n;
                }
            }
            for (int motion = -2; motion <= 2 && nodes < MAX_NODES; motion++) {
                if (motion == 0 || motion == -n.motion) continue;
                boolean spin = Math.abs(motion) == 2;
                int heading = n.heading + (spin ? motion / 2 : 0);
                Pose q = spin ? new Pose(p.x, p.z, start.yaw + heading * TURN)
                        : new Pose(p.x + motion * StrictMath.cos(p.yaw), p.z + motion * StrictMath.sin(p.yaw), p.yaw);
                if (q.distance(start) > (localOnly ? 12 : 48)) continue;
                double cost = n.cost + (spin ? pivot : motion > 0 ? 5 : 6);
                double dx = gx - q.x;
                double dz = gz - q.z;
                double turn = Math.abs(StrictMath.IEEEremainder(StrictMath.atan2(dz, dx) - q.yaw, StrictMath.PI));
                double remaining = Math.max(0, StrictMath.hypot(dx, dz) - arrive);
                double score = cost + 15 * remaining + (remaining > 0 ? pivot * turn / TURN : 0);
                open.add(new Node(q, heading, n, motion, cost, score, nodes++));
            }
        }
        return escape == null ? List.of() : legs(escape);
    }

    private static boolean turnRoom(Pose pose, double radius, Clearance clearance) {
        double swing = StrictMath.PI / 4;
        return sweep(pose, new Pose(pose.x, pose.z, pose.yaw + swing), radius, clearance)
                && sweep(pose, new Pose(pose.x, pose.z, pose.yaw - swing), radius, clearance);
    }

    private static List<Leg> legs(Node n) {
        List<Leg> route = new ArrayList<>();
        while (n.parent != null) {
            Node end = n;
            do {
                n = n.parent;
            } while (n.motion == end.motion && Math.abs(end.heading - n.heading) < 6);
            route.add(new Leg(n.pose, end.pose, Math.abs(end.motion) == 2 ? 0 : end.motion));
        }
        Collections.reverse(route);
        return route;
    }
}
