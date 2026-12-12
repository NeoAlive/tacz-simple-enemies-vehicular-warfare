package com.neoalive.tacz_sewv.wing.ground;

/** Progress is measured against the best result so circling cannot reset the clock. */
public final class RunwayProgress {
    public enum Action { MOVE, ACCELERATE, RECOVER }

    private long started, advanced;
    private double best, expected;
    private String phase;

    public void reset() {
        phase = null;
    }

    public Action update(String leg, long now, double remaining, double speed) {
        if (phase == null) started = now;
        if (!leg.equals(phase)) {
            phase = leg;
            best = remaining;
            advanced = now;
            expected = now + 40 + remaining / Math.max(0.02, speed);
        }
        if (remaining < best - 0.25) {
            advanced = now;
            best = remaining;
        }
        if (now - started >= 600 || now - advanced >= 100) return Action.RECOVER;
        return now - advanced >= 60 || now > expected ? Action.ACCELERATE : Action.MOVE;
    }

    public static boolean recoverLanding(long elapsed, int goArounds, boolean flaring) {
        return flaring ? elapsed >= 1400 : goArounds >= 2 || elapsed >= 1200;
    }

    public static boolean clear(long airborne, double agl, boolean pastEnd, double forward) {
        return airborne >= 20 && agl > 2 && forward > 0 && (agl >= 12 || pastEnd);
    }
}
