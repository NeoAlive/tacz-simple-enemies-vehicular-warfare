package com.neoalive.tacz_sewv.entity.ai.cover;

/** The pure half of infantry cover: how a spot scores and how long a man stays down or up. */
public final class FootCoverRules {

    public static final int RADIUS = 12;
    /** Search reach for a unit that has ground to hold. */
    public static final int LEASHED_RADIUS = 5;
    /** Closer than this a wall no longer helps. */
    public static final double MIN_THREAT = 7.0;
    /** A bound forward has to gain at least this much ground. */
    public static final double BOUND_GAIN = 3.0;
    /** Bounds stop here, so nobody hops into the enemy's lap. */
    public static final double BOUND_STOP = 20.0;

    private FootCoverRules() {}

    /**
     * Higher is better. {@code gain} is the ground won toward the threat, negative when falling back.
     * {@code shoulders} counts the cover blocks beside the one in front, 0 to 2.
     */
    public static double score(double walk, double gain, boolean high, boolean armour, int shoulders,
                               boolean crowded, boolean flanked, boolean bound) {
        double s = -walk;
        if (bound) s += Math.min(gain, 10.0) * 1.5;
        else if (gain > 4.0) s -= (gain - 4.0) * 1.5;
        if (high) s += armour ? 5.0 : 1.0;
        s += shoulders;
        if (crowded) s -= 3.0;
        if (flanked) s -= 6.0;
        return s;
    }

    /** Ticks behind the cover. {@code pressure} is SEM's suppression, 0 to 1. */
    public static int down(double roll, double pressure, double health) {
        double ticks = 14.0 + roll * 26.0 + clamp(pressure) * 40.0 + (health < 0.35 ? 30.0 : 0.0);
        return (int) Math.round(ticks);
    }

    /** Ticks over or beside the cover. */
    public static int up(double roll, double pressure) {
        return (int) Math.round((45.0 + roll * 45.0) * (1.0 - 0.4 * clamp(pressure)));
    }

    /** A path that wanders this far is not cover nearby, it is a trip round the house. */
    public static boolean tooLong(int nodes, double straight) {
        return nodes > straight * 2.0 + 6.0;
    }

    private static double clamp(double v) {
        return Math.max(0.0, Math.min(1.0, v));
    }
}
