package com.neoalive.tacz_sewv.wing.ground;

import java.util.List;

import com.neoalive.tacz_sewv.wing.physics.WingAirframe;
import com.neoalive.tacz_sewv.wing.physics.WingGear;

/**
 * Where on the lane an arrival aims. The glidepath ends at the aim point; the wheels meet the strip
 * a little past it (the flare floats) and the rollout has to stop before the far end. On a strip with
 * an apron the lane is clear and the aim sits a short way in from the threshold, as on any real
 * runway; on a single-lane strip the parked aircraft stand on the lane, so the path is pushed past
 * them with clearance over their tops.
 */
public final class TouchdownPlanner {

    /** Clearance over anything the glidepath passes, m. */
    public static final double CLEARANCE = 3.0;
    /** Margin on the rollout estimate. */
    public static final double STOP_MARGIN = 1.3;
    /** Default aim, as a fraction of the strip, when nothing pushes it further. */
    static final double AIM_FRACTION = 0.12;
    /** The flare's float past the aim, as multiples of flare height over the path's tangent. */
    static final double FLOAT = 0.6;

    /** Short field: the aim from the threshold, the stop short of the end, and the least rollout it accepts, m. */
    static final double SHORT_AIM = 4.0, SHORT_END = 5.0, SHORT_MIN_ROLL = 10.0;

    /**
     * An aim point (along the lane), where the wheels should meet it and where it has stopped by.
     * {@code shortField}: the strip is shorter than a normal rollout, so the rollout's braking assist
     * makes up the difference (a carrier-style stop on a strip built short).
     */
    public record Aim(double along, double touchdown, double stopBy, boolean shortField) {
        public Aim(double along, double touchdown, double stopBy) {
            this(along, touchdown, stopBy, false);
        }
    }

    private TouchdownPlanner() {}

    /**
     * @param obstacles each {along, height above the strip} of something standing on the lane
     * @param reverse   the reverse thrust lever the rollout will use, [0, 1]
     * @return the aim, or null when no aim point leaves room to stop
     */
    public static Aim plan(Runway rw, WingAirframe af, double g, double rho, List<double[]> obstacles,
                           double reverse) {
        return plan(rw, af, g, rho, obstacles, reverse, true);
    }

    /** As above; {@code turnRoom} false for a field, where nobody turns round to taxi off. */
    public static Aim plan(Runway rw, WingAirframe af, double g, double rho, List<double[]> obstacles,
                           double reverse, boolean turnRoom) {
        double tan = StrictMath.tan(af.glideslope);
        double over = 0.0;
        for (double[] o : obstacles) {
            if (o[0] < 0.0 || o[0] > rw.length()) continue;
            over = Math.max(over, o[0] + (o[1] + CLEARANCE) / tan);
        }
        double floatBy = FLOAT * af.flareHeight / tan;
        double stop = STOP_MARGIN * WingGear.stopDistance(af, g, rho, af.approachSpeed, 1.0, reverse);
        // Room past the stop to turn round toward a stand behind it.
        double turn = turnRoom ? 2.0 * TaxiRoute.noseRadius(af) : 0.0;
        double aim = Math.max(AIM_FRACTION * rw.length(), over);
        double touchdown = aim + floatBy;
        if (touchdown + stop + turn <= rw.length() && clear(obstacles, touchdown, touchdown + stop)) {
            return new Aim(aim, touchdown, touchdown + stop);
        }
        // Short field: in at the threshold, stopped short of the end by the rollout's braking assist.
        aim = Math.max(SHORT_AIM, over);
        touchdown = aim + floatBy;
        double stopBy = rw.length() - SHORT_END;
        if (stopBy - touchdown < SHORT_MIN_ROLL || !clear(obstacles, touchdown, stopBy)) return null;
        return new Aim(aim, touchdown, stopBy, true);
    }

    private static boolean clear(List<double[]> obstacles, double from, double to) {
        for (double[] o : obstacles) {
            if (o[0] > from && o[0] < to) return false;
        }
        return true;
    }
}
