package com.neoalive.tacz_sewv.entity.ai.maneuver;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

import com.neoalive.tacz_sewv.entity.ai.maneuver.TrackedPlanner.Leg;
import com.neoalive.tacz_sewv.entity.ai.maneuver.TrackedPlanner.Pose;

public final class TrackedClearance {
    public static final double MARGIN = 0.1;

    private TrackedClearance() {}

    /** Separation on the two world axes and the two hull axes. */
    public record Footprint(double x, double z, double fx, double fz, double length, double width) {
        public static Footprint at(Pose pose, double bow, double stern, double halfWidth, double margin) {
            double fx = StrictMath.cos(pose.yaw());
            double fz = StrictMath.sin(pose.yaw());
            double offset = (bow - stern) * 0.5;
            return new Footprint(pose.x() + offset * fx, pose.z() + offset * fz, fx, fz,
                    (bow + stern) * 0.5 + margin, halfWidth + margin);
        }

        public double penetration(double minX, double minZ, double maxX, double maxZ) {
            double dx = (minX + maxX) * 0.5 - x;
            double dz = (minZ + maxZ) * 0.5 - z;
            double a = (maxX - minX) * 0.5;
            double b = (maxZ - minZ) * 0.5;
            double u = Math.abs(fx);
            double v = Math.abs(fz);
            double along = length + a * u + b * v - Math.abs(dx * fx + dz * fz);
            double across = width + a * v + b * u - Math.abs(dz * fx - dx * fz);
            double east = a + length * u + width * v - Math.abs(dx);
            double south = b + length * v + width * u - Math.abs(dz);
            return Math.max(0, Math.min(Math.min(along, across), Math.min(east, south)));
        }
    }

    /** Only terrain contacts can be relieved. A hard hazard rejects the entire pose. */
    public interface Probe {
        boolean sample(Pose pose, Map<Object, Double> contacts);
    }

    public static boolean improving(Map<Object, Double> previous, Map<Object, Double> next) {
        boolean reduced = next.size() < previous.size();
        for (var entry : next.entrySet()) {
            double before = previous.getOrDefault(entry.getKey(), 0.0);
            if (entry.getValue() > before + 1e-7) return false;
            if (entry.getValue() < before - 1e-7) reduced = true;
        }
        return reduced || next.isEmpty();
    }

    /** Stop clear of the contact before returning to ordinary routing. */
    public static List<Leg> release(Pose start, double radius, Map<Object, Double> initial, Probe probe) {
        if (initial.isEmpty()) return List.of();
        for (int motion : new int[]{1, -1, 2, -2}) {
            boolean pivot = Math.abs(motion) == 2;
            Map<Object, Double> previous = initial;
            int clearSamples = 0;
            for (int i = 1; i <= 20; i++) {
                double distance = Math.copySign(i * 0.1, motion);
                Pose next = pivot ? new Pose(start.x(), start.z(), start.yaw() + distance / radius)
                        : new Pose(start.x() + distance * StrictMath.cos(start.yaw()),
                                start.z() + distance * StrictMath.sin(start.yaw()), start.yaw());
                Map<Object, Double> contacts = new HashMap<>();
                if (!probe.sample(next, contacts) || !improving(previous, contacts)) break;
                if (contacts.isEmpty() && ++clearSamples >= 4 && i >= 5) {
                    return List.of(new Leg(start, next, pivot ? 0 : motion));
                }
                previous = contacts;
            }
        }
        return List.of();
    }
}
