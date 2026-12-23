package com.neoalive.tacz_sewv.entity.ai.cover;

/** {@code ./gradlew selfCheckFootCover}: how infantry cover is scored and timed. */
public final class FootCoverSelfCheck {

    public static void main(String[] args) {
        scoring();
        rhythm();
        assert !FootCoverRules.tooLong(10, 8) : "a normal detour is fine";
        assert FootCoverRules.tooLong(30, 8) : "a trip round the house is not";
        System.out.println("foot cover self-check: OK");
    }

    private static double plain(double walk, double gain) {
        return FootCoverRules.score(walk, gain, false, false, 0, false, false, false);
    }

    private static void scoring() {
        assert plain(3, 0) > plain(8, 0) : "near beats far";
        assert plain(5, 0) > plain(5, 9) : "nobody runs at the enemy to take cover";
        assert plain(5, 0) == plain(5, -9) : "falling back earns nothing, SEM paid for it";
        assert FootCoverRules.score(10, 9, false, false, 0, false, false, true)
                > FootCoverRules.score(4, 3, false, false, 0, false, false, true) : "a bound wants ground";
        double low = FootCoverRules.score(6, 0, false, true, 0, false, false, false);
        double high = FootCoverRules.score(9, 0, true, true, 0, false, false, false);
        assert high > low : "against armour a few more steps for a full wall";
        assert plain(5, 0) > FootCoverRules.score(5, 0, false, false, 2, false, true, false) : "a flanked spot is a bad spot";
        assert plain(5, 0) > FootCoverRules.score(5, 0, false, false, 2, true, false, false) : "no bunching";
    }

    private static void rhythm() {
        for (double roll = 0; roll <= 1.0; roll += 0.25) {
            assert FootCoverRules.up(roll, 0) > FootCoverRules.down(roll, 0, 1) : "an unpressed man mostly fights";
            assert FootCoverRules.down(roll, 1, 1) > FootCoverRules.down(roll, 0, 1) : "pressure keeps him down";
            assert FootCoverRules.up(roll, 1) < FootCoverRules.up(roll, 0) : "and cuts his turn up";
            assert FootCoverRules.down(roll, 0, 0.2) > FootCoverRules.down(roll, 0, 1) : "so does a wound";
            // Room for the kneel clip out, the rifle's delay and one burst.
            assert FootCoverRules.up(roll, 1) >= 27 : "never too short to fire";
        }
    }
}
