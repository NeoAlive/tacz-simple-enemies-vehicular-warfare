package com.neoalive.tacz_sewv.entity.ai.navigation;

import java.util.Arrays;

/** Run with {@code ./gradlew selfCheckStraighten}. Pure: node positions and a clearance rule in. */
public final class PathStraightenerSelfCheck {

    private PathStraightenerSelfCheck() {}

    public static void main(String[] args) {
        boolean ea = false;
        assert ea = true;
        if (!ea) throw new IllegalStateException("run with -ea");

        // a 30 degree grid staircase, 20 nodes
        double[] x = new double[20];
        double[] z = new double[20];
        for (int i = 0; i < 20; i++) {
            x[i] = i + 0.5;
            z[i] = Math.floor(i * Math.tan(Math.toRadians(30))) + 0.5;
        }
        int[] tests = new int[1];

        // open ground: the staircase collapses to its two ends
        int[] open = PathStraightener.straighten(x, z, 24.0, 64, (a, b) -> true, tests);
        assert Arrays.equals(open, new int[] {0, 19}) : Arrays.toString(open);

        // a wall in the way of any leg across node 10 keeps that corner
        PathStraightener.Clear wall = (a, b) -> !(a < 10 && b > 10);
        int[] walled = PathStraightener.straighten(x, z, 24.0, 64, wall, tests);
        assert Arrays.equals(walled, new int[] {0, 10, 19}) : Arrays.toString(walled);

        // a leg is never longer than the cap
        int[] capped = PathStraightener.straighten(x, z, 8.0, 64, (a, b) -> true, tests);
        for (int k = 1; k < capped.length; k++) {
            int a = capped[k - 1], b = capped[k];
            assert b == a + 1 || Math.hypot(x[b] - x[a], z[b] - z[a]) <= 8.0 : Arrays.toString(capped);
        }

        // out of tests: what was not tested is kept as it was, nothing is dropped blind
        int[] starved = PathStraightener.straighten(x, z, 24.0, 3, (a, b) -> true, tests);
        assert tests[0] == 3;
        assert starved[starved.length - 1] == 19;
        for (int k = 1; k < starved.length; k++) assert starved[k] > starved[k - 1];
        assert starved.length >= 20 - 3 : Arrays.toString(starved);

        // nothing clear: every node kept
        int[] blocked = PathStraightener.straighten(x, z, 24.0, 64, (a, b) -> false, tests);
        assert blocked.length == 20;

        // deterministic
        assert Arrays.equals(walled, PathStraightener.straighten(x, z, 24.0, 64, wall, tests));

        System.out.println("PathStraightenerSelfCheck OK");
    }
}
