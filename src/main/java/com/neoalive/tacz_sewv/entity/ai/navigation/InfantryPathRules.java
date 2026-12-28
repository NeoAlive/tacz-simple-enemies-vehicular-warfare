package com.neoalive.tacz_sewv.entity.ai.navigation;

/** The numbers and the grid walk behind {@link InfantryPaths}, free of Minecraft types for the self-check. */
public final class InfantryPathRules {

    /** Longest walk tried in a straight line, in blocks. */
    public static final int STRAIGHT_MAX = 24;
    private static final int BACKOFF_BASE = 40;
    private static final int BACKOFF_MAX = 160;
    private static final int KEEP_TICKS = 40;

    /** What a unit can stand on, for {@link #walk}. */
    public interface Ground {
        /** Standing height reached from {@code (x, z)} at {@code y} by stepping onto {@code (nx, nz)}, or MIN_VALUE. */
        int step(int x, int y, int z, int nx, int nz);
    }

    private InfantryPathRules() {}

    /**
     * Cell by cell from start to goal, {@code {x, y, z}} each, start included; null when the line is blocked or
     * ends at another height. A diagonal needs both cells beside it, none of them higher, as vanilla's search does.
     */
    public static int[][] walk(int x, int y, int z, int gx, int gy, int gz, Ground ground) {
        int steps = Math.max(Math.abs(gx - x), Math.abs(gz - z));
        if (steps == 0 || steps > STRAIGHT_MAX) return null;
        int[][] out = new int[steps + 1][];
        out[0] = new int[] {x, y, z};
        int cx = x, cy = y, cz = z;
        for (int i = 1; i <= steps; i++) {
            int nx = x + Math.round((float) (gx - x) * i / steps);
            int nz = z + Math.round((float) (gz - z) * i / steps);
            int ny = ground.step(cx, cy, cz, nx, nz);
            if (ny == Integer.MIN_VALUE) return null;
            if (nx != cx && nz != cz) {
                if (ny > cy || !beside(ground.step(cx, cy, cz, nx, cz), cy)
                        || !beside(ground.step(cx, cy, cz, cx, nz), cy)) {
                    return null;
                }
            }
            out[i] = new int[] {nx, ny, nz};
            cx = nx;
            cy = ny;
            cz = nz;
        }
        return cy == gy ? out : null;
    }

    private static boolean beside(int y, int from) {
        return y != Integer.MIN_VALUE && y <= from;
    }

    /** Search radius for a trip, so an unreachable target does not flood the whole follow range. */
    public static float range(double distance, float followRange) {
        return (float) Math.min(followRange, distance * 2.0 + 24.0);
    }

    /** Ticks a search that ended short is trusted, by how often in a row it has. */
    public static int backoff(int failures) {
        return Math.min(BACKOFF_MAX, BACKOFF_BASE << Math.max(0, Math.min(8, failures - 1)));
    }

    /**
     * Keep walking the present route although the target moved by {@code drift}: while that is small against the
     * distance left, and not for long.
     */
    public static boolean keep(double drift, double left, long age) {
        return age >= 0 && age <= KEEP_TICKS && drift <= Math.max(1.0, left * 0.15) && left > 4.0;
    }
}
