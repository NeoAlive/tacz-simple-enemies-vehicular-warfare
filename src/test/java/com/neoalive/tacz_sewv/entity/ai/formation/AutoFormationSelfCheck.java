package com.neoalive.tacz_sewv.entity.ai.formation;

import com.neoalive.tacz_sewv.entity.ai.support.FormationShape;

/** {@code ./gradlew selfCheckAutoFormation}: the pure auto formation rules. */
public final class AutoFormationSelfCheck {

    public static void main(String[] args) {
        // Enemy kind picks the shape.
        assert AutoFormationRules.forEnemy(AutoFormationRules.Enemy.INFANTRY, 6).shape() == FormationShape.WEDGE;
        AutoFormationRules.Layout armour = AutoFormationRules.forEnemy(AutoFormationRules.Enemy.ARMOUR, 6);
        assert armour.shape() == FormationShape.LINE && armour.rowSize() == 6 : "armour is one wide rank";
        assert AutoFormationRules.forEnemy(AutoFormationRules.Enemy.AIR, 6).width() > 1.0f : "air spreads out";

        // Random W x B stays in [1, n], W = 1 is a column, and a seed always rolls the same.
        boolean sawColumn = false;
        boolean sawWide = false;
        for (long seed = 0; seed < 500; seed++) {
            AutoFormationRules.Layout l = AutoFormationRules.randomGrid(seed, 6);
            assert l.rowSize() >= 1 && l.rowSize() <= 6;
            if (l.shape() == FormationShape.COLUMN) {
                assert l.rowSize() == 1;
                sawColumn = true;
            }
            if (l.rowSize() == 6) sawWide = true;
            assert l.equals(AutoFormationRules.randomGrid(seed, 6)) : "deterministic";
        }
        assert sawColumn && sawWide : "the whole range is reachable";

        // The order roll is near its chance.
        int hits = 0;
        for (long seed = 0; seed < 10000; seed++) if (AutoFormationRules.roll(seed, 0.5)) hits++;
        assert hits > 4500 && hits < 5500 : "roll " + hits;
        assert !AutoFormationRules.roll(7, 0.0) && AutoFormationRules.roll(7, 1.0);

        FormationFrame north = FormationFrame.facing(0, 64, 0, 0, -1);

        // Open ground: the layout asked for is kept.
        AutoFormationRules.Fit open = AutoFormationRules.fit(armour, north, 12.0, 6, (x, z) -> true);
        assert open.layout().equals(armour);

        // A corridor 30 blocks wide: a 6-wide line at 12 spacing (60+ blocks) cannot fit, it narrows.
        AutoFormationRules.Column corridor = (x, z) -> Math.abs(x) <= 15;
        AutoFormationRules.Fit narrow = AutoFormationRules.fit(armour, north, 12.0, 6, corridor);
        assert narrow.layout().rowSize() < 6 : "narrowed";
        assert AutoFormationRules.passed(narrow.pass()) : "and fits";

        // Nowhere fits: it ends on a column rather than giving up.
        AutoFormationRules.Fit none = AutoFormationRules.fit(armour, north, 12.0, 6, (x, z) -> false);
        assert none.layout().shape() == FormationShape.COLUMN;
        assert none.slots().length == 6 && none.pass().length == 6;

        System.out.println("AutoFormationSelfCheck OK");
    }
}
