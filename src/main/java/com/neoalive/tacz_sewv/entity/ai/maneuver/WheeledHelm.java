package com.neoalive.tacz_sewv.entity.ai.maneuver;

/**
 * Who may put a wheeled hull into reverse, and when. Six recovery paths in the driver used to arm
 * themselves independently, so one ending let the next start on the following tick and a hull
 * cycled plan, back-and-fill, unstick and fan reverse without getting anywhere. They now ask here
 * first.
 *
 * <ul>
 * <li>One episode at a time. The writers never run together (each returns before the others are
 * reached), so a running episode simply refuses the rest.</li>
 * <li>After an episode ends, {@link #SETTLE_TICKS} of forward driving before the next, except
 * {@link Kind#UNSTICK}: that one answers real contact, which forward driving cannot.</li>
 * <li>At most {@link #BUDGET} episodes per destination inside {@link #BUDGET_TICKS}. Past that the
 * answer is {@link Verdict#EXHAUSTED} and the driver stops reversing and scrapes out instead. Real
 * progress ({@link #PROGRESS_BLOCKS} closer) or a new destination gives the budget back.</li>
 * </ul>
 *
 * <p>Pure: game time, the destination and its distance in, a verdict out.
 */
public final class WheeledHelm {

    /** {@code HYBRID} is never requested: it is what an exhausted helm escalates to, and is only observed. */
    public enum Kind { BANK_LIP, UNSTICK, FAN_REVERSE, PLAN, BACK_AND_FILL, HYBRID }

    public enum Verdict { GRANT, REFUSE, EXHAUSTED }

    public static final long SETTLE_TICKS = 30;
    public static final int BUDGET = 3;
    public static final long BUDGET_TICKS = 600;
    public static final double PROGRESS_BLOCKS = 3.0;
    /** A destination moved further than this is a new one. */
    public static final double DEST_MOVED = 4.0;

    private Kind active;
    private long settleUntil = Long.MIN_VALUE;
    private int spent;
    private long windowStart = Long.MIN_VALUE;
    private double destX = Double.NaN;
    private double destZ = Double.NaN;
    private double bestDist = Double.NaN;

    /**
     * Note where the hull is headed, once per driving tick: a new destination or real progress
     * toward this one returns the budget, and an expired window does too.
     */
    public void track(long now, double dx, double dz, double dist) {
        boolean moved = Double.isNaN(this.destX)
                || (dx - this.destX) * (dx - this.destX) + (dz - this.destZ) * (dz - this.destZ)
                        > DEST_MOVED * DEST_MOVED;
        if (moved) {
            this.destX = dx;
            this.destZ = dz;
            this.bestDist = dist;
            refill();
            return;
        }
        if (dist < this.bestDist - PROGRESS_BLOCKS) {
            this.bestDist = dist;
            refill();
            return;
        }
        if (this.windowStart != Long.MIN_VALUE && now - this.windowStart >= BUDGET_TICKS) refill();
    }

    /**
     * Report which episode is running this tick, or null. The end of an episode is seen here, so no
     * writer has to remember to say it finished.
     */
    public void observe(Kind running, long now) {
        if (this.active != null && running != this.active) {
            this.settleUntil = now + SETTLE_TICKS;
            this.active = running;
            return;
        }
        if (this.active == null && running != null) this.active = running;
    }

    public Verdict request(Kind kind, long now) {
        if (this.active != null) return Verdict.REFUSE;
        if (kind != Kind.UNSTICK && now < this.settleUntil) return Verdict.REFUSE;
        if (this.spent >= BUDGET) return Verdict.EXHAUSTED;
        if (this.spent == 0) this.windowStart = now;
        this.spent++;
        this.active = kind;
        return Verdict.GRANT;
    }

    /** A granted episode that could not start after all (nowhere clear to back into): no budget spent. */
    public void refund(Kind kind) {
        if (this.active != kind) return;
        this.active = null;
        this.spent = Math.max(0, this.spent - 1);
    }

    /** Below this speed (blocks/tick) the hull counts as stopped and may shift. */
    public static final double STOP_SPEED = 0.03;
    /** Never brake longer than this: a hull rolling downhill would otherwise never shift. */
    public static final int MAX_BRAKE_TICKS = 15;

    /**
     * Stop before shifting. SBW turns the bow by the sign of engine power, and the back key drains
     * power four times faster than the hull loses way, so reversing while still rolling ahead swings
     * the bow against the plan. {@code want} is +1 ahead, -1 astern, 0 neither; {@code along} the
     * hull's speed along its bow, ahead positive.
     */
    public static boolean mustBrake(int want, double along, int brakeTicks) {
        if (want == 0 || Math.abs(along) < STOP_SPEED || brakeTicks >= MAX_BRAKE_TICKS) return false;
        return Math.signum(along) != want;
    }

    public Kind active() {
        return this.active;
    }

    public int left() {
        return BUDGET - this.spent;
    }

    /** Forget everything, for a new hull or a goal stop. */
    public void reset() {
        this.active = null;
        this.settleUntil = Long.MIN_VALUE;
        this.destX = Double.NaN;
        this.destZ = Double.NaN;
        this.bestDist = Double.NaN;
        refill();
    }

    private void refill() {
        this.spent = 0;
        this.windowStart = Long.MIN_VALUE;
    }
}
