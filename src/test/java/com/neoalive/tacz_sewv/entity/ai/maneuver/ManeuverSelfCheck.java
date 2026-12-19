package com.neoalive.tacz_sewv.entity.ai.maneuver;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.SplittableRandom;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import com.neoalive.tacz_sewv.entity.ai.maneuver.ManeuverPlanner.Decision;
import com.neoalive.tacz_sewv.entity.ai.maneuver.ManeuverPlanner.Input;
import com.neoalive.tacz_sewv.entity.ai.maneuver.ManeuverPlanner.State;
import com.neoalive.tacz_sewv.entity.ai.maneuver.WheelTurnModel.Start;
import com.neoalive.tacz_sewv.entity.ai.maneuver.WheelTurnModel.Table;
import com.neoalive.tacz_sewv.entity.ai.navigation.GroundMobility;

/**
 * Headless checks for the wheeled maneuver planner. Run via {@code ./gradlew selfCheckManeuver}.
 * Numbered after the plan's verification list. Randomness here is test-only (seeded); the planner
 * itself has none.
 */
public final class ManeuverSelfCheck {

    private static final double DEG = StrictMath.PI / 180.0;
    private static final double R_MIN = WheelTurnModel.FALLBACK_R_MIN;
    private static final float S = WheelTurnModel.SBW_DEFAULT_STEERING_SPEED;
    private static final SweepCheck ALL_CLEAR = (x, z, hx, hz, reverse) -> true;

    /** Mirrored maneuver families, by (direction pattern, first bow side). Drift between the two
     * halves of a pair makes every hull in the game turn the same way. */
    private static final String[][] MIRRORED_MANEUVERS = {{"FRF_L", "FRF_R"}, {"RFR_L", "RFR_R"}};

    private static final Path PURE_ROOT = Path.of("src/main/java/com/neoalive/tacz_sewv/entity/ai/maneuver");
    private static final Pattern NON_STRICT_TRIG = Pattern.compile(
            "(?<!Strict)\\bMath\\.(sin|cos|tan|asin|acos|atan2?|exp|log|log10|pow|cbrt|hypot|expm1|log1p|sqrt|toRadians|toDegrees)\\(");

    private static void trackedPockets() {
        TrackedPlanner.Pose start = new TrackedPlanner.Pose(0, 0, 0);
        double radius = StrictMath.hypot(3, 1);
        TrackedPlanner.Clearance narrow = p -> Math.abs(p.z()) + Math.abs(StrictMath.cos(p.yaw()))
                + 3 * Math.abs(StrictMath.sin(p.yaw())) <= 1.1;
        var straight = TrackedPlanner.plan(start, 12, 0, 0.5, S, radius, narrow);
        assert straight.size() == 1 && straight.get(0).direction() == 1;
        assert !TrackedPlanner.sweep(start, new TrackedPlanner.Pose(0, 0, StrictMath.PI), radius, narrow);
        TrackedPlanner.Clearance pocket = p -> p.x() < -5 || (p.x() <= 0 && narrow.clear(p));
        var escape = TrackedPlanner.plan(start, -7, 7, 0.5, S, radius, pocket);
        assert !escape.isEmpty() && escape.get(0).direction() == -1 : escape;
        assert escape.stream().anyMatch(leg -> leg.direction() == 0 && leg.from().x() < -5);
        var previous = start;
        for (var leg : escape) {
            assert leg.from().equals(previous);
            assert TrackedPlanner.sweep(previous, leg.to(), radius, pocket);
            previous = leg.to();
        }
        assert previous.distance(new TrackedPlanner.Pose(-7, 7, 0)) <= 0.5;
        assert TrackedPlanner.plan(start, 4, 0, 1, S, radius, p -> false).isEmpty();
        assert TrackedPlanner.plan(start, 0, 7, 1, S, radius, narrow).isEmpty();
        assert TrackedPlanner.plan(start, 4, 0, 1, Double.NaN, radius, narrow).isEmpty();
    }

    private static void trackedClearance() {
        var leopard = new TrackedPlanner.Pose(299.3967076, -210.2794706, -0.120513);
        var hull = TrackedClearance.Footprint.at(leopard, 3.49775, 4.25263, 1.85037, 0);
        assert hull.penetration(303, -210, 304, -209) > 0;
        assert hull.penetration(303.25, -209.75, 303.75, -209.25) == 0;
        assert hull.penetration(303.3125, -209.25, 303.6875, -209) == 0;
        var start = new TrackedPlanner.Pose(0, 0, 0);
        var actual = TrackedClearance.Footprint.at(start, 3, 4, 1, 0);
        var padded = TrackedClearance.Footprint.at(start, 3, 4, 1, TrackedClearance.MARGIN);
        assert actual.penetration(-5, -1, -4.05, 1) == 0;
        assert padded.penetration(-5, -1, -4.05, 1) > 0;
        Map<Object, Double> initial = Map.of("wall", 0.3);
        assert !TrackedClearance.improving(initial, Map.of("wall", 0.4));
        assert !TrackedClearance.improving(initial, Map.of("other", 0.1));
        assert !TrackedClearance.improving(initial, initial);
        var release = TrackedClearance.release(start, 4, initial, (pose, contacts) -> {
            double overlap = 0.3 + pose.x();
            if (overlap > 0) contacts.put("wall", overlap);
            return true;
        });
        assert release.size() == 1 && release.get(0).direction() == -1;
        assert release.get(0).to().x() <= -0.6;
        assert TrackedClearance.release(start, 4, initial, (pose, contacts) -> false).isEmpty();
        TrackedPlanner.Clearance alley = p -> p.x() >= -9 && p.x() <= 0
                && (p.x() <= -4 || Math.abs(p.yaw()) < 0.01);
        for (double goal : new double[]{10, 250}) {
            var local = TrackedPlanner.plan(start, goal, 0, 1, S, 4, alley);
            assert !local.isEmpty() && local.get(0).direction() == -1;
            assert local.get(local.size() - 1).to().x() <= -4;
        }
    }

    public static void main(String[] args) throws IOException {
        trackedPockets();
        trackedClearance();
        boolean assertionsOn = false;
        assert assertionsOn = true;
        if (!assertionsOn) throw new IllegalStateException("run with -ea, or this checks nothing");

        checkCircleVsIntegration();      // 1
        checkShortHold();                // 2
        checkReachability();             // 3
        checkPassesWithinArrival();      // 3b
        checkFinalPointScoping();        // 4
        checkDirectlyBehind();           // 5
        checkArrivalBands();             // 6
        checkSensorVeto();               // 7
        checkNanRefusal();               // 8
        checkDeterminism();              // 9
        checkMirror();                   // 10
        checkPurity();                   // 11
        checkGearGates();                // 12
        checkGearMonotone();             // 13
        checkGearHysteresis();           // 14
        checkGearClassContrast();        // 15
        checkGearWheeledEstimate();      // 16
        checkGearPivotModel();           // 17
        checkGearFrontBias();            // 18
        checkKPointVillagePockets();     // 19
        checkKPointSealed();             // 20
        checkKPointDeterminism();        // 21
        checkSteerStep();                // 22
        checkChooseKeyConverges();       // 23
        checkPursuitNoWeave();           // 24
        checkPursuitStaircase();         // 24b
        checkPursuitCorner();            // 24c
        checkHelm();                     // 25
        checkShiftBrake();               // 26
        checkHybridOpen();               // 27
        checkHybridCorridor();           // 28
        checkHybridSealed();             // 29
        checkHybridFollowAstern();       // 30
        System.out.println("ManeuverSelfCheck OK — r_min=" + R_MIN);
    }

    // ------------------------------------------------------------------ steering and helm

    /** {@code step} is the same recurrence the tables are built from: a held left key settles on the table's yaw rate. */
    private static void checkSteerStep() {
        double s = 0.1, v = 0.4;
        double[] st = new double[3];
        for (int i = 0; i < 200; i++) WheelTurnModel.step(st, WheelTurnModel.KEY_LEFT, s, v);
        WheelTurnModel.Table t = WheelTurnModel.table(s, v, false, WheelTurnModel.Start.REST);
        double omegaFromStep = StrictMath.toRadians(12.0 * v * st[0]);
        assert Math.abs(omegaFromStep - t.omega) < 1.0E-9 : omegaFromStep + " vs " + t.omega;
        // right is the exact mirror
        double[] r = new double[3];
        for (int i = 0; i < 200; i++) WheelTurnModel.step(r, WheelTurnModel.KEY_RIGHT, s, v);
        assert Math.abs(r[0] + st[0]) < 1.0E-12;
        // no key: SBW resets the hold count and the rudder runs back to centre
        WheelTurnModel.step(st, WheelTurnModel.KEY_NONE, s, v);
        assert st[2] == 0.0;
        for (int i = 0; i < 20; i++) WheelTurnModel.step(st, WheelTurnModel.KEY_NONE, s, v);
        assert Math.abs(st[0]) < 0.01 : "rudder did not centre: " + st[0];
    }

    /** Held on a fixed target, the chosen keys bring the rudder there and keep it on the target's side. */
    private static void checkChooseKeyConverges() {
        double s = 0.1, v = 0.4;
        for (double target : new double[] {0.3, -0.2, 0.0}) {
            double[] st = {target == 0.0 ? 0.6 : 0.0, 0.0, 0.0};
            for (int i = 0; i < 60; i++) {
                int key = WheelTurnModel.chooseKey(st[0], st[1], st[2], target, s, v);
                WheelTurnModel.step(st, key, s, v);
                if (i >= 30) {
                    assert Math.abs(st[0] - target) < 0.12 : "target " + target + " rudder " + st[0] + " at " + i;
                }
            }
        }
    }

    /**
     * The weave regression: a hull 3 blocks off a straight line closes onto it under pursuit with at most one
     * overshoot, and once on it never fights itself left against right.
     */
    private static void checkPursuitNoWeave() {
        double s = 0.1, v = 0.4;
        double x = 0, y = 3, psi = 0;
        double[] st = new double[3];
        int crossings = 0;
        int lateFlips = 0;
        int lastKey = 0;
        double lastY = y;
        for (int i = 0; i < 600; i++) {
            double ld = Math.max(5.0, Math.min(12.0, 4.0 + 12.0 * v));
            double alpha = Math.atan2(-y, ld) - psi;
            double kappa = 2.0 * Math.sin(alpha) / ld;
            int key = WheelTurnModel.chooseKey(st[0], st[1], st[2], WheelTurnModel.rudderFor(kappa, false), s, v);
            WheelTurnModel.step(st, key, s, v);
            psi += StrictMath.toRadians(12.0 * v * st[0]);
            x += v * Math.cos(psi);
            y += v * Math.sin(psi);
            if (Math.signum(y) != Math.signum(lastY) && lastY != 0) crossings++;
            if (i >= 400 && key != 0 && lastKey != 0 && key != lastKey) lateFlips++;
            if (key != 0) lastKey = key;
            lastY = y;
        }
        // The hold band leaves a small standing offset (0.36 here; the old deadband controller sat 0.43 off).
        assert Math.abs(y) < 0.4 : "did not settle on the line: " + y;
        assert crossings <= 1 : "weaves across the line " + crossings + " times";
        assert lateFlips == 0 : "left/right fight once settled: " + lateFlips;
    }

    /** The driver's pursuit point ({@link PursuitPoint#along}) on {@code nodes} from node {@code from}. */
    private static double[] pursuit(double[][] nodes, int from, double x, double y, double ld) {
        double[] xs = new double[nodes.length];
        double[] zs = new double[nodes.length];
        for (int i = 0; i < nodes.length; i++) {
            xs[i] = nodes[i][0];
            zs[i] = nodes[i][1];
        }
        return PursuitPoint.along(xs, zs, from, nodes.length, x, y, ld);
    }

    /** The driver's next-node rule: a wheeled hull takes a node as reached inside 4 blocks (WHEEL_NODE_REACHED_SQ). */
    private static int advance(double[][] nodes, int from, double x, double y) {
        while (from < nodes.length - 1 && Math.hypot(nodes[from][0] - x, nodes[from][1] - y) < 4.0) from++;
        return from;
    }

    /**
     * Grid A* walks a diagonal as one-block steps. Chasing each step made the wheel chatter (50 to 98 yaw
     * reversals in this run before the smoothing and the hold band); it must now track the line calmly.
     */
    private static void checkPursuitStaircase() {
        double s = 0.1;
        for (double v : new double[] {0.3, 0.6}) {
            for (double deg : new double[] {10.0, 30.0}) {
                double[][] nodes = new double[400][];
                double tan = Math.tan(Math.toRadians(deg));
                for (int i = 0; i < nodes.length; i++) nodes[i] = new double[] {i + 0.5, Math.floor(i * tan) + 0.5};
                double x = 0.5, y = 0.5, psi = Math.toRadians(deg), lastOmega = 0, maxDev = 0;
                double[] st = new double[3];
                int reversals = 0;
                int from = 0;
                for (int t = 0; t < 400; t++) {
                    double ld = Math.max(5.0, Math.min(12.0, 4.0 + 12.0 * v));
                    from = advance(nodes, from, x, y);
                    double[] p = pursuit(nodes, from, x, y, ld);
                    double alpha = Math.atan2(p[1] - y, p[0] - x) - psi;
                    double dist = Math.hypot(p[0] - x, p[1] - y);
                    double target = WheelTurnModel.rudderFor(2.0 * Math.sin(alpha) / Math.max(dist, 3.0), false);
                    WheelTurnModel.step(st, WheelTurnModel.chooseKey(st[0], st[1], st[2], target, s, v), s, v);
                    double omega = StrictMath.toRadians(12.0 * v * st[0]);
                    if (t > 50 && Math.abs(omega) > 1e-4 && Math.abs(lastOmega) > 1e-4
                            && Math.signum(omega) != Math.signum(lastOmega)) reversals++;
                    if (Math.abs(omega) > 1e-4) lastOmega = omega;
                    psi += omega;
                    x += v * Math.cos(psi);
                    y += v * Math.sin(psi);
                    double rad = Math.toRadians(deg);
                    if (t > 50) maxDev = Math.max(maxDev, Math.abs(-Math.sin(rad) * x + Math.cos(rad) * y));
                }
                assert reversals <= 5 : "chatters on a " + deg + " degree staircase at v=" + v + ": " + reversals;
                assert maxDev < 0.8 : "drifts off a " + deg + " degree staircase at v=" + v + ": " + maxDev;
            }
        }
    }

    /** A right-angle path corner is taken without running wide past it. */
    private static void checkPursuitCorner() {
        double s = 0.1;
        double[][] nodes = new double[120][];
        for (int i = 0; i < nodes.length; i++) nodes[i] = i <= 40 ? new double[] {i, 0} : new double[] {40, i - 40};
        double x = 0, y = 0, psi = 0, v = 0, overshoot = 0;
        double[] st = new double[3];
        boolean through = false;
        int from = 0;
        for (int t = 0; t < 1200 && !through; t++) {
            double ld = Math.max(5.0, Math.min(12.0, 4.0 + 12.0 * v));
            from = advance(nodes, from, x, y);
            double[] p = pursuit(nodes, from, x, y, ld);
            double px = p[0], py = p[1];
            double alpha = Math.atan2(py - y, px - x) - psi;
            while (alpha > Math.PI) alpha -= 2 * Math.PI;
            while (alpha < -Math.PI) alpha += 2 * Math.PI;
            double target = WheelTurnModel.rudderFor(2.0 * Math.sin(alpha) / Math.max(Math.hypot(px - x, py - y), 3.0), false);
            double cap = WheelTurnModel.turnSpeed(target);
            boolean throttle = v < Math.min(cap, 0.6);
            if (v > 1.3 * cap) {
                v *= 0.85;
                throttle = false;
            }
            v = throttle ? Math.min(0.6, v + 0.02) : v * 0.97;
            double sv = Math.max(v, 0.05);
            WheelTurnModel.step(st, WheelTurnModel.chooseKey(st[0], st[1], st[2], target, s, sv), s, sv);
            psi += StrictMath.toRadians(12.0 * v * st[0]);
            x += v * Math.cos(psi);
            y += v * Math.sin(psi);
            overshoot = Math.max(overshoot, x - 40);
            through = y > 60;
        }
        assert through : "never came round the corner";
        // Measured 1.5 with the lookahead taken from the hull's foot on its leg; the old deadband controller 2.9.
        assert overshoot < 2.0 : "ran wide past the corner: " + overshoot;
    }

    private static void checkHelm() {
        WheeledHelm h = new WheeledHelm();
        long t = 1000;
        h.track(t, 100, 0, 100);
        assert h.request(WheeledHelm.Kind.PLAN, t) == WheeledHelm.Verdict.GRANT;
        h.observe(WheeledHelm.Kind.PLAN, t + 1);
        // one episode at a time
        assert h.request(WheeledHelm.Kind.BACK_AND_FILL, t + 1) == WheeledHelm.Verdict.REFUSE;
        // the end is seen by observe and opens the settle window
        h.observe(null, t + 10);
        assert h.active() == null;
        assert h.request(WheeledHelm.Kind.BACK_AND_FILL, t + 11) == WheeledHelm.Verdict.REFUSE : "settle window";
        // contact still gets an answer inside it
        assert h.request(WheeledHelm.Kind.UNSTICK, t + 12) == WheeledHelm.Verdict.GRANT;
        h.observe(null, t + 40);
        assert h.request(WheeledHelm.Kind.FAN_REVERSE, t + 40 + WheeledHelm.SETTLE_TICKS) == WheeledHelm.Verdict.GRANT;
        h.observe(null, t + 100);
        // third spent: the budget is gone
        assert h.left() == 0;
        assert h.request(WheeledHelm.Kind.PLAN, t + 200) == WheeledHelm.Verdict.EXHAUSTED;
        // real progress gives it back
        h.track(t + 210, 100, 0, 100 - WheeledHelm.PROGRESS_BLOCKS - 0.5);
        assert h.request(WheeledHelm.Kind.PLAN, t + 211) == WheeledHelm.Verdict.GRANT;
        // a refund costs nothing
        h.refund(WheeledHelm.Kind.PLAN);
        assert h.active() == null && h.left() == WheeledHelm.BUDGET;
        // a new destination gives it back, and so does the window running out
        WheeledHelm g = new WheeledHelm();
        g.track(0, 0, 0, 50);
        for (int i = 0; i < WheeledHelm.BUDGET; i++) {
            long at = i * 100L;
            assert g.request(WheeledHelm.Kind.PLAN, at) == WheeledHelm.Verdict.GRANT;
            g.observe(null, at + 1);
        }
        assert g.request(WheeledHelm.Kind.PLAN, 400) == WheeledHelm.Verdict.EXHAUSTED;
        g.track(401, 50, 0, 50);
        assert g.request(WheeledHelm.Kind.PLAN, 402) == WheeledHelm.Verdict.GRANT;
        g.observe(null, 403);
        g.request(WheeledHelm.Kind.PLAN, 500);
        g.observe(null, 501);
        g.request(WheeledHelm.Kind.PLAN, 600);
        g.observe(null, 601);
        assert g.request(WheeledHelm.Kind.PLAN, 700) == WheeledHelm.Verdict.EXHAUSTED;
        g.track(402 + WheeledHelm.BUDGET_TICKS, 50, 0, 50);
        assert g.request(WheeledHelm.Kind.PLAN, 403 + WheeledHelm.BUDGET_TICKS) == WheeledHelm.Verdict.GRANT;
    }

    private static void checkShiftBrake() {
        // rolling ahead and asked for astern: brake
        assert WheeledHelm.mustBrake(-1, 0.3, 0);
        assert WheeledHelm.mustBrake(1, -0.3, 0);
        // same direction, stopped, or no drive request: no brake
        assert !WheeledHelm.mustBrake(1, 0.3, 0);
        assert !WheeledHelm.mustBrake(-1, 0.01, 0);
        assert !WheeledHelm.mustBrake(0, 0.3, 0);
        // never forever
        assert !WheeledHelm.mustBrake(-1, 0.3, WheeledHelm.MAX_BRAKE_TICKS);
    }

    // ------------------------------------------------------------------ hybrid A*

    /** Every swept sample of every leg passes {@code check}: the route handed out is the one that was cleared. */
    private static void assertRouteClear(HybridPlanner.Result r, java.util.function.BiPredicate<Double, Double> free) {
        for (HybridPlanner.Leg leg : r.legs()) {
            for (int i = 0; i < leg.x().length; i++) {
                assert free.test(leg.x()[i], leg.z()[i]) : "route leaves the clear area at " + leg.x()[i] + "," + leg.z()[i];
            }
        }
    }

    private static SweepCheck pointCheck(java.util.function.BiPredicate<Double, Double> free) {
        return (x, z, hx, hz, reverse) -> {
            for (int i = 0; i < x.length; i++) if (!free.test(x[i], z[i])) return false;
            return true;
        };
    }

    private static double[] legEnd(HybridPlanner.Result r) {
        HybridPlanner.Leg last = r.legs().get(r.legs().size() - 1);
        return new double[] {last.x()[last.x().length - 1], last.z()[last.z().length - 1]};
    }

    /** Open ground, goal ahead: found, one leg ahead, ending inside the arrival radius. */
    private static void checkHybridOpen() {
        HybridPlanner.Input in = new HybridPlanner.Input(0, 0, 1, 0, 20, 4, 2.0, 8.0);
        HybridPlanner.Result r = HybridPlanner.plan(in, pointCheck((x, z) -> true), HybridPlanner.Limits.standard());
        assert r.found() : "no route on open ground";
        assert r.legs().size() == 1 && r.legs().get(0).dir() > 0 : "open ground needs no reversing";
        double[] e = legEnd(r);
        assert Math.hypot(e[0] - 20, e[1] - 4) <= 2.0 + 1e-9;
        HybridPlanner.Result again = HybridPlanner.plan(in, pointCheck((x, z) -> true), HybridPlanner.Limits.standard());
        assert again.nodes() == r.nodes() && again.checks() == r.checks() : "not deterministic";
    }

    /**
     * A corridor 2 blocks wide, goal behind the hull: no room to turn on an 8-block radius, so the only route is
     * astern, and it must stay in the corridor.
     */
    private static void checkHybridCorridor() {
        java.util.function.BiPredicate<Double, Double> corridor = (x, z) -> Math.abs(z) <= 1.0 && x > -40 && x < 10;
        HybridPlanner.Input in = new HybridPlanner.Input(0, 0, 1, 0, -20, 0, 2.0, 8.0);
        HybridPlanner.Result r = HybridPlanner.plan(in, pointCheck(corridor), HybridPlanner.Limits.standard());
        assert r.found() : "no route out of the corridor";
        boolean astern = false;
        for (HybridPlanner.Leg leg : r.legs()) astern |= leg.dir() < 0;
        assert astern : "a corridor too narrow to turn in must be left astern";
        assertRouteClear(r, corridor);
    }

    /** Walled in: no route, and the search stays inside its caps. */
    private static void checkHybridSealed() {
        java.util.function.BiPredicate<Double, Double> box = (x, z) -> Math.abs(x) <= 3 && Math.abs(z) <= 3;
        HybridPlanner.Limits lim = HybridPlanner.Limits.standard();
        HybridPlanner.Result r = HybridPlanner.plan(new HybridPlanner.Input(0, 0, 1, 0, 30, 0, 2.0, 8.0),
                pointCheck(box), lim);
        assert !r.found() : "found a way out of a sealed box";
        assert r.nodes() <= lim.maxNodes() + 1 && r.checks() <= lim.maxChecks();
    }

    /**
     * The executor's control law (VehicleDriver.runHybrid), ahead and astern, on SBW's steering model: a hull
     * 1.5 blocks off a straight leg closes onto it. Astern the rudder target is negated because SBW turns the bow
     * by the sign of engine power; with the wrong sign this diverges.
     */
    private static void checkHybridFollowAstern() {
        double s = 0.1, v = 0.2;
        for (int dir : new int[] {1, -1}) {
            double x = 0, z = 1.5, psi = 0;
            double[] st = new double[3];
            double[] lx = new double[201];
            double[] lz = new double[201];
            for (int i = 0; i < lx.length; i++) {
                lx[i] = dir * i * 0.5;
                lz[i] = 0;
            }
            int point = 0;
            for (int t = 0; t < 300; t++) { // 60 blocks of a 100-block leg
                while (point < lx.length - 1 && Math.abs(lx[point]) < Math.abs(x) + 0.5) point++;
                double[] p = PursuitPoint.at(lx, lz, point, lx.length, x, z, Math.max(2.5, Math.min(6.0, 2.0 + 6.0 * v)));
                double tx = dir * Math.cos(psi), tz = dir * Math.sin(psi);
                double bx = p[0] - x, bz = p[1] - z;
                double beta = Math.atan2(tx * bz - tz * bx, tx * bx + tz * bz);
                double rudder = WheelTurnModel.rudderFor(2.0 * Math.sin(beta) / Math.max(Math.hypot(bx, bz), 1.5), false);
                if (dir < 0) rudder = -rudder;
                WheelTurnModel.step(st, WheelTurnModel.chooseKey(st[0], st[1], st[2], rudder, s, v), s, v);
                // SBW: yRot -= gain * v * rudder * sign(power); left-positive heading gains it
                psi += StrictMath.toRadians(12.0 * v * st[0]) * dir;
                x += dir * v * Math.cos(psi);
                z += dir * v * Math.sin(psi);
            }
            assert Math.abs(z) < 0.5 : (dir < 0 ? "astern" : "ahead") + " pursuit did not close on the leg: " + z;
        }
    }

    // ------------------------------------------------------------------ k-point

    /**
     * The village pocket in New World (2), read live on 2026-12-04: x -336..-314 from column 0, z -26 down.
     * A digit is the block height above the ground, f a fence. Cells 2 or more high and fences are blocked.
     */
    private static final int MAP_X0 = -336;
    private static final int MAP_Z0 = -26;
    private static final String[] VILLAGE = {
        ".......................",
        ".......................",
        "..45555444.....555555..",
        "..45555555.....5444.5..",
        "..45111555....114124...",
        "..45111555.....14124...",
        "..45115555....114124...",
        "..45115444.....5.44.5..",
        "..451154.......555555..",
        "..451154...............",
        "..451154...............",
        "..452254.....f.........",
        "..455554...............",
        "..455554...............",
        ".......................",
        ".....555555............",
        ".....5.44.5............",
        "......41.4...........ff",
        "......4..4...f.........",
        "......4..4......f......",
        ".....5.44.5.....f..1...",
        ".....555555.....f455.55",
        "................f455555",
    };

    private static boolean villageBlocked(int x, int z) {
        int row = z - MAP_Z0;
        int col = x - MAP_X0;
        if (row < 0 || row >= VILLAGE.length || col < 0 || col >= VILLAGE[row].length()) return false;
        char c = VILLAGE[row].charAt(col);
        return c == 'f' || (c >= '2' && c <= '9');
    }

    /**
     * SBW's OBB-against-block collision pushes a hull along a wall it grazes, so a graze this deep is not a block.
     * The live sensor only tests the leading edge; this fixture tests the whole rectangle, less this contact.
     */
    private static final double CONTACT = 0.15;

    /** Oriented hull rectangle at every sample, against blocked cells: independent of the sensor code. */
    private static SweepCheck hullRect(double half, double bow, double stern,
                                       java.util.function.BiPredicate<Integer, Integer> blocked) {
        double h = half - CONTACT;
        double b = bow - CONTACT;
        double st = stern - CONTACT;
        return (x, z, hx, hz, reverse) -> {
            for (int i = 0; i < x.length; i++) {
                for (double u = -st; u <= b + 1.0E-9; u += 0.25) {
                    for (double v = -h; v <= h + 1.0E-9; v += 0.25) {
                        double px = x[i] + hx[i] * u - hz[i] * v;
                        double pz = z[i] + hz[i] * u + hx[i] * v;
                        if (blocked.test((int) StrictMath.floor(px), (int) StrictMath.floor(pz))) return false;
                    }
                }
            }
            return true;
        };
    }

    /** A hull at world (x, z) with MC yaw {@code yawDeg}, routed at world (tx, tz). */
    private static Input pocket(double x, double z, double yawDeg, double tx, double tz, double steering) {
        double fx = -StrictMath.sin(yawDeg * DEG);
        double fz = StrictMath.cos(yawDeg * DEG);
        double dx = tx - x;
        double dz = tz - z;
        double ta = dx * fx + dz * fz;
        double tl = dx * fz - dz * fx;
        double rMin = WheelTurnModel.rMin(steering, false);
        return new Input(x, z, fx, fz, ta, tl, Double.NaN, -1.0, rMin, steering, false, 0.2,
                false, 3.0 * DEG, true, false, true);
    }

    /**
     * Cells the hull's rectangle covers at the start. Whole-cell walls against SBW's OBB collision overlap a hull
     * parked against them by a fraction; it cannot really be inside them, so they do not block its own moves.
     */
    private static java.util.Set<Long> startCells(Input in, double half, double bow, double stern) {
        java.util.Set<Long> cells = new java.util.HashSet<>();
        for (double u = -stern; u <= bow + 1.0E-9; u += 0.25) {
            for (double v = -half; v <= half + 1.0E-9; v += 0.25) {
                double px = in.x() + in.fx() * u - in.fz() * v;
                double pz = in.z() + in.fz() * u + in.fx() * v;
                cells.add(((long) StrictMath.floor(px) << 32) ^ ((long) StrictMath.floor(pz) & 0xFFFFFFFFL));
            }
        }
        return cells;
    }

    private static void kpointEscapes(String name, Input in, double half, double bow, double stern) {
        java.util.Set<Long> touching = startCells(in, half, bow, stern);
        SweepCheck check = hullRect(half, bow, stern, (x, z) -> villageBlocked(x, z)
                && !touching.contains(((long) x << 32) ^ ((long) z & 0xFFFFFFFFL)));
        assert ManeuverPlanner.planMultiPoint(in, check) == null : name + ": the three-point search already solves it";
        KPointPlanner.Result r = KPointPlanner.plan(in, check, KPointPlanner.Limits.forHull(Math.max(bow, stern)));
        Maneuver m = r.maneuver();
        assert m != null : name + ": no k-point plan (nodes " + r.nodes() + ", checks " + r.checks() + ")";
        assert m.tight() : name + ": k-point plans are tight";
        assert ManeuverPlanner.clear(in, m, check) : name + ": replayed samples hit a wall " + m;
        double[] p = {0.0, 0.0, 0.0, 0.0};
        ManeuverPlanner.Tables t = new ManeuverPlanner.Tables(in, in.planSpeed());
        for (int i = 0; i < m.dirs().length; i++) {
            assert ManeuverPlanner.advance(p, t.byStart[Start.SAME.ordinal()], m.sweep()[i], m.dirs()[i],
                    m.left()[i]) : name + ": unreachable segment";
            p[3] += KPointPlanner.PRESTEER_TICKS;
        }
        assert Math.abs(KPointPlanner.headingError(in, p)) <= KPointPlanner.GOAL_RAD + 1.0E-9
                : name + ": does not end facing the route " + m;
        assert StrictMath.abs(p[3] - m.ticks()) < 1.0E-6 : name + ": predicted ticks drift from the replay";
        System.out.println("kpoint " + name + ": " + m + " nodes=" + r.nodes() + " checks=" + r.checks());
    }

    /** 19: the two live pockets. LAV r_min about 10 (steering 0.08); the pickup routed up the alley behind it. */
    private static void checkKPointVillagePockets() {
        kpointEscapes("lav", pocket(-324.0, -18.4, -23.0, -312.0, -24.0, 0.08), 1.44, 3.06, 3.56);
        kpointEscapes("pickup", pocket(-326.7, -17.2, 0.0, -324.0, -28.0, 0.08), 1.25, 2.6, 2.6);
    }

    /** 20: walled in a block off every side: no plan, and the search stops at its caps. */
    private static void checkKPointSealed() {
        SweepCheck sealed = hullRect(1.44, 3.06, 3.56, (x, z) -> Math.abs(x + 0.5) > 4.5 || Math.abs(z + 0.5) > 4.5);
        Input in = pocket(0.0, 0.0, 0.0, 0.0, -20.0, 0.08);
        KPointPlanner.Limits lim = KPointPlanner.Limits.forHull(3.56);
        KPointPlanner.Result r = KPointPlanner.plan(in, sealed, lim);
        assert r.maneuver() == null : "sealed: a plan out of a closed box " + r.maneuver();
        assert r.nodes() <= lim.maxNodes() + 1 : "sealed: node cap";
        assert r.checks() <= lim.maxChecks() : "sealed: check cap";
    }

    /** 21: the same input gives the same plan. */
    private static void checkKPointDeterminism() {
        Input in = pocket(-324.0, -18.4, -23.0, -312.0, -24.0, 0.08);
        java.util.Set<Long> touching = startCells(in, 1.44, 3.06, 3.56);
        SweepCheck check = hullRect(1.44, 3.06, 3.56, (x, z) -> villageBlocked(x, z)
                && !touching.contains(((long) x << 32) ^ ((long) z & 0xFFFFFFFFL)));
        Maneuver a = KPointPlanner.plan(in, check, KPointPlanner.Limits.forHull(3.56)).maneuver();
        Maneuver b = KPointPlanner.plan(in, check, KPointPlanner.Limits.forHull(3.56)).maneuver();
        assert a != null && b != null : "determinism: no plan";
        assert java.util.Arrays.equals(a.dirs(), b.dirs()) && java.util.Arrays.equals(a.left(), b.left())
                && java.util.Arrays.equals(a.sweep(), b.sweep()) : "determinism: plans differ";
    }

    // ------------------------------------------------------------------ helpers

    private static Input route(double ta, double tl, boolean finalPoint, boolean tracked, boolean preferLeft) {
        return new Input(0.0, 0.0, 0.0, 1.0, ta, tl, Double.NaN, -1.0, R_MIN, S, false, 0.5,
                tracked, 3.0 * DEG, finalPoint, false, preferLeft);
    }

    private static Input arrival(double phi, boolean tracked, boolean wasAligning, boolean preferLeft) {
        return new Input(0.0, 0.0, 0.0, 1.0, 0.0, 0.0, phi, 10.0, tracked ? Double.NaN : R_MIN, S, false, 0.2,
                tracked, 0.0, true, wasAligning, preferLeft);
    }

    private static Input withRMin(Input in, double rMin) {
        return new Input(in.x(), in.z(), in.fx(), in.fz(), in.ta(), in.tl(), in.phi(), in.arriveRadius(), rMin,
                in.steeringSpeed(), in.fluid(), in.planSpeed(), in.tracked(), in.straightThreshold(),
                in.finalPoint(), in.wasAligning(), in.preferLeft());
    }

    private static boolean bitEqual(Maneuver x, Maneuver y) {
        if (x == null || y == null) return x == y;
        for (int i = 0; i < x.dirs().length; i++) {
            if (x.dirs()[i] != y.dirs()[i] || x.left()[i] != y.left()[i]) return false;
            if (Double.doubleToRawLongBits(x.sweep()[i]) != Double.doubleToRawLongBits(y.sweep()[i])) return false;
        }
        return Double.doubleToRawLongBits(x.score()) == Double.doubleToRawLongBits(y.score())
                && Double.doubleToRawLongBits(x.ticks()) == Double.doubleToRawLongBits(y.ticks());
    }

    private static String family(Maneuver m) {
        return (m.dirs()[0] > 0 ? "FRF_" : "RFR_") + (m.left()[0] ? "L" : "R");
    }

    // ------------------------------------------------------------------ 1

    /** The classification circle R = d^2/(2l): a unicycle at curvature 1/R, integrated (midpoint,
     * h = 1e-3) over arc length R * 2 theta, reaches the target and ends at heading 2 theta. */
    private static void checkCircleVsIntegration() {
        SplittableRandom rnd = new SplittableRandom(1);
        int tested = 0;
        while (tested < 1000) {
            double d = 1.0 + rnd.nextDouble() * 29.0;
            double theta = (rnd.nextDouble() * 2.0 - 1.0) * 110.0 * DEG;
            double a = d * StrictMath.cos(theta);
            double l = d * StrictMath.sin(theta);
            if (Math.abs(l) < 1.0E-3) continue;
            double r = d * d / (2.0 * l);
            if (Math.abs(r) > 100.0) continue;
            double arc = Math.abs(r * 2.0 * theta);
            double h = 1.0E-3;
            int steps = (int) StrictMath.ceil(arc / h);
            h = arc / steps;
            double pa = 0.0;
            double pl = 0.0;
            double psi = 0.0;
            double k = 1.0 / r;
            for (int i = 0; i < steps; i++) {
                double mid = psi + 0.5 * h * k;
                pa += h * StrictMath.cos(mid);
                pl += h * StrictMath.sin(mid);
                psi += h * k;
            }
            assert Math.hypot(pa - a, pl - l) < 1.0E-3 : "circle misses target d=" + d + " theta=" + theta;
            assert Math.abs(ManeuverPlanner.wrap(psi - 2.0 * theta)) < 1.0E-6 : "arrival heading != 2 theta";
            tested++;
        }
    }

    // ------------------------------------------------------------------ 2

    /** Independent copy of SBW's recurrence, stepped naively: left key, forward. */
    private static double[][] naive(double s, double v, Start start, int ticks) {
        double r = 0.0;
        double d = 0.0;
        double hold = 0.0;
        double k = Math.max(0.78 - 0.25 * v, 0.1);
        if (start != Start.REST) {
            double sign = start == Start.SAME ? -1.0 : 1.0; // SAME settles on left (-), OPPOSITE on right (+)
            for (int i = 0; i < 400; i++) {
                hold++;
                d += sign * s * 0.12 * Math.min(hold, 10.0);
                d *= k;
                r = Math.max(-0.8, Math.min(0.8, r - d)) * 0.75;
            }
        }
        double[][] out = new double[3][ticks + 1];
        for (int t = 1; t <= ticks; t++) {
            hold++;
            d -= s * 0.12 * Math.min(hold, 10.0);
            d *= k;
            r = Math.max(-0.8, Math.min(0.8, r - d)) * 0.75;
            out[2][t] = out[2][t - 1] + StrictMath.toRadians(12.0 * v * r);
            out[0][t] = out[0][t - 1] + v * StrictMath.cos(out[2][t]);
            out[1][t] = out[1][t - 1] + v * StrictMath.sin(out[2][t]);
        }
        return out;
    }

    private static double distToPolyline(double pa, double pl, double[] xa, double[] xl) {
        double best = Math.hypot(pa - xa[0], pl - xl[0]);
        for (int i = 1; i < xa.length; i++) {
            double ax = xa[i - 1];
            double az = xl[i - 1];
            double bx = xa[i] - ax;
            double bz = xl[i] - az;
            double len2 = bx * bx + bz * bz;
            double t = len2 < 1.0E-18 ? 0.0 : Math.max(0.0, Math.min(1.0, ((pa - ax) * bx + (pl - az) * bz) / len2));
            best = Math.min(best, Math.hypot(pa - (ax + t * bx), pl - (az + t * bz)));
        }
        return best;
    }

    private static double[][] withOrigin(double[][] local) {
        int n = local[0].length;
        double[] a = new double[n + 1];
        double[] l = new double[n + 1];
        System.arraycopy(local[0], 0, a, 1, n);
        System.arraycopy(local[1], 0, l, 1, n);
        return new double[][] {a, l};
    }

    /**
     * Short holds, from rest and from opposite lock: the composed model equals naive stepping, the
     * naive footprint stays within 0.5 block of the planner's samples, and an ideal r_min circle
     * does NOT — so this check would catch a regression to closed-form samples.
     */
    private static void checkShortHold() {
        boolean circleFailedSomewhere = false;
        int compared = 0;
        for (double s : new double[] {0.03, 0.1}) {
            for (double v : new double[] {0.2, 0.5}) {
                for (Start start : new Start[] {Start.REST, Start.OPPOSITE}) {
                    Table t = WheelTurnModel.table(s, v, false, start);
                    for (int n = 1; n <= 15; n++) {
                        double[][] nv = naive(s, v, start, n);
                        double sweep = nv[2][n];
                        boolean firstReach = sweep > 0.0;
                        for (int k = 0; k < n && firstReach; k++) firstReach = nv[2][k] < sweep;
                        if (!firstReach) continue; // still unwinding: not yet a net swing this way
                        double[] end = WheelTurnModel.segmentEnd(t, sweep, false, true);
                        assert end != null;
                        assert Math.abs(end[0] - nv[0][n]) < 1.0E-6 && Math.abs(end[1] - nv[1][n]) < 1.0E-6
                                : "composition != naive s=" + s + " v=" + v + " " + start + " n=" + n;
                        assert Math.abs(end[3] - n) < 1.0E-6 : "tick count";
                        // reverse / mirror identities
                        double[] rr = WheelTurnModel.segmentEnd(t, sweep, true, false);
                        assert rr[0] == -end[0] + 0.0 && rr[1] == end[1] && rr[2] == -end[2] : "reverse/mirror identity";
                        compared++;

                        double[][] poly = withOrigin(WheelTurnModel.segmentSamples(t, sweep, false, true));
                        double[][] circle = circleSamples(WheelTurnModel.rMin(s, false), sweep);
                        double worstModel = 0.0;
                        double worstCircle = 0.0;
                        for (int k = 1; k <= n; k++) {
                            worstModel = Math.max(worstModel, distToPolyline(nv[0][k], nv[1][k], poly[0], poly[1]));
                            worstCircle = Math.max(worstCircle, distToPolyline(nv[0][k], nv[1][k], circle[0], circle[1]));
                        }
                        assert worstModel <= 0.5 : "footprint outside cleared samples by " + worstModel;
                        if (worstCircle > 0.5) circleFailedSomewhere = true;
                    }
                }
            }
        }
        assert compared > 20 : "short-hold compared too few cases: " + compared;
        assert circleFailedSomewhere : "an ideal-circle sample set passed every short hold — the check is blind";
    }

    private static double[][] circleSamples(double r, double sweep) {
        int n = Math.max(2, (int) StrictMath.ceil(r * sweep) + 1);
        double[] a = new double[n + 1];
        double[] l = new double[n + 1];
        for (int i = 0; i <= n; i++) {
            double p = sweep * i / n;
            a[i] = r * StrictMath.sin(p);
            l[i] = r * (1.0 - StrictMath.cos(p));
        }
        return new double[][] {a, l};
    }

    // ------------------------------------------------------------------ 3

    private static void checkReachability() {
        SplittableRandom rnd = new SplittableRandom(3);
        for (int i = 0; i < 5000; i++) {
            double d = 1.0 + rnd.nextDouble() * 40.0;
            double theta = (4.0 + rnd.nextDouble() * 106.0) * DEG * (rnd.nextBoolean() ? 1 : -1);
            double l = d * StrictMath.sin(theta);
            Decision dec = ManeuverPlanner.classify(route(d * StrictMath.cos(theta), l, true, false, true));
            boolean reach = d * d / (2.0 * Math.abs(l)) >= R_MIN;
            if (reach) assert dec.state() == State.ARC : "reachable final point not ARC " + dec;
            else assert dec.state() == State.MULTI_POINT && dec.plan() : "unreachable final point not planned " + dec;
        }
    }

    // ------------------------------------------------------------------ 3b

    private static Input routeArrive(double ta, double tl, double arrive) {
        return new Input(0.0, 0.0, 0.0, 1.0, ta, tl, Double.NaN, arrive, R_MIN, S, false, 0.5,
                false, 3.0 * DEG, true, false, true);
    }

    /** A final point the hull rolls past inside the arrival radius is reached, not planned. */
    private static void checkPassesWithinArrival() {
        // The reported case: 4 ahead, 1.6 to the side (4.3 out), a 3-block formation radius.
        assert (16.0 + 1.6 * 1.6) / (2.0 * 1.6) < R_MIN : "test geometry must fail the bare arc rule";
        Decision bare = ManeuverPlanner.classify(routeArrive(4.0, 1.6, -1.0));
        assert bare.state() == State.MULTI_POINT && bare.plan() : "no radius known must keep the old rule: " + bare;
        Decision near = ManeuverPlanner.classify(routeArrive(4.0, 1.6, 3.0));
        assert near.state() == State.ARC && !near.plan() : "a slot passed inside the radius must roll: " + near;
        Decision mirror = ManeuverPlanner.classify(routeArrive(4.0, -1.6, 3.0));
        assert mirror.equals(near) : "mirror must agree: " + mirror;
        // Well off to the side, nowhere near the full-lock circle: still a planned turn.
        Decision wide = ManeuverPlanner.classify(routeArrive(3.0, 5.0, 1.0));
        assert wide.state() == State.MULTI_POINT && wide.plan() : "a slot the hull cannot pass near must plan: " + wide;
        // On the full-lock circle itself (side > radius): reached by rolling round it.
        double a = 6.0, side = R_MIN - StrictMath.sqrt(R_MIN * R_MIN - a * a); // a point on that circle
        assert side > 3.0 || ManeuverPlanner.passesWithin(a, side, R_MIN, 3.0);
        assert ManeuverPlanner.passesWithin(a, side, R_MIN, 0.5) : "a point on the full-lock circle is reached";
        // Behind the hull: never, whatever the radius — looping back is worse than three points.
        assert !ManeuverPlanner.passesWithin(-2.0, 1.0, R_MIN, 3.0) : "a target behind must not count as reached";
        assert !ManeuverPlanner.passesWithin(0.0, 1.0, R_MIN, 3.0) : "a target abeam must not count as reached";
    }

    // ------------------------------------------------------------------ 4

    private static void checkFinalPointScoping() {
        double d = 10.0;
        double th = 45.0 * DEG;
        assert d / (2.0 * StrictMath.sin(th)) < R_MIN : "test geometry must be inside r_min";
        Decision mid = ManeuverPlanner.classify(route(d * StrictMath.cos(th), d * StrictMath.sin(th), false, false, true));
        assert mid.state() == State.ARC && !mid.plan() : "intermediate bend must roll through: " + mid;
        Decision fin = ManeuverPlanner.classify(route(d * StrictMath.cos(th), d * StrictMath.sin(th), true, false, true));
        assert fin.state() == State.MULTI_POINT && fin.plan() : "final point inside r_min must plan: " + fin;
        double behind = 150.0 * DEG;
        Decision legacy = ManeuverPlanner.classify(route(d * StrictMath.cos(behind), d * StrictMath.sin(behind), false, false, true));
        assert legacy.state() == State.MULTI_POINT && !legacy.plan() : "intermediate behind-beam must be legacy: " + legacy;
        // 90-110 at large R on an intermediate point: today's roll-through band
        double wide = 100.0 * DEG;
        Decision band = ManeuverPlanner.classify(route(60 * StrictMath.cos(wide), 60 * StrictMath.sin(wide), false, false, true));
        assert band.state() == State.ARC : "90-110 band must stay ARC";
    }

    // ------------------------------------------------------------------ 5

    private static void checkDirectlyBehind() {
        for (double l : new double[] {0.0, -0.0}) {
            Input in = route(-10.0, l, true, false, true);
            Decision dec = ManeuverPlanner.classify(in);
            assert dec.state() == State.MULTI_POINT && dec.plan() : "dead astern must be MULTI_POINT";
            Maneuver m = ManeuverPlanner.planMultiPoint(in, ALL_CLEAR);
            assert m != null : "no plan for a target dead astern";
            for (double s : m.sweep()) assert Double.isFinite(s) && s >= 0.0 && s <= StrictMath.PI : "bad sweep " + m;
            assert Double.isFinite(m.score()) && Double.isFinite(m.ticks());
        }
    }

    // ------------------------------------------------------------------ 6

    private static void checkArrivalBands() {
        assert ManeuverPlanner.classify(arrival(10 * DEG, false, false, true)).state() == State.HOLD : "wheeled 10 enters HOLD";
        Decision twenty = ManeuverPlanner.classify(arrival(20 * DEG, false, false, true));
        assert twenty.state() == State.ALIGN && twenty.plan() : "wheeled 20 must shuffle";
        assert ManeuverPlanner.classify(arrival(10 * DEG, false, true, true)).state() == State.ALIGN : "wheeled 10 stays aligning";
        assert ManeuverPlanner.classify(arrival(7 * DEG, false, true, true)).state() == State.HOLD : "wheeled 7 holds";
        Decision tracked = ManeuverPlanner.classify(arrival(10 * DEG, true, false, true));
        assert tracked.state() == State.ALIGN && !tracked.plan() : "tracked 10 must pivot, never hold";
        assert ManeuverPlanner.classify(arrival(Double.NaN, false, true, true)).state() == State.HOLD : "no heading holds";

        // no gap, no flicker: 0 -> 30 -> 0 with the bit fed back transitions exactly twice
        boolean bit = false;
        int transitions = 0;
        for (int step = 0; step <= 120; step++) {
            double deg = step <= 60 ? step * 0.5 : (120 - step) * 0.5;
            Decision d = ManeuverPlanner.classify(arrival(deg * DEG, false, bit, true));
            assert d.state() == State.HOLD || d.state() == State.ALIGN : "arrival must be HOLD or ALIGN";
            boolean now = d.state() == State.ALIGN;
            if (now != bit) transitions++;
            bit = now;
        }
        assert transitions == 2 : "hysteresis transitions=" + transitions;

        // a shuffle stays inside the ring's hysteresis band
        Input in = arrival(20 * DEG, false, false, true);
        Maneuver m = ManeuverPlanner.planMultiPoint(in, ALL_CLEAR);
        assert m != null : "no shuffle for a 20-degree correction";
        double bound = ManeuverPlanner.SHUFFLE_BOUND * in.arriveRadius();
        for (double[][] seg : ManeuverPlanner.worldSamples(in, m)) {
            for (int i = 0; i < seg[0].length; i++) {
                assert Math.hypot(seg[0][i], seg[1][i]) <= bound + 1.0E-9 : "shuffle sample beyond the band";
            }
        }
    }

    // ------------------------------------------------------------------ 7

    /** Fake sensor over a height field: a 3-block wall at one point, judged by the real step rule. */
    private static SweepCheck wallAt(double wx, double wz, List<Integer> calls) {
        return (x, z, hx, hz, reverse) -> {
            calls.add(x.length);
            double prev = 0.0;
            for (int i = 0; i < x.length; i++) {
                double h = Math.hypot(x[i] - wx, z[i] - wz) < 0.6 ? 3.0 : 0.0;
                if (GroundMobility.stepDanger(h - prev, 1.0F) >= GroundMobility.HARD_CAP) return false;
                prev = h;
            }
            return true;
        };
    }

    private static boolean passesNear(Input in, Maneuver m, double wx, double wz) {
        for (double[][] seg : ManeuverPlanner.worldSamples(in, m)) {
            for (int i = 0; i < seg[0].length; i++) {
                if (Math.hypot(seg[0][i] - wx, seg[1][i] - wz) < 0.6) return true;
            }
        }
        return false;
    }

    private static void checkSensorVeto() {
        Input in = route(-8.0, 3.0, true, false, true);
        List<Maneuver> ranked = ManeuverPlanner.ranked(in);
        Maneuver best = ManeuverPlanner.planMultiPoint(in, ALL_CLEAR);
        assert best != null && bitEqual(best, ranked.get(0)) : "clear world returns the top candidate";
        double[][] seg0 = ManeuverPlanner.worldSamples(in, best)[0];
        int mid = seg0[0].length / 2;
        double wx = seg0[0][mid];
        double wz = seg0[1][mid];
        Maneuver expected = null;
        for (int i = 1; i < Math.min(3, ranked.size()); i++) {
            if (!passesNear(in, ranked.get(i), wx, wz)) { expected = ranked.get(i); break; }
        }
        List<Integer> calls = new ArrayList<>();
        Maneuver vetoed = ManeuverPlanner.planMultiPoint(in, wallAt(wx, wz, calls));
        assert !bitEqual(vetoed, best) : "a fouled candidate was returned";
        assert bitEqual(vetoed, expected) : "veto must return the next clear candidate unchanged";
        SweepCheck fouled = (x, z, hx, hz, reverse) -> false;
        assert ManeuverPlanner.planMultiPoint(in, fouled) == null : "all fouled must return null";
    }

    // ------------------------------------------------------------------ 8

    private static void checkNanRefusal() {
        Input fin = withRMin(route(5.0, 5.0, true, false, true), Double.NaN);
        Decision d = ManeuverPlanner.classify(fin);
        assert !d.plan() : "NaN rMin must not plan";
        assert d.state() == State.ARC : "NaN rMin classifies like the old heuristic (45 deg -> ARC), got " + d;
        Decision a = ManeuverPlanner.classify(withRMin(arrival(30 * DEG, false, false, true), Double.NaN));
        assert a.state() == State.HOLD && !a.plan() : "NaN rMin wheeled arrival holds";
        int[] counter = {0};
        SweepCheck counting = (x, z, hx, hz, reverse) -> { counter[0]++; return true; };
        boolean threw = false;
        try {
            ManeuverPlanner.planMultiPoint(fin, counting);
        } catch (IllegalArgumentException expected) {
            threw = true;
        }
        assert threw : "planMultiPoint must refuse NaN rMin";
        assert counter[0] == 0 : "no sweep may be checked for a NaN rMin";
    }

    // ------------------------------------------------------------------ 9

    private static void checkDeterminism() {
        Input[] inputs = {route(-10.0, 2.0, true, false, true), route(4.0, 6.0, true, false, false),
                arrival(25 * DEG, false, false, true), arrival(-40 * DEG, false, true, false)};
        for (Input in : inputs) {
            Maneuver x = ManeuverPlanner.planMultiPoint(in, ALL_CLEAR);
            Maneuver y = ManeuverPlanner.planMultiPoint(in, ALL_CLEAR);
            assert bitEqual(x, y) : "planner is not deterministic";
            assert ManeuverPlanner.classify(in).equals(ManeuverPlanner.classify(in));
        }
    }

    // ------------------------------------------------------------------ 10

    private static void checkMirror() {
        // the table is closed under mirroring
        for (String[] pair : MIRRORED_MANEUVERS) {
            assert pair[0].substring(0, 4).equals(pair[1].substring(0, 4)) && !pair[0].equals(pair[1]);
        }
        List<Input> grid = new ArrayList<>();
        for (double a : new double[] {-12.0, -6.0, 3.0, 7.0}) {
            for (double l : new double[] {-5.0, -1.0E-12, 0.0, 1.0E-12, 2.0, 6.0}) {
                grid.add(route(a, l, true, false, true));
                grid.add(route(a, l, true, false, false));
            }
        }
        for (double phi : new double[] {-60, -20, 20, 45, 90}) {
            grid.add(arrival(phi * DEG, false, false, true));
            grid.add(arrival(phi * DEG, false, false, false));
        }
        int compared = 0;
        for (Input in : grid) {
            Maneuver p = ManeuverPlanner.planMultiPoint(in, ALL_CLEAR);
            Maneuver q = ManeuverPlanner.planMultiPoint(in.mirrored(), ALL_CLEAR);
            if (p == null) {
                assert q == null : "mirror lost a plan";
                continue;
            }
            assert bitEqual(q, p.mirrored()) : "plan(mirror(in), !preferLeft) != mirror(plan(in)) for " + in;
            compared++;
        }
        assert compared > 20 : "mirror compared too few plans";

        // self-symmetric input: the parity bit alone picks the side, and it picks mirror images
        Maneuver left = ManeuverPlanner.planMultiPoint(route(-10.0, 0.0, true, false, true), ALL_CLEAR);
        Maneuver right = ManeuverPlanner.planMultiPoint(route(-10.0, 0.0, true, false, false), ALL_CLEAR);
        assert left != null && bitEqual(right, left.mirrored()) : "biased tie-break on a symmetric input";
        assert !family(left).equals(family(right)) : "both parities chose the same side";
    }

    // ------------------------------------------------------------------ 11

    private static void checkPurity() throws IOException {
        try (Stream<Path> files = Files.walk(PURE_ROOT)) {
            for (Path p : (Iterable<Path>) files.filter(f -> f.toString().endsWith(".java"))::iterator) {
                String src = Files.readString(p);
                assert !src.contains("import net.minecraft") && !src.contains("import com.atsuishio")
                        : p + " imports Minecraft/SBW";
                assert !NON_STRICT_TRIG.matcher(src).find() : p + " uses non-strict Math";
            }
        }
    }

    // ------------------------------------------------------------------ gear choice

    // FCP-like numbers: a Stryker (1.19 / 0.32) and a T-72 (0.71 / 0.32), scaled to blocks per tick.
    private static final double V_FWD = 0.75;
    private static final double V_BACK = 0.32;

    private static GearChoice.Input gear(double thetaDeg, double d, boolean tracked, boolean latched) {
        return gear(thetaDeg, d, V_FWD, V_BACK, tracked, 96.0, latched);
    }

    private static GearChoice.Input gear(double thetaDeg, double d, double vf, double vb, boolean tracked,
                                         double maxBlocks, boolean latched) {
        return new GearChoice.Input(thetaDeg * DEG, d, vf, vb, Double.NaN, Double.NaN, tracked, S, false,
                ManeuverPlanner.PLAN_SPEED_MIN, maxBlocks, latched, 0.0);
    }

    private static GearChoice.Gear gearOf(GearChoice.Input in) {
        return GearChoice.decide(in).gear();
    }

    // 12: ahead, too far, unknown speed and a degenerate leg are all today's behaviour.
    private static void checkGearGates() {
        assert gearOf(gear(180, 5, false, false)) == GearChoice.Gear.REVERSE : "a short leg dead astern must reverse";
        assert gearOf(gear(60, 5, false, false)) == GearChoice.Gear.FORWARD : "target ahead reversed";
        assert gearOf(gear(180, 30, V_FWD, V_BACK, false, 24, false)) == GearChoice.Gear.FORWARD : "past the block cap";
        assert gearOf(gear(180, 5, Double.NaN, V_BACK, false, 96, false)) == GearChoice.Gear.FORWARD : "NaN vFwd";
        assert gearOf(gear(180, 5, V_FWD, Double.NaN, false, 96, false)) == GearChoice.Gear.FORWARD : "NaN vBack";
        assert gearOf(gear(180, 0, false, false)) == GearChoice.Gear.FORWARD : "zero leg";
        for (double t : new double[] {95, 120, 150, 179}) {
            for (boolean tracked : new boolean[] {false, true}) {
                assert GearChoice.decide(gear(t, 12, tracked, false)).equals(GearChoice.decide(gear(-t, 12, tracked, false)))
                        : "mirror changed the gear at " + t;
            }
        }
    }

    // 13: shrinking the leg never takes a reverse away.
    private static void checkGearMonotone() {
        for (boolean tracked : new boolean[] {false, true}) {
            for (double t : new double[] {100, 135, 170, 180}) {
                boolean reversing = false;
                for (double d = 96; d > 0.5; d -= 0.5) {
                    boolean r = gearOf(gear(t, d, tracked, false)) == GearChoice.Gear.REVERSE;
                    assert !reversing || r : "reverse lost while closing in, tracked=" + tracked + " theta=" + t + " d=" + d;
                    reversing |= r;
                }
            }
        }
    }

    // 14: anything that enters also holds once latched, and the band is real somewhere.
    private static void checkGearHysteresis() {
        int band = 0;
        for (boolean tracked : new boolean[] {false, true}) {
            for (double t = 95; t <= 180; t += 5) {
                for (double d = 1; d <= 96; d += 1) {
                    boolean enter = gearOf(gear(t, d, tracked, false)) == GearChoice.Gear.REVERSE;
                    boolean hold = gearOf(gear(t, d, tracked, true)) == GearChoice.Gear.REVERSE;
                    assert !enter || hold : "a latched reverse is stricter than entering one";
                    if (hold && !enter) band++;
                }
            }
        }
        assert band > 0 : "no hysteresis band";
    }

    // 15: the wheeled hull still backs up at distances where the tracked one already turns round.
    private static void checkGearClassContrast() {
        double lastTracked = lastReverse(true);
        double lastWheeled = lastReverse(false);
        System.out.println("gear dead astern: tracked reverses to " + lastTracked + " blocks, wheeled to " + lastWheeled);
        assert lastTracked > 0.0 : "a tracked hull never reverses even a block";
        assert lastWheeled > lastTracked + 5.0 : "a costly turn does not buy a longer reverse";
        GearChoice.Result w = GearChoice.decide(gear(180, 10, false, false));
        GearChoice.Result k = GearChoice.decide(gear(180, 10, true, false));
        assert w.breakEven() > k.breakEven() : "break-even ordering";
    }

    private static double lastReverse(boolean tracked) {
        double last = 0.0;
        for (double d = 0.5; d <= 96; d += 0.5) {
            if (gearOf(gear(180, d, tracked, false)) == GearChoice.Gear.REVERSE) last = d;
        }
        return last;
    }

    // 16: the cheap three-point estimate tracks what the planner would actually plan.
    private static void checkGearWheeledEstimate() {
        double worst = 0.0;
        for (double t = 100; t <= 180; t += 10) {
            double rad = t * DEG;
            Input in = route(20.0 * StrictMath.cos(rad), 20.0 * StrictMath.sin(rad), true, false, true);
            in = new Input(in.x(), in.z(), in.fx(), in.fz(), in.ta(), in.tl(), in.phi(), in.arriveRadius(), in.rMin(),
                    in.steeringSpeed(), in.fluid(), ManeuverPlanner.PLAN_SPEED_MIN, in.tracked(),
                    in.straightThreshold(), in.finalPoint(), in.wasAligning(), in.preferLeft());
            List<Maneuver> ranked = ManeuverPlanner.ranked(in);
            if (ranked.isEmpty()) continue;
            double planned = ranked.get(0).ticks();
            double est = GearChoice.wheeledTurnTicks(gear(t, 20, false, false), rad);
            double ratio = est / planned;
            System.out.println("gear wheeled estimate theta=" + t + " est=" + est + " planned=" + planned + " ratio=" + ratio);
            worst = Math.max(worst, Math.abs(StrictMath.log(ratio)));
        }
        assert worst <= StrictMath.log(1.3) : "three-point estimate off the planner by more than 30%";
    }

    // 18: keeping the bow on a retreat's threat only ever lengthens the reverse.
    private static void checkGearFrontBias() {
        for (boolean tracked : new boolean[] {false, true}) {
            double plain = 0.0;
            double biased = 0.0;
            for (double d = 0.5; d <= 96; d += 0.5) {
                GearChoice.Input in = gear(180, d, tracked, false);
                GearChoice.Input b = new GearChoice.Input(in.theta(), in.d(), in.vFwd(), in.vBack(), in.aFwd(), in.aBack(),
                        in.tracked(), in.steeringSpeed(), in.fluid(), in.planSpeed(), in.maxBlocks(), false, 0.3);
                if (gearOf(in) == GearChoice.Gear.REVERSE) plain = d;
                if (gearOf(b) == GearChoice.Gear.REVERSE) biased = d;
                assert gearOf(in) != GearChoice.Gear.REVERSE || gearOf(b) == GearChoice.Gear.REVERSE : "bias took a reverse away";
            }
            System.out.println("gear front bias tracked=" + tracked + ": reverses to " + plain + " -> " + biased);
            assert biased > plain : "front bias did nothing";
        }
    }

    // 17: the tracked pivot table matches the SBW recurrence and is monotone.
    private static void checkGearPivotModel() {
        double half = GearChoice.pivotTicks(S, StrictMath.PI);
        System.out.println("gear pivot 180 at s=" + S + ": " + half + " ticks");
        assert half > 30.0 && half < 120.0 : "pivot model out of band: " + half;
        double prev = 0.0;
        for (double t = 5; t <= 360; t += 5) {
            double ticks = GearChoice.pivotTicks(S, t * DEG);
            assert ticks > prev : "pivot ticks not monotone at " + t;
            prev = ticks;
        }
        assert Double.isNaN(GearChoice.pivotTicks(Double.NaN, 1.0)) && GearChoice.pivotTicks(S, 0.0) == 0.0;
    }
}
