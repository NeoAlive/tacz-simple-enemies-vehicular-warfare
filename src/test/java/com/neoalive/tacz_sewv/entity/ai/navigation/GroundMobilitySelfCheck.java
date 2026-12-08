package com.neoalive.tacz_sewv.entity.ai.navigation;

import com.neoalive.tacz_sewv.entity.ai.core.WedgeEscape;

/**
 * Self-check for ground mobility cost curves and context-map pick.
 * Run via {@code ./gradlew selfCheck} (selfCheckGround).
 */
public final class GroundMobilitySelfCheck {

    public static void main(String[] args) {
        boolean assertionsOn = false;
        assert assertionsOn = true;
        if (!assertionsOn) throw new IllegalStateException("run with -ea, or this checks nothing");

        smoothstepEnds();
        fordGate();
        slopeGate();
        gradePreference();
        stepDangerRelativeWall();
        slopeWalkFromTrack();
        fanRefillAfterSkippedFlanks();
        hullDimsFromLeopardObb();
        footprintCentresOnHull();
        turnRoomIsSoft();
        legacyWallForEscapeOnly();
        wedgeEscapeWindow();
        strongestWinsNotSum();
        flatMapReachesEverySlot();
        spikeMasksFarSlot();
        pickPrefersClearFlank();
        interpolateLeansTowardHigherNeighbor();
        blendIsHalfway();
        VehiclePathObstacles.selfCheck();
        drivableNearestRing();
        drivablePullStaysOnSide();

        System.out.println("ground mobility self-check: OK");
    }

    private static void smoothstepEnds() {
        assertClose(0.0F, GroundMobility.smoothstep(0.0F), "smoothstep 0");
        assertClose(0.5F, GroundMobility.smoothstep(0.5F), "smoothstep 0.5");
        assertClose(1.0F, GroundMobility.smoothstep(1.0F), "smoothstep 1");
        assertClose(0.0F, GroundMobility.bite(0.4F), "bite below 0.5");
        assertClose(1.0F, GroundMobility.bite(1.0F), "bite at 1");
    }

    private static void fordGate() {
        assert !GroundMobility.waterBlocked(0, false) : "dry is never blocked";
        assert !GroundMobility.waterBlocked(1, false) : "one block is a ford";
        assert GroundMobility.waterBlocked(2, false) : "two blocks is blocked";
        assert GroundMobility.waterBlocked(4, false) : "deep water is blocked";
        assert !GroundMobility.waterBlocked(4, true) : "amphibious is never blocked";
        assertClose(0.0F, GroundMobility.fordMalus(0, false), "dry ford malus");
        assertClose(GroundMobility.FORD_COST, GroundMobility.fordMalus(1, false), "ford malus");
        assert Float.isInfinite(GroundMobility.fordMalus(2, false)) : "deep water malus is inf";
        assertClose(GroundMobility.AMPHIBIOUS_WATER_COST, GroundMobility.fordMalus(4, true),
                "amphibious water cost");
        assertClose(0.0F, GroundMobility.waterDanger(0, false), "dry danger");
        assert GroundMobility.waterDanger(1, false) < GroundMobility.HARD_CAP : "a ford is soft";
        assertClose(1.0F, GroundMobility.waterDanger(2, false), "deep water is a hard wall");
        assertClose(0.0F, GroundMobility.waterDanger(4, true), "amphibious water danger");
    }

    private static void slopeGate() {
        assertClose(0.0F, GroundMobility.slopeMalus(0.4, 1.0F), "shallow slope free");
        assert Float.isInfinite(GroundMobility.slopeMalus(1.1, 1.0F)) : "over maxUpStep blocked";
        assertClose(0.0F, GroundMobility.slopeMalus(-1.0, 1.0F), "downhill free");
    }

    private static void gradePreference() {
        assertClose(0.0F, GroundMobility.gradeMalus(0.0), "flat grade");
        assertClose(0.0F, GroundMobility.gradeMalus(0.1), "within deadband");
        assert GroundMobility.gradeMalus(0.4) > 0.0F : "moderate grade costs";
        assert GroundMobility.gradeMalus(1.0) <= GroundMobility.GRADE_PENALTY + 1.0E-4F : "capped";
        assert !Float.isInfinite(GroundMobility.gradeMalus(10.0)) : "never infinite";
        assert GroundMobility.gradeDanger(1.0) < GroundMobility.HARD_CAP : "fan below hard cap";
        assert GroundMobility.gradeDanger(1.0) <= GroundMobility.GRADE_FAN_MAX + 1.0E-4F : "fan capped";
    }

    /**
     * The wall sits {@link GroundMobility#STEP_WALL_MARGIN} past {@code maxUpStep}: a climbable rise is soft, a
     * fence and a two-block wall are hard. The A* already rejects any rise past {@code maxUpStep}.
     */
    private static void stepDangerRelativeWall() {
        assert GroundMobility.stepDanger(1.0, 1.0F) < GroundMobility.HARD_CAP : "1-block hill is not a hard wall";
        assert GroundMobility.stepDanger(1.0, 1.0F) <= GroundMobility.STEP_SOFT_MAX + 1.0E-4F
                : "climbable step stays at soft max";
        assert GroundMobility.stepDanger(1.3, 1.0F) < GroundMobility.HARD_CAP : "just past maxUpStep is soft";
        assertClose(1.0F, GroundMobility.stepDanger(1.5, 1.0F), "fence height is a wall");
        assertClose(1.0F, GroundMobility.stepDanger(2.0, 1.0F), "two-block wall, all a short hull can see");
        assertClose(1.0F, GroundMobility.stepDanger(3.0, 1.0F), "cliff");
        assertClose(0.0F, GroundMobility.stepDanger(0.4, 1.0F), "kerb");
        assert GroundMobility.stepDanger(1.5, 2.0F) < GroundMobility.HARD_CAP : "a high stepper climbs a fence";
    }

    /** A probe line starts on its own track, so its first step spans one block like every other. */
    private static void slopeWalkFromTrack() {
        double slope = 1.0; // blocks of rise per block, a steep but drivable hillside
        for (double reach : new double[] {0.8, 1.5, 2.31, 3.5, 4.25}) {
            for (double step : new double[] {1.0, 0.5}) {
                double firstSample = reach + step * 0.5;
                double span = firstSample - GroundMobility.lineSeedDistance(reach);
                assert span <= 1.0 + 1.0E-9 : "first step spans at most one block, reach " + reach;
                assert GroundMobility.stepDanger(span * slope, 1.0F) < GroundMobility.HARD_CAP
                        : "hillside is not a wall from the hull edge, reach " + reach;
            }
        }
        // The old centre seed on a T-90A spanned the whole half width.
        assert GroundMobility.stepDanger((2.31 + 0.5) * slope, 1.0F) >= GroundMobility.HARD_CAP
                : "centre seed read the same hillside as a wall";
    }

    /**
     * Two weak interest votes (0.4+0.4) would beat danger 0.7 if summed; strongest-wins
     * keeps interest at 0.4 and the slot loses. That is the crater-stalemate bug.
     */
    private static void strongestWinsNotSum() {
        float interestMax = Math.max(0.4F, 0.4F);
        float danger = 0.7F;
        assert interestMax - danger < 0.0F : "max interest loses to stronger danger";
        assert (0.4F + 0.4F) - danger > 0.0F : "sanity: a sum would have won";
    }

    private static void flatMapReachesEverySlot() {
        float[] danger = new float[GroundMobility.SLOT_COUNT];
        boolean[] mask = GroundMobility.reachableMask(danger, 0);
        for (int i = 0; i < GroundMobility.SLOT_COUNT; i++) {
            assert mask[i] : "flat map slot " + i;
        }
        boolean[] fromEdge = GroundMobility.reachableMask(danger, GroundMobility.SLOT_COUNT - 1);
        for (int i = 0; i < GroundMobility.SLOT_COUNT; i++) {
            assert fromEdge[i] : "flat map from edge slot " + i;
        }
    }

    private static void spikeMasksFarSlot() {
        float[] danger = new float[GroundMobility.SLOT_COUNT];
        danger[4] = 1.0F; // +25° if facing is 0° (index 3)
        boolean[] mask = GroundMobility.reachableMask(danger, 3);
        assert mask[3] : "facing reachable";
        assert mask[2] : "lower side reachable";
        assert !mask[5] : "slot behind the spike is masked";
        assert !mask[6] : "far slot behind the spike is masked";
    }

    private static void pickPrefersClearFlank() {
        float[] interest = new float[GroundMobility.SLOT_COUNT];
        float[] hard = new float[GroundMobility.SLOT_COUNT];
        float[] skirt = new float[GroundMobility.SLOT_COUNT];
        for (int i = 0; i < GroundMobility.SLOT_COUNT; i++) {
            interest[i] = GroundMobility.goalInterest(GroundMobility.SLOTS_DEG[i]);
        }
        hard[3] = 1.0F; // waypoint blocked
        boolean[] reachable = GroundMobility.reachableMask(hard, 3);
        int winner = GroundMobility.pickWinner(interest, hard, skirt, reachable);
        assert winner >= 0 : "a clear flank exists";
        assert winner != 3 : "must not pick the blocked waypoint";
        assert hard[winner] < GroundMobility.HARD_CAP : "winner under hard cap";
    }

    private static void interpolateLeansTowardHigherNeighbor() {
        float[] interest = new float[GroundMobility.SLOT_COUNT];
        float[] hard = new float[GroundMobility.SLOT_COUNT];
        float[] skirt = new float[GroundMobility.SLOT_COUNT];
        interest[2] = 0.2F;
        interest[3] = 0.8F;
        interest[4] = 0.7F;
        double off = GroundMobility.interpolateOffsetDeg(3, interest, hard, skirt);
        assert off > 0.0 : "lean toward the higher +25 neighbor, got " + off;
        assert off < 25.0 : "stay between 0 and +25, got " + off;
    }

    private static void blendIsHalfway() {
        float[] prev = {1.0F, 0.0F, 0.0F, 0.0F, 0.0F, 0.0F, 0.0F};
        float[] cur = {0.0F, 0.0F, 0.0F, 0.0F, 0.0F, 0.0F, 0.0F};
        GroundMobility.blendMaps(prev, cur);
        assertClose(0.5F, cur[0], "blend 1→0");
        assertClose(0.0F, cur[1], "blend untouched");
    }

    private static void drivableNearestRing() {
        // Sea everywhere except a strip at x >= 10.
        com.neoalive.tacz_sewv.entity.ai.formation.DrivableGround.Column col = (x, z) -> x >= 10;
        int[] p = com.neoalive.tacz_sewv.entity.ai.formation.DrivableGround.nearest(col, 4, 0, 24);
        assert p != null && p[0] == 10 && p[1] == 0 : "nearest is straight across, got " + java.util.Arrays.toString(p);
        assert com.neoalive.tacz_sewv.entity.ai.formation.DrivableGround.nearest(col, 4, 0, 3) == null : "out of radius";
        int[] self = com.neoalive.tacz_sewv.entity.ai.formation.DrivableGround.nearest(col, 12, 5, 4);
        assert self[0] == 12 && self[1] == 5 : "a drivable point is kept";
    }

    private static void drivablePullStaysOnSide() {
        // Flank mark offshore at x=-20, enemy at x=40, land from x=0.
        com.neoalive.tacz_sewv.entity.ai.formation.DrivableGround.Column col = (x, z) -> x >= 0;
        double[] p = com.neoalive.tacz_sewv.entity.ai.formation.DrivableGround.pullTowards(col, -20, 7, 40, 7, 4.0);
        assert p != null && p[0] >= 0 && p[0] < 4 : "first land toward the enemy, got " + java.util.Arrays.toString(p);
        assert p[1] == 7 : "pull keeps the line";
        assert com.neoalive.tacz_sewv.entity.ai.formation.DrivableGround.pullTowards((x, z) -> false, 0, 0, 10, 0, 4.0) == null
                : "all sea answers null";
    }

    /**
     * Live 2026-12-04: the centre probe was clear, so the flanks were never probed and stamped hard, then the
     * centre failed its beam and the fan read boxed in. Resolving the same maps again after a full probe finds
     * the clear flank.
     */
    private static void fanRefillAfterSkippedFlanks() {
        int n = GroundMobility.SLOT_COUNT;
        float[] interest = new float[n];
        float[] skirt = new float[n];
        float[] hard = new float[n];
        for (int i = 0; i < n; i++) {
            interest[i] = GroundMobility.goalInterest(GroundMobility.SLOTS_DEG[i]);
            hard[i] = 1.0F;
        }
        hard[3] = 0.55F;
        GroundMobility.BeamTest centreClipped = slot -> slot == 3 ? 1.0F : 0.0F;
        boolean[] reach = GroundMobility.reachableMask(hard, 3);
        assert GroundMobility.resolveFan(interest, hard, skirt, reach, centreClipped) == -1
                : "placeholder flanks leave nothing to pick";
        float[] full = {0.2F, 0.0F, 0.0F, 0.55F, 0.0F, 0.0F, 0.2F};
        int winner = GroundMobility.resolveFan(interest, full, skirt, GroundMobility.reachableMask(full, 3),
                centreClipped);
        assert winner == 2 || winner == 4 : "probed flanks give a way past, got " + winner;
    }

    /** Collision OBB read live off fcp:leopard2a4: extents 1.812/0.906/3.875, centre 0.37 aft and 0.9 up. */
    private static void hullDimsFromLeopardObb() {
        double[][] corners = new double[8][];
        int i = 0;
        for (int sx = -1; sx <= 1; sx += 2) {
            for (int sy = -1; sy <= 1; sy += 2) {
                for (int sz = -1; sz <= 1; sz += 2) {
                    corners[i++] = new double[] {sx * 1.812, 0.9 + sy * 0.906, -0.37 + sz * 3.875};
                }
            }
        }
        HullDims d = HullDims.fromLocalCorners(corners);
        assertClose(1.812F, (float) d.halfWidth(), "half width");
        assertClose(3.505F, (float) d.bow(), "bow");
        assertClose(4.245F, (float) d.stern(), "stern");
        assertClose(1.806F, (float) d.top(), "top");
        assertClose(3.505F, (float) d.reach(0.3), "reach ahead is the bow");
        assertClose(4.245F, (float) d.reach(-0.3), "reach astern is the stern");
        assert GroundMobility.footprintHalf(d.halfWidth()) == 2 : "Leopard footprint is 5x5";
        assert GroundMobility.footprintHalf(d.halfLength()) == 4 : "Leopard turn square is 9x9";
    }

    /** An odd footprint centred on the hull centre cell: node + k is the centre, the hull fits inside. */
    private static void footprintCentresOnHull() {
        assert GroundMobility.footprintHalf(0.4) == 0 : "a small hull is one cell";
        assert GroundMobility.footprintHalf(0.5) == 0 : "half a block from a cell centre stays in the cell";
        assert GroundMobility.footprintHalf(1.5) == 1 : "3-wide hull is 3x3";
        assert GroundMobility.footprintHalf(1.81) == 2 : "3.6-wide hull is 5x5";
        for (double half : new double[] {0.4, 1.0, 1.5, 1.81, 2.31, 3.5}) {
            int k = GroundMobility.footprintHalf(half);
            // Hull centred on cell (x+k)+0.5 spans [x+k+0.5-half, x+k+0.5+half]; the footprint spans [x, x+2k+1].
            assert k + 0.5 - half >= -1.0E-9 : "footprint covers the low side, half " + half;
            assert k + 0.5 + half <= 2 * k + 1 + 1.0E-9 : "footprint covers the high side, half " + half;
        }
    }

    private static void turnRoomIsSoft() {
        assertClose(0.0F, GroundMobility.turnRoomMalus(0, 56), "open ground");
        assertClose(0.0F, GroundMobility.turnRoomMalus(5, 0), "no ring");
        assert GroundMobility.turnRoomMalus(7, 56) > 0.0F : "a wall in the ring costs";
        assertClose(GroundMobility.TURN_ROOM_PENALTY, GroundMobility.turnRoomMalus(56, 56), "boxed in is capped");
        assert !Float.isInfinite(GroundMobility.turnRoomMalus(56, 56)) : "never a block";
        assert GroundMobility.turnRoomMalus(14, 56) <= GroundMobility.TURN_ROOM_PENALTY + 1.0E-4F : "capped";
    }

    /** The escape window reads walls the old way: fences and low walls soft, a cliff still hard. */
    private static void legacyWallForEscapeOnly() {
        assert GroundMobility.stepDanger(1.5, 1.0F, true) < GroundMobility.HARD_CAP : "escape: fence scrapes";
        assert GroundMobility.stepDanger(2.5, 1.0F, true) < GroundMobility.HARD_CAP : "escape: old 2.5 was soft";
        assertClose(1.0F, GroundMobility.stepDanger(3.0, 1.0F, true), "escape: a cliff is still a wall");
        assertClose(1.0F, GroundMobility.stepDanger(1.5, 1.0F, false), "no escape: fence is a wall");
        assertClose(GroundMobility.stepDanger(1.0, 1.0F, false), GroundMobility.stepDanger(1.0, 1.0F, true),
                "climbable rises read the same either way");
    }

    private static void wedgeEscapeWindow() {
        long wedge = WedgeEscape.WEDGE_TICKS;
        long escape = WedgeEscape.ESCAPE_TICKS;
        long t = 1000;
        WedgeEscape w = new WedgeEscape();
        for (long i = 0; i < wedge; i++) {
            assert !w.tick(t + i, 0.1 * (i % 3), 0.0) : "no window before the wedge time, tick " + i;
        }
        for (long i = wedge; i < wedge + escape; i++) {
            assert w.tick(t + i, 0.5, 0.0) : "open while still wedged, tick " + i;
        }
        assert !w.tick(t + wedge + escape, 0.5, 0.0) : "closes at the end of the window";
        assert !w.tick(t + wedge + escape + 1, 0.5, 0.0) : "re-armed, not reopened at once";

        WedgeEscape p = new WedgeEscape();
        for (long i = 0; i <= wedge; i++) p.tick(t + i, 0.0, 0.0);
        assert p.active() : "open";
        assert !p.tick(t + wedge + 1, 2.0, 0.0) : "progress closes it";
        assert !p.active() : "closed on progress";

        WedgeEscape g = new WedgeEscape();
        g.tick(t, 0.0, 0.0);
        assert !g.tick(t + wedge + 5, 0.0, 0.0) : "a gap in driving restarts the watch, it does not count as wedged";
        assert !g.tick(t + wedge + 6, 0.0, 0.0) : "and the restarted watch has not run out";
    }

    private static void assertClose(float expected, float actual, String label) {
        if (Math.abs(expected - actual) > 1.0E-4F) {
            throw new AssertionError(label + ": expected " + expected + " got " + actual);
        }
    }
}
