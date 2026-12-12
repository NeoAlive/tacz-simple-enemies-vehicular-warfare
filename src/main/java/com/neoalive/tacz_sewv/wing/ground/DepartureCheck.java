package com.neoalive.tacz_sewv.wing.ground;

import java.util.List;

import com.neoalive.tacz_sewv.wing.physics.AeroModel;
import com.neoalive.tacz_sewv.wing.physics.Propulsion;
import com.neoalive.tacz_sewv.wing.physics.WingAirframe;
import com.neoalive.tacz_sewv.wing.physics.WingGear;

/**
 * Go or no-go for a takeoff: the roll from the lineup point fits the strip with margin, and the
 * climb from liftoff clears the ground past the far end. Pure; the world side samples the terrain.
 */
public final class DepartureCheck {

    /** Margin on the ground roll. */
    public static final double ROLL_MARGIN = 1.3;
    /** Clearance over the departure terrain, m. */
    public static final double CLEARANCE = 6.0;
    /** Fraction of the still-air climb gradient the check counts on. */
    static final double CLIMB_DERATE = 0.7;

    public enum Verdict { GO, SHORT, TERRAIN }

    private DepartureCheck() {}

    /** Back up only as far as the roll requires on a single lane. The normal check still vets the result. */
    public static double lineup(Runway rw, WingAirframe af, double g, double rho, double along) {
        if (rw.apron()) return along;
        double latest = rw.length() - ROLL_MARGIN * WingGear.liftoffRoll(af, g, rho);
        return along <= latest ? along : Math.max(0.0, Math.floor(latest));
    }

    /** Still-air climb gradient (rise over run) at 1.3 Vs, flaps up, gear down. */
    public static double climbGradient(WingAirframe af, double g, double rho) {
        double vs = AeroModel.stallSpeed(af, g, rho, 0.0);
        double v = 1.3 * vs;
        double q = 0.5 * rho * v * v * af.area;
        double cl = af.mass * g / q;
        double cd = af.cd0 + af.inducedK * cl * cl + af.gearCd;
        double excess = Propulsion.maxThrust(af, v) - q * cd;
        return Math.max(0.0, excess / (af.mass * g));
    }

    /**
     * @param lineup  where the roll starts, along the strip
     * @param terrain each {distance past the far end, height above the strip}
     */
    public static Verdict check(Runway rw, WingAirframe af, double g, double rho, double lineup,
                                List<double[]> terrain) {
        double roll = WingGear.liftoffRoll(af, g, rho);
        double room = rw.length() - lineup;
        if (!(ROLL_MARGIN * roll <= room)) return Verdict.SHORT;
        double liftoff = lineup + roll;
        double grad = CLIMB_DERATE * climbGradient(af, g, rho);
        for (double[] t : terrain) {
            double run = rw.length() - liftoff + t[0];
            if (t[1] + CLEARANCE > run * grad) return Verdict.TERRAIN;
        }
        return Verdict.GO;
    }
}
