package com.neoalive.tacz_sewv.wing;

import java.util.List;
import java.util.UUID;

import net.minecraft.core.BlockPos;

import com.neoalive.tacz_sewv.airport.RunwaySlots;
import com.neoalive.tacz_sewv.wing.ground.DepartureCheck;
import com.neoalive.tacz_sewv.wing.ground.Runway;
import com.neoalive.tacz_sewv.wing.ground.RunwayProgress;
import com.neoalive.tacz_sewv.wing.ground.StandReservations;
import com.neoalive.tacz_sewv.wing.ground.TaxiRoute;
import com.neoalive.tacz_sewv.wing.ground.TouchdownPlanner;
import com.neoalive.tacz_sewv.wing.ground.TowerQueue;
import com.neoalive.tacz_sewv.wing.physics.WingAirframe;

/** R1-R6: strip layout, taxi routes, touchdown aim, departure, tower. Headless. */
public final class RunwayOpsSelfCheck {

    private static final double G = WingSim.G, RHO = WingSim.RHO;

    private RunwayOpsSelfCheck() {}

    public static void main(String[] args) {
        apron();
        for (WingAirframe af : WingSim.table().classes().values()) {
            taxi(af);
            touchdown(af);
            departure(af);
        }
        WingAirframe jet = WingSim.table().classes().get("attack_jet");
        Runway lane = strip(66, 17);
        assert DepartureCheck.lineup(lane, jet, G, RHO, 4) == 4;
        double start = DepartureCheck.lineup(lane, jet, G, RHO, 14);
        assert start == 9 : start;
        assert DepartureCheck.check(lane, jet, G, RHO, start, List.of()) == DepartureCheck.Verdict.GO;
        Runway shortLane = strip(50, 15);
        double earliest = DepartureCheck.lineup(shortLane, jet, G, RHO, 14);
        assert DepartureCheck.check(shortLane, jet, G, RHO, earliest, List.of()) == DepartureCheck.Verdict.SHORT;
        tower();
        System.out.println("runway ops self-check: OK (R1-R6)");
    }

    static Runway strip(int length, int width) {
        return RunwaySlots.of(BlockPos.ZERO, 0.0F, length, width, 0.08, 0.02, 0.0).toRunway();
    }

    /** R1: a wide strip parks beside its lane, a narrow one on it. */
    private static void apron() {
        Runway wide = strip(200, 24);
        assert wide.apron() && Math.abs(wide.laneAcross() - 6.0) < 1.0E-9 : "R1: 24 wide should have an apron";
        assert !wide.slots().isEmpty() : "R1: no slots";
        for (double[] s : wide.slots()) {
            assert Math.abs(s[1] + 6.0) <= 0.75 : "R1: apron slot off the apron: " + s[1];
            assert s[0] >= 0.0 && s[0] <= wide.usable() : "R1: slot outside the parking stretch: " + s[0];
        }
        Runway narrow = strip(200, 15);
        assert !narrow.apron() && narrow.laneAcross() == 0.0 : "R1: 15 wide is a single lane";
        for (double[] s : narrow.slots()) assert Math.abs(s[1]) <= 0.75 : "R1: lane slot off the centre line";
        double hx = wide.x(10.0, 3.0), hz = wide.z(10.0, 3.0);
        assert Math.abs(wide.along(hx, hz) - 10.0) < 1.0E-9 && Math.abs(wide.across(hx, hz) - 3.0) < 1.0E-9 : "R1: frame";
    }

    /**
     * R2/R3: arrivals taxi to a stand ahead of where the rollout stopped, and after turning round in
     * the clear takeoff run to one behind; a single-lane strip turns its arrival round on the stand.
     * Every route stays inside the strip and out of the other stands.
     */
    private static void taxi(WingAirframe af) {
        double half = 0.5 * Math.min(af.span, 9.0);
        Runway rw = strip(240, 24);
        int own = 2;
        double[] stand = rw.slots().get(own);
        double sx = rw.x(stand[0], stand[1]), sz = rw.z(stand[0], stand[1]);
        double lane = rw.laneAcross(), h = rw.heading();
        TaxiRoute ahead = TaxiRoute.build(rw, af, G, half, rw.standsBut(own), rw.x(20.0, lane), rw.z(20.0, lane), h,
                sx, sz, rw.parkHeading());
        clear(rw, af, ahead, half, own, "R2 ahead");
        double end = rw.length() - 3.0 * TaxiRoute.noseRadius(af);
        TaxiRoute behind = TaxiRoute.build(rw, af, G, half, rw.standsBut(own), rw.x(end, lane), rw.z(end, lane), h,
                sx, sz, rw.parkHeading());
        clear(rw, af, behind, half, own, "R3 behind");
        assert Math.abs(behind.x[behind.size() - 1] - sx) < 1.0E-6 && behind.speed[behind.size() - 1] == 0.0
                : "R3: does not stop on the stand";

        Runway narrow = strip(240, 15);
        double[] spot = narrow.slots().get(1);
        double nx = narrow.x(spot[0], 0.0), nz = narrow.z(spot[0], 0.0);
        double nEnd = narrow.length() - 3.0 * TaxiRoute.noseRadius(af);
        TaxiRoute single = TaxiRoute.build(narrow, af, G, half, List.of(), narrow.x(nEnd, 0.0), narrow.z(nEnd, 0.0),
                h, nx, nz, narrow.parkHeading());
        assert single != null && single.size() > 2 : "R3: " + af.name + " no single-lane route";
        System.out.printf("R2/R3 %s ahead %d pts tight=%b, behind %d pts tight=%b, single lane tight=%b, nose R %.1f pivot R %.1f%n",
                af.name, ahead.size(), ahead.tight, behind.size(), behind.tight, single.tight,
                TaxiRoute.noseRadius(af), TaxiRoute.pivotRadius(af));
    }

    private static void clear(Runway rw, WingAirframe af, TaxiRoute r, double half, int own, String tag) {
        assert r != null && r.size() > 2 : tag + ": " + af.name + " no route";
        assert !r.tight : tag + ": " + af.name + " found no radius that fits";
        List<double[]> others = rw.standsBut(own);
        for (int i = 0; i < r.size(); i++) {
            double a = rw.along(r.x[i], r.z[i]), c = rw.across(r.x[i], r.z[i]);
            assert rw.inside(a, c, Math.min(half, 0.5 * rw.width() - 0.5) - 1.0E-6)
                    : tag + ": " + af.name + " leaves the strip at " + a + "," + c;
            for (double[] b : others) {
                assert !(a > b[0] - half && a < b[1] + half && c > b[2] - half && c < b[3] + half)
                        : tag + ": " + af.name + " runs through a stand at " + a + "," + c;
            }
            assert r.speed[i] >= 0.0 && r.speed[i] <= af.taxiSpeed + 1.0E-9 : tag + ": bad speed " + r.speed[i];
        }
    }

    /** R4: a clear lane aims early; a parked hull on a single lane pushes the aim past it or refuses. */
    private static void touchdown(WingAirframe af) {
        Runway wide = strip(240, 24);
        TouchdownPlanner.Aim clear = TouchdownPlanner.plan(wide, af, G, RHO, List.of(), 0.0);
        assert clear != null : "R4: " + af.name + " cannot land on a clear 240 strip";
        assert clear.stopBy() <= wide.length() : "R4: stop past the end";
        Runway lane = strip(400, 15);
        TouchdownPlanner.Aim past = TouchdownPlanner.plan(lane, af, G, RHO, List.of(new double[] {40.0, 5.0}), 0.0);
        if (past != null) {
            double h = (past.along() - 40.0) * StrictMath.tan(af.glideslope);
            assert h >= 5.0 + TouchdownPlanner.CLEARANCE - 1.0E-9 : "R4: " + af.name + " clears a parked hull by " + (h - 5.0);
        }
        Runway shortLane = strip(160, 15);
        assert TouchdownPlanner.plan(shortLane, af, G, RHO, List.of(new double[] {40.0, 5.0}), 0.0) == null
                : "R4: " + af.name + " accepted a landing over a parked hull it cannot stop after";
        System.out.printf("R4 %s aim %.0f touchdown %.0f stop by %.0f; over a parked hull %s%n", af.name, clear.along(),
                clear.touchdown(), clear.stopBy(), past == null ? "refused" : String.format("aim %.0f", past.along()));
    }

    /** R5: a long flat strip goes, a short one and a ridge past the end do not. */
    private static void departure(WingAirframe af) {
        Runway rw = strip(240, 24);
        assert DepartureCheck.check(rw, af, G, RHO, 5.0, List.of(new double[] {50.0, 2.0})) == DepartureCheck.Verdict.GO
                : "R5: " + af.name + " refused a flat 240 strip";
        assert DepartureCheck.check(rw, af, G, RHO, 225.0, List.of()) == DepartureCheck.Verdict.SHORT
                : "R5: " + af.name + " would roll from 15 blocks before the end";
        assert DepartureCheck.check(rw, af, G, RHO, 5.0, List.of(new double[] {5.0, 200.0})) == DepartureCheck.Verdict.TERRAIN
                : "R5: " + af.name + " would climb into a cliff";
    }

    private static void tower() {
        TowerQueue q = new TowerQueue();
        long g = TowerQueue.GATHER;
        // Same-tick orders: nobody wins on tick order; the nose end goes first.
        assert !q.request(1, 10, 0) && !q.request(2, 70, 0) && !q.request(3, 40, 0) : "R6: granted before gathering";
        assert !q.request(1, 10, g) : "R6: rear plane first";
        assert q.request(2, 70, g) : "R6: nose end not first";
        assert q.position(3) == 1 && q.position(1) == 2;
        q.release(2, g + 1, 40);
        assert !q.request(3, 40, g + 40);
        assert !q.request(1, 10, g + 41) && q.request(3, 40, g + 41) : "R6: middle plane not second";
        q.release(3, g + 42, 0);
        assert q.request(1, 10, g + 43) : "R6: last plane never granted";
        assert !RunwayProgress.clear(19, 20, true, 10);
        assert !RunwayProgress.clear(20, 1, true, 10);
        assert RunwayProgress.clear(20, 12, false, 10);
        assert RunwayProgress.clear(20, 5, true, 10);
        assert !RunwayProgress.recoverLanding(0, 0, false);
        assert !RunwayProgress.recoverLanding(1199, 1, false);
        assert RunwayProgress.recoverLanding(1200, 1, false);
        assert RunwayProgress.recoverLanding(800, 2, false);
        assert !RunwayProgress.recoverLanding(1200, 2, true);
        assert RunwayProgress.recoverLanding(1400, 2, true);
        RunwayProgress p = new RunwayProgress();
        assert p.update("taxi", 0, 30, 0.3) == RunwayProgress.Action.MOVE;
        assert p.update("taxi", 60, 31, 0.3) == RunwayProgress.Action.ACCELERATE;
        assert p.update("taxi", 100, 30, 0.3) == RunwayProgress.Action.RECOVER;
        assert p.update("tow", 600, 5, 0.3) == RunwayProgress.Action.MOVE : "R6: a new leg shares the old clock";
        assert p.update("tow", 700, 5, 0.3) == RunwayProgress.Action.RECOVER : "R6: a stalled leg never recovers";
        p.reset();
        for (long t = 0; t <= 700; t += 20) {
            assert p.update("long", t, 300 - 0.3 * t, 0.3) != RunwayProgress.Action.RECOVER : "R6: a long taxi recovered at " + t;
        }
        StandReservations book = new StandReservations();
        UUID a = new UUID(0, 1), b = new UUID(0, 2);
        assert book.reserve(a, 42, 0, 0);
        assert !book.reserve(b, 42, 0, 1);
        assert book.reserve(b, 42, 1, 1);
        assert book.held(a, 42) == 0 && book.held(b, 42) == 1;
        assert book.available(null, 43, 0);
        book.expire(101);
        assert book.available(null, 42, 0) && !book.available(null, 42, 1);
        book.release(b);
        assert book.available(null, 42, 1);
        assert book.reserve(a, 42, 0, 102);
        assert book.reserve(b, 43, 0, 102);
        assert !book.reserve(a, 43, 0, 103);
        assert book.held(a, 42) == 0;
        assert book.reserve(a, 43, 1, 103);
        assert book.available(null, 42, 0) && book.held(a, 43) == 1;
    }
}
