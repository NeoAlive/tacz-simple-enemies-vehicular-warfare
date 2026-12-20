package com.neoalive.tacz_sewv.entity.ai.support;

final class WallCoverRules {
    static final int IN = 9;
    static final int HOLD = IN + 48;
    private static final int GRACE = 16;

    private WallCoverRules() {}

    static boolean linger(long age, long sinceBlocked) {
        return age < HOLD || sinceBlocked < GRACE;
    }

    static boolean intersects(double across, double height, double margin) {
        return across > -margin && across < 1 + margin && height > 0 && height < 2;
    }
}
