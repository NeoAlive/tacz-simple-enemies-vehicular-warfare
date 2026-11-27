package com.neoalive.tacz_sewv.entity.ai.support;

/**
 * Carrier decisions with no world reads, so {@code ./gradlew selfCheckDismount} pins them.
 * {@link CarrierRecall} and {@link AirDropSequence} own the world side.
 */
public final class CarrierRules {

    private CarrierRules() {}

    /** An aircraft is a carrier when it has a seat beyond the pilot and no weapon on any seat. */
    public static boolean airCarrier(boolean air, int[] seatWeaponCounts) {
        if (!air || seatWeaponCounts == null || seatWeaponCounts.length < 2) return false;
        for (int n : seatWeaponCounts) {
            if (n != 0) return false;
        }
        return true;
    }

    /** At least one seat that is neither crew nor a Climb handhold, i.e. somewhere to carry a squad. */
    public static boolean hasCargoSeat(boolean[] crew, boolean[] climb) {
        for (int i = 0; i < crew.length; i++) {
            if (!crew[i] && !climb[i]) return true;
        }
        return false;
    }

    public static boolean airDropGate(boolean armourTarget, double horizDistSq, double radius, double agl,
                                      double minAltitude, boolean cargo, boolean healthy, boolean cooledDown) {
        return armourTarget && cargo && healthy && cooledDown
                && agl >= minAltitude
                && horizDistSq <= radius * radius;
    }

    /** True when a carrier helicopter should leave this contact to the parachute drop, not the rappel. */
    public static boolean dropOutranksRappel(boolean rotorCarrier, boolean armourTarget, double agl,
                                             double minAltitude) {
        return rotorCarrier && armourTarget && agl >= minAltitude;
    }

    public static boolean recallEligible(boolean alive, boolean onFoot, boolean hasTarget, double distSq,
                                         double radius, boolean freeSeat) {
        return alive && onFoot && !hasTarget && freeSeat && distSq <= radius * radius;
    }

    /** The wait ends when nobody is left to come back, the hull got a new target, or time ran out. */
    public static boolean recallDone(int stillComing, long now, long started, long timeout, boolean newTarget) {
        return stillComing == 0 || newTarget || now - started >= timeout;
    }

    public static void selfCheck() {
        assert airCarrier(true, new int[] {0, 0, 0}) : "weaponless lift heli";
        assert !airCarrier(true, new int[] {0, 1, 0}) : "armed door gun";
        assert !airCarrier(true, new int[] {2, 0}) : "armed pilot";
        assert !airCarrier(true, new int[] {0}) : "single seat";
        assert !airCarrier(false, new int[] {0, 0}) : "ground hull";

        assert hasCargoSeat(new boolean[] {true, false}, new boolean[] {false, false});
        assert !hasCargoSeat(new boolean[] {true, false}, new boolean[] {false, true}) : "climb only";
        assert !hasCargoSeat(new boolean[] {true}, new boolean[] {false}) : "driver only";

        assert airDropGate(true, 50 * 50, 96, 30, 25, true, true, true);
        assert !airDropGate(false, 50 * 50, 96, 30, 25, true, true, true) : "infantry target";
        assert !airDropGate(true, 50 * 50, 96, 20, 25, true, true, true) : "too low";
        assert !airDropGate(true, 120 * 120, 96, 30, 25, true, true, true) : "too far";
        assert !airDropGate(true, 50 * 50, 96, 30, 25, false, true, true) : "no cargo";

        assert dropOutranksRappel(true, true, 30, 25);
        assert !dropOutranksRappel(true, true, 10, 25) : "low hover keeps the rappel";
        assert !dropOutranksRappel(true, false, 30, 25) : "infantry keeps the rappel";
        assert !dropOutranksRappel(false, true, 30, 25) : "armed heli keeps the rappel";

        assert recallEligible(true, true, false, 50 * 50, 100, true);
        assert !recallEligible(true, true, true, 50 * 50, 100, true) : "still fighting";
        assert !recallEligible(true, true, false, 101 * 101, 100, true) : "too far";
        assert !recallEligible(true, true, false, 50 * 50, 100, false) : "no free seat";
        assert !recallEligible(false, true, false, 50 * 50, 100, true) : "dead";
        assert !recallEligible(true, false, false, 50 * 50, 100, true) : "already riding";

        assert recallDone(0, 10, 0, 600, false) : "everyone back";
        assert recallDone(2, 600, 0, 600, false) : "timeout";
        assert recallDone(2, 10, 0, 600, true) : "new target";
        assert !recallDone(2, 10, 0, 600, false);
    }
}
