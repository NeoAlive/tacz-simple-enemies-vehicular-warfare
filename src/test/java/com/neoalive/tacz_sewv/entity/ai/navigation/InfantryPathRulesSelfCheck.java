package com.neoalive.tacz_sewv.entity.ai.navigation;

import java.util.Random;

/** Headless check of the infantry path shortcuts. Run via {@code ./gradlew selfCheckInfantryPath}. */
public final class InfantryPathRulesSelfCheck {

    private static final int NO = Integer.MIN_VALUE;

    public static void main(String[] args) {
        flat();
        blocked();
        corners();
        heights();
        random();
        numbers();
        System.out.println("InfantryPathRulesSelfCheck OK");
    }

    private static void flat() {
        InfantryPathRules.Ground flat = (x, y, z, nx, nz) -> y;
        for (int gx = -24; gx <= 24; gx++) {
            for (int gz = -24; gz <= 24; gz++) {
                int[][] p = InfantryPathRules.walk(0, 64, 0, gx, 64, gz, flat);
                if (gx == 0 && gz == 0) {
                    assert p == null;
                    continue;
                }
                assert p.length == Math.max(Math.abs(gx), Math.abs(gz)) + 1 : "as short as the grid allows";
                assert p[p.length - 1][0] == gx && p[p.length - 1][2] == gz;
                connected(p);
            }
        }
        assert InfantryPathRules.walk(0, 64, 0, 25, 64, 0, flat) == null : "too far for a straight walk";
    }

    private static void blocked() {
        InfantryPathRules.Ground wall = (x, y, z, nx, nz) -> nx == 5 ? NO : y;
        assert InfantryPathRules.walk(0, 64, 0, 10, 64, 3, wall) == null;
        assert InfantryPathRules.walk(0, 64, 0, 4, 64, 3, wall) != null;
    }

    private static void corners() {
        // Diagonal gap between two blocks at (1,0) and (0,1).
        InfantryPathRules.Ground gap = (x, y, z, nx, nz) -> nx == 1 && nz == 0 || nx == 0 && nz == 1 ? NO : y;
        assert InfantryPathRules.walk(0, 64, 0, 2, 64, 2, gap) == null : "no squeezing through a corner";
        InfantryPathRules.Ground post = (x, y, z, nx, nz) -> nx == 1 && nz == 0 ? NO : y;
        assert InfantryPathRules.walk(0, 64, 0, 2, 64, 2, post) == null : "no clipping one corner";
    }

    private static void heights() {
        InfantryPathRules.Ground stairs = (x, y, z, nx, nz) -> 64 + Math.max(0, nx);
        int[][] up = InfantryPathRules.walk(0, 64, 0, 4, 68, 0, stairs);
        assert up != null && up[4][1] == 68;
        assert InfantryPathRules.walk(0, 64, 0, 4, 64, 0, stairs) == null : "goal on another floor";
        assert InfantryPathRules.walk(0, 64, 0, 4, 68, 4, stairs) == null : "no climbing on a diagonal";
    }

    /** Whatever the ground, a walk never enters a closed cell and never clips a corner. */
    private static void random() {
        Random rnd = new Random(7);
        int found = 0;
        for (int i = 0; i < 20000; i++) {
            boolean[][] shut = new boolean[21][21];
            for (boolean[] row : shut) for (int k = 0; k < 21; k++) row[k] = rnd.nextInt(12) == 0;
            InfantryPathRules.Ground g = (x, y, z, nx, nz) ->
                    nx < 0 || nz < 0 || nx > 20 || nz > 20 || shut[nx][nz] ? NO : y;
            int[][] p = InfantryPathRules.walk(10, 0, 10, rnd.nextInt(21), 0, rnd.nextInt(21), g);
            if (p == null) continue;
            found++;
            connected(p);
            for (int k = 1; k < p.length; k++) {
                assert !shut[p[k][0]][p[k][2]];
                assert p[k][0] == p[k - 1][0] || p[k][2] == p[k - 1][2]
                        || !shut[p[k][0]][p[k - 1][2]] && !shut[p[k - 1][0]][p[k][2]];
            }
        }
        assert found > 2000 : found;
    }

    private static void connected(int[][] p) {
        for (int i = 1; i < p.length; i++) {
            assert Math.max(Math.abs(p[i][0] - p[i - 1][0]), Math.abs(p[i][2] - p[i - 1][2])) == 1;
        }
    }

    private static void numbers() {
        assert InfantryPathRules.backoff(1) == 40 && InfantryPathRules.backoff(2) == 80;
        assert InfantryPathRules.backoff(3) == 160 && InfantryPathRules.backoff(99) == 160;
        assert InfantryPathRules.range(4, 96) == 32.0F && InfantryPathRules.range(90, 96) == 96.0F;
        assert InfantryPathRules.keep(0.5, 10, 5) : "a small drift keeps the route";
        assert !InfantryPathRules.keep(3.0, 10, 5) : "a large one does not";
        assert InfantryPathRules.keep(5.0, 40, 5) : "far away, more drift is fine";
        assert !InfantryPathRules.keep(0.5, 10, 41) : "never for long";
        assert !InfantryPathRules.keep(0.0, 3, 5) : "close in, always exact";
    }
}
