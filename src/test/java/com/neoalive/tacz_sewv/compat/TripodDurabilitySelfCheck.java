package com.neoalive.tacz_sewv.compat;

/**
 * Fight times for the tripod retune. Run via {@code ./gradlew selfCheckTripodDurability}.
 */
public final class TripodDurabilitySelfCheck {

    public static void main(String[] args) {
        check(TripodDurability.shieldCap(48000.0F) == 12000.0F, "shield pool");
        check(TripodDurability.shieldCap(10000.0F) == 10000.0F, "unknown capacity left alone");

        check(TripodDurability.shieldHit(9.0) < 1.0, "rifle barely chips the shield");
        check(TripodDurability.shieldHit(45.0) == 11.25, "autocannon quarter");
        check(TripodDurability.shieldHit(700.0) == 700.0, "tank shell full");
        check(TripodDurability.shieldHit(Double.NaN) == 0.0, "nan shield hit");

        check(Math.abs(TripodDurability.bodyHit(9.0F) - 1.8F) < 1.0E-5F, "rifle fifth of body");
        check(TripodDurability.bodyHit(700.0F) == 700.0F, "tank shell full body");
        check(TripodDurability.bodyHit(9.0F) * 2.0F < 2000.0F, "two rifle rounds do not kill");
        check(TripodDurability.bodyHit(700.0F) * 2.0F < 2000.0F, "two AP shells do not kill");
        check(TripodDurability.bodyHit(700.0F) * 3.0F >= 2000.0F, "three AP shells kill");

        float regen = TripodDurability.regen(TripodDurability.VANILLA_REGEN) * 20.0F;
        check(Math.abs(regen - 104.0F) < 0.01F, "unstrained regen 104/s, got " + regen);

        double rifles = 8 * 10 * TripodDurability.shieldHit(9.0);
        check(rifles < regen, "eight rifles cannot drain the shield, dps " + rifles);

        double twoTanks = 2 * (700.0 / 5.0);
        double net = twoTanks - regen;
        check(net > 0.0, "two tanks outpace regen");
        double seconds = TripodDurability.SHIELD / net;
        check(seconds > 30.0 && seconds < 90.0, "two tanks drop the shield in 30-90s, got " + seconds);

        double oneTank = 700.0 / 5.0;
        check(oneTank > regen, "one tank still makes progress");

        check(TripodDurability.hullHeatTtkTicks(32.0F, 2) <= 10, "stock 32x two beams kill in half a second");
        int oneBeam = TripodDurability.hullHeatTtkTicks(TripodDurability.HULL_HEAT_MULT, 1);
        int twoBeams = TripodDurability.hullHeatTtkTicks(TripodDurability.HULL_HEAT_MULT, 2);
        check(oneBeam >= 40 && oneBeam <= 80, "retuned one beam melts a T-90 in 2-4s, ticks " + oneBeam);
        check(twoBeams >= 30 && twoBeams <= 70, "retuned two beams still take over a second, ticks " + twoBeams);
        check(TripodDurability.hullHeatTtkTicks(TripodDurability.EASY_HULL_HEAT_MULT, 1) > oneBeam,
                "Easy Mode heat ray lasts longer than normal");
        float scaled = TripodDurability.rescaleHullHeat(576.0F, 32.0F, 4.0F);
        check(Math.abs(scaled - 72.0F) < 1.0E-4F, "32x pulse 576 becomes 4x pulse 72, got " + scaled);

        System.out.println("TripodDurabilitySelfCheck OK");
    }

    private static void check(boolean ok, String what) {
        if (!ok) throw new AssertionError("TripodDurabilitySelfCheck failed: " + what);
    }

    private TripodDurabilitySelfCheck() {}
}
