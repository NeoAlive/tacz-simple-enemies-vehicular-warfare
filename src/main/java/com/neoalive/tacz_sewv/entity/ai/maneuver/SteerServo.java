package com.neoalive.tacz_sewv.entity.ai.maneuver;

/**
 * Turns a wanted steering fraction into key presses. SBW takes keys only and does not report where the
 * wheels sit, so the fraction is tracked here from the keys sent. Each tick the shortfall is carried
 * over, so the average steering matches the target even though one press moves the wheels a fixed step.
 */
public final class SteerServo {

    /** Targets this small are straight ahead: tapping for them would never let the wheels rest. */
    static final double REST_BAND = 0.03;
    private static final double MAX_DEBT = 0.4;

    private double frac;
    private double debt;
    private long lastTick = Long.MIN_VALUE;

    public double frac() {
        return this.frac;
    }

    /** The keys were someone else's until now: {@code held} is the key they left down. */
    public void resume(long tick, int held) {
        if (this.lastTick != tick - 1) {
            this.frac = held;
            this.debt = 0.0;
        }
        this.lastTick = tick;
    }

    /** Key for this tick, and advance the tracked wheels by it. */
    public int choose(double target) {
        double want = Math.abs(target) < REST_BAND ? 0.0 : Math.max(-1.0, Math.min(1.0, target));
        int best = WheelTurnModel.KEY_NONE;
        double bestErr = Double.MAX_VALUE;
        for (int key : new int[] {WheelTurnModel.KEY_NONE, WheelTurnModel.KEY_LEFT, WheelTurnModel.KEY_RIGHT}) {
            double err = Math.abs(this.debt + want - WheelTurnModel.step(this.frac, key));
            if (err < bestErr - 1.0E-9) {
                bestErr = err;
                best = key;
            }
        }
        this.frac = WheelTurnModel.step(this.frac, best);
        this.debt = want == 0.0 ? 0.0 : Math.max(-MAX_DEBT, Math.min(MAX_DEBT, this.debt + want - this.frac));
        return best;
    }
}
