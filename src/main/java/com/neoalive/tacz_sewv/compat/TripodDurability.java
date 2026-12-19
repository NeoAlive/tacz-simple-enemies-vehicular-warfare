package com.neoalive.tacz_sewv.compat;

/**
 * Incoming damage against a Tripod Invasion walker. Xiaoxiang's shield is 48000 with 1300/s
 * regen, so a tank's 140 DPS never drains it. Body health stays 2000: two rifle rounds still
 * do almost nothing, three AP shells still kill.
 *
 * <p>Hit size is the weapon class. A rifle round is under 25, an autocannon or HMG under 80,
 * a tank shell or missile above that. {@code ./gradlew selfCheckTripodDurability} pins the
 * fight times.
 */
public final class TripodDurability {

    /** Xiaoxiang default. Saves store a fraction of this, so a retune keeps the fraction. */
    public static final float VANILLA_SHIELD = 48000.0F;
    /** Two tanks drop this in about a minute of AP fire. */
    public static final float SHIELD = 12000.0F;
    /** Unstrained regen after the scale: 104/s. Eight rifles cannot beat it; one tank can. */
    public static final float REGEN_SCALE = 0.08F;
    public static final float VANILLA_REGEN = 65.0F;

    static final double SMALL = 25.0;
    static final double MEDIUM = 80.0;

    /** Xiaoxiang 0.0.213 default. Two beams at this multiplier kill a T-90 in half a second. */
    public static final float XIAOXIANG_HULL_MULT = 32.0F;
    /** Hull heat-ray multiplier after the retune. One beam melts a T-90 in about three seconds. */
    public static final float HULL_HEAT_MULT = 4.0F;
    /** Easy Mode: hulls take the same pulse a body would. */
    public static final float EASY_HULL_HEAT_MULT = 1.0F;

    private TripodDurability() {}

    public static double shieldHit(double raw) {
        if (!Double.isFinite(raw) || raw <= 0.0) return 0.0;
        if (raw < SMALL) return raw * 0.05;
        if (raw < MEDIUM) return raw * 0.25;
        return raw;
    }

    public static float bodyHit(float raw) {
        if (!Float.isFinite(raw) || raw <= 0.0F) return 0.0F;
        if (raw < SMALL) return raw * 0.20F;
        if (raw < MEDIUM) return raw * 0.50F;
        return raw;
    }

    public static float regen(float vanilla) {
        if (!Float.isFinite(vanilla) || vanilla <= 0.0F) return 0.0F;
        return vanilla * REGEN_SCALE;
    }

    public static float shieldCap(float vanilla) {
        return vanilla == VANILLA_SHIELD ? SHIELD : vanilla;
    }

    /**
     * Xiaoxiang already multiplied the pulse by {@code fromMult}. Rewrite that to {@code toMult}
     * so a config of 32 becomes 4, and a config already at 4 stays 4.
     */
    public static float rescaleHullHeat(float amount, float fromMult, float toMult) {
        if (!Float.isFinite(amount) || amount <= 0.0F) return 0.0F;
        if (!Float.isFinite(fromMult) || fromMult <= 0.01F) return amount;
        if (!Float.isFinite(toMult) || toMult <= 0.0F) return amount;
        return amount * (toMult / fromMult);
    }

    /** T-90: 500 HP, All -20 then All * 0.2. Returns ticks until dead, or -1 if it survives 30 s. */
    public static int hullHeatTtkTicks(float mult, int beams) {
        float health = 500.0F;
        int[] streak = new int[beams];
        int[] last = new int[beams];
        int[] next = new int[beams];
        for (int b = 0; b < beams; b++) last[b] = -999;
        for (int t = 0; t < 600; t++) {
            for (int b = 0; b < beams; b++) {
                streak[b] = t - last[b] <= 2 ? streak[b] + 1 : 1;
                last[b] = t;
                if (streak[b] != 1 && t < next[b]) continue;
                float pulse = 18.0F + Math.min(82.0F, streak[b] * 0.8F);
                float dealt = Math.max(0.0F, (pulse * mult - 20.0F) * 0.2F);
                health -= dealt;
                next[b] = t + Math.max(1, 10 - streak[b] / 6);
                if (health <= 0.0F) return t;
            }
        }
        return -1;
    }
}
