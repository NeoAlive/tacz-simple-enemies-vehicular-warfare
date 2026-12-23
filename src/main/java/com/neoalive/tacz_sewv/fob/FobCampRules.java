package com.neoalive.tacz_sewv.fob;

import java.util.Set;

import javax.annotation.Nullable;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;

/** The pure half of {@link FobCamp}. */
public final class FobCampRules {
    /** Clip names in the order of IdleAnim's camp bytes. */
    public static final String[] CLIPS = {"camp_smoke", "camp_sleep", "camp_sit", "slab_leg", "slab_sit", "slab_sleep"};

    public static final int FIRE_SPOTS = 6, GROUP_SPOTS = 4, MAX_GROUPS = 8;
    public static final double FIRE_RADIUS = 2.0, GROUP_RADIUS = 1.2;

    private FobCampRules() {}

    /** X and Z offset of spot {@code k} of {@code n} on a circle. */
    public static double[] ring(int k, int n, double radius) {
        double a = Math.PI * 2 * k / n;
        return new double[] {Math.cos(a) * radius, Math.sin(a) * radius};
    }

    /** Yaw that looks along the given direction. */
    public static float yaw(double dx, double dz) {
        return (float) Math.toDegrees(Math.atan2(dz, dx)) - 90.0F;
    }

    /** Side on which exactly one other slab makes this one a bed, or null. A longer row is a bench. */
    @Nullable
    public static Direction partner(BlockPos slab, Set<BlockPos> slabs) {
        if (neighbours(slab, slabs) != 1) return null;
        for (Direction d : Direction.Plane.HORIZONTAL) {
            BlockPos mate = slab.relative(d);
            if (slabs.contains(mate)) return neighbours(mate, slabs) == 1 ? d : null;
        }
        return null;
    }

    /** Alone or in a straight row. Slabs that meet along both axes are a floor or a roof. */
    public static boolean usable(BlockPos slab, Set<BlockPos> slabs) {
        return !((slabs.contains(slab.north()) || slabs.contains(slab.south()))
                && (slabs.contains(slab.east()) || slabs.contains(slab.west())));
    }

    private static int neighbours(BlockPos slab, Set<BlockPos> slabs) {
        int n = 0;
        for (Direction d : Direction.Plane.HORIZONTAL) if (slabs.contains(slab.relative(d))) n++;
        return n;
    }

    /** Groups of about three, so four places a group leave room to mix. */
    public static int groups(int units) {
        return Math.max(1, Math.min(MAX_GROUPS, (units + 2) / 3));
    }
}
