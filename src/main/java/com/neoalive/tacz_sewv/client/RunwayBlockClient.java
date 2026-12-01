package com.neoalive.tacz_sewv.client;

import com.neoalive.tacz_sewv.block.RunwayBlockEntity;

/**
 * Dish yaw for the runway marker. Baked by {@link FobBlockClient} ({@code Kind.RUNWAY}); this
 * only samples the spin while a cleared airport is cached. Driven from game time so the period
 * matches {@code sewv/runway_block.animation.json} (one turn every 7 s, negative Y) at any FPS.
 */
public final class RunwayBlockClient {

    /** Degrees per game tick: -360 over 7 s × 20 t/s. */
    private static final float SPIN_DEGREES_PER_TICK = -360.0F / (7.0F * 20.0F);

    private RunwayBlockClient() {
    }

    public static float spinAngleDeg(RunwayBlockEntity be, float partialTick) {
        if (!be.hasCachedAirport() || be.getLevel() == null) {
            return 0.0F;
        }
        float angle = (be.getLevel().getGameTime() + partialTick) * SPIN_DEGREES_PER_TICK;
        angle %= 360.0F;
        if (angle > 0.0F) {
            angle -= 360.0F;
        }
        return angle;
    }
}
