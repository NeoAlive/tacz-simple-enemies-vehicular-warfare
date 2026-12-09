package com.neoalive.tacz_sewv.wing.ground;

import java.util.List;

/**
 * A strip in its own frame: {@code along} from the threshold toward the far end, {@code across}
 * positive to the right of the landing direction. Pure numbers, so every ground planner and the
 * headless checks share it; the world side builds one from {@code RunwaySlots}.
 *
 * <p>A wide strip splits into a <b>lane</b> (the right half, where aircraft land, take off and
 * taxi) and an <b>apron</b> (the left half, where they park). A narrow one is all lane, and its
 * parked aircraft stand on it: that is a single-lane strip, run in strict order.
 *
 * @param y         the surface aircraft stand on
 * @param dirX      unit landing direction, x
 * @param dirZ      unit landing direction, z
 * @param laneAcross the lane's centre line
 * @param apron     parking is beside the lane, not on it
 * @param usable    where the parking ends and the reserved takeoff run begins
 * @param standLength how much of the strip one stand takes, along it
 * @param slots     parking spots, each {along, across}
 */
public record Runway(double thrX, double y, double thrZ, double dirX, double dirZ, double length, double width,
                     double laneAcross, boolean apron, double usable, double standLength,
                     List<double[]> slots) {

    public double rightX() {
        return -dirZ;
    }

    public double rightZ() {
        return dirX;
    }

    public double x(double along, double across) {
        return thrX + dirX * along + rightX() * across;
    }

    public double z(double along, double across) {
        return thrZ + dirZ * along + rightZ() * across;
    }

    public double along(double x, double z) {
        return (x - thrX) * dirX + (z - thrZ) * dirZ;
    }

    public double across(double x, double z) {
        return (x - thrX) * rightX() + (z - thrZ) * rightZ();
    }

    /** The landing direction as a heading in this package's convention: atan2(x, z). */
    public double heading() {
        return StrictMath.atan2(dirX, dirZ);
    }

    /** The way a parked aircraft faces: nose-in away from the lane on an apron, along the strip otherwise. */
    public double parkHeading() {
        return apron ? heading() + 0.5 * Math.PI : heading();
    }

    /** Keep-out boxes {along0, along1, across0, across1} of every stand but {@code own}. */
    public List<double[]> standsBut(int own) {
        List<double[]> out = new java.util.ArrayList<>();
        double lo = -0.5 * width, hi = apron ? 0.0 : 0.5 * width;
        for (int i = 0; i < slots.size(); i++) {
            if (i == own) continue;
            double a = slots.get(i)[0];
            out.add(new double[] {a - 0.5 * standLength, a + 0.5 * standLength, lo, hi});
        }
        return out;
    }

    /** Half the lane's width. */
    public double laneHalf() {
        return apron ? 0.25 * width : 0.5 * width;
    }

    /** Inside the strip with {@code margin} to spare on every side. */
    public boolean inside(double along, double across, double margin) {
        return along >= margin && along <= length - margin && Math.abs(across) <= 0.5 * width - margin;
    }
}
