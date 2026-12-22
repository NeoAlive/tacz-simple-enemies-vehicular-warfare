package com.neoalive.tacz_sewv.entity.ai.support;

final class WallCoverRules {
    static final int IN = 9;
    static final int HOLD = IN + 48;
    private static final int GRACE = 16;
    private static final int THREAT_MEMORY = 100;

    private WallCoverRules() {}

    static boolean allowsCover(int percentile, boolean recentTarget) {
        return percentile < (recentTarget ? 85 : 15);
    }

    static boolean remembersThreat(long age) {
        return age >= 0 && age < THREAT_MEMORY;
    }

    static boolean facesThreat(double toward, double horizontalDistanceSqr) {
        return toward > 0 && toward * toward >= horizontalDistanceSqr * 0.25;
    }

    static boolean linger(long age, long sinceBlocked) {
        return age < HOLD || sinceBlocked < GRACE;
    }

    static boolean intersects(double across, double height, double margin) {
        return across > -margin && across < 1 + margin && height > 0 && height < 2;
    }
}
