package com.neoalive.tacz_sewv.entity.ai.core;

/**
 * Last resort for a wheeled hull wedged in a pocket its turning circle cannot get out of: no
 * {@link #PROGRESS_BLOCKS} of progress for {@link #WEDGE_TICKS} while driving opens an escape window of
 * {@link #ESCAPE_TICKS}, in which the ground sensor treats walls by the legacy rule (hard only past 2.5 blocks)
 * and the hull scrapes out on SBW's own collision. Progress or the end of the window closes it and re-arms the
 * watch. Pure: game time and position in, a yes or no out.
 */
public final class WedgeEscape {

    public static final double PROGRESS_BLOCKS = 1.5;
    public static final long WEDGE_TICKS = 200;
    public static final long ESCAPE_TICKS = 100;
    /** A longer gap between calls means the hull was not driving: start the watch over. */
    public static final long GAP_TICKS = 40;

    private double anchorX;
    private double anchorZ;
    private long anchorTime = Long.MIN_VALUE;
    private long lastTick = Long.MIN_VALUE;
    private long escapeUntil = Long.MIN_VALUE;

    /** One driving tick. True while the escape window is open. */
    public boolean tick(long now, double x, double z) {
        if (this.lastTick == Long.MIN_VALUE || now < this.lastTick || now - this.lastTick > GAP_TICKS) {
            reset(now, x, z);
        }
        this.lastTick = now;
        double dx = x - this.anchorX;
        double dz = z - this.anchorZ;
        if (dx * dx + dz * dz > PROGRESS_BLOCKS * PROGRESS_BLOCKS) {
            reset(now, x, z);
            return false;
        }
        if (this.escapeUntil != Long.MIN_VALUE) {
            if (now < this.escapeUntil) return true;
            reset(now, x, z);
            return false;
        }
        if (now - this.anchorTime >= WEDGE_TICKS) {
            this.escapeUntil = now + ESCAPE_TICKS;
            return true;
        }
        return false;
    }

    /** Open the window now, without waiting out the watch: the helm has run out of reverses. */
    public void open(long now, double x, double z) {
        reset(now, x, z);
        this.lastTick = now;
        this.escapeUntil = now + ESCAPE_TICKS;
    }

    public boolean active() {
        return this.escapeUntil != Long.MIN_VALUE;
    }

    /** Not driving (arrived, holding on purpose, afloat): forget the watch. */
    public void clear() {
        this.lastTick = Long.MIN_VALUE;
        this.anchorTime = Long.MIN_VALUE;
        this.escapeUntil = Long.MIN_VALUE;
    }

    private void reset(long now, double x, double z) {
        this.anchorX = x;
        this.anchorZ = z;
        this.anchorTime = now;
        this.escapeUntil = Long.MIN_VALUE;
    }
}
