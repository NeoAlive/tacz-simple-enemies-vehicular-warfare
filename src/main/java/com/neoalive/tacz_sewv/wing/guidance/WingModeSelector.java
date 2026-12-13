package com.neoalive.tacz_sewv.wing.guidance;

import com.neoalive.tacz_sewv.heli.guidance.ModeSelector.Precedence;

/**
 * Situation to procedure, fixed wing. A pure function of the snapshot's summary fields; first
 * match wins:
 *
 * <pre>
 *  1  leash RETURN (incl. the hard range limit)         -> RTB          ORDERED
 *  f  wingman of a flight (through attacks too)          -> FORMATION    FREENAV
 *  c  a target or grid mark, not under orders:                          ATTACK
 *       recalled: finish a run in progress (BREAK keeps it), else       -> RTB ORDERED
 *       an attack run is active (it runs to completion; then break)     -> BREAK
 *       out of the engage bubble, not lined up, or the run is unsafe    -> INGRESS
 *       otherwise: bomb on a mark is ATTACK_MARK, bomb on a target is ATTACK_LEVEL, else ATTACK_DIVE
 *  2  a destination, far                                -> TRANSIT      ORDERED if under orders, else FREENAV
 *  3  a destination, near                               -> ORBIT        (about it)
 *  4                                                    -> ORBIT        (about the hold centre; RU/US
 *                                                          used to PATROL here)
 * </pre>
 * Precedence classes are the helicopter's, so the two stacks rank orders the same way. "Far" has
 * hysteresis on the active procedure: a transit runs until it is within {@link #ARRIVE} orbit radii,
 * but an orbit only gives way to a transit past {@link #DEPART} radii, so an aircraft circling a
 * point that drifts a little keeps circling it rather than flicking to a straight leg.
 *
 * <p>The attack procedures and BREAK are sticky in the stack, so "choose BREAK while a run is
 * active" means "break once the run completes", and choosing the next combat row while BREAK is
 * active means "go again once the break completes": completion lives in the procedures, where the
 * geometry is. Landing procedures join this table in a later phase.
 */
public final class WingModeSelector {

    public static final double ARRIVE = 1.2, DEPART = 2.5;

    public record Choice(WingProcedureId id, Precedence precedence) {}

    private WingModeSelector() {}

    /** The strip rows: the goal names the operation, the hull's state picks the phase. */
    private static Choice ground(WingSituation s) {
        WingProcedureId id = switch (s.groundOp) {
            case NONE -> null;
            case PARK -> WingProcedureId.PARKED;
            case TAXI -> WingProcedureId.TAXI;
            case HOLD_SHORT -> WingProcedureId.HOLD_SHORT;
            case PUSHBACK -> WingProcedureId.PUSHBACK;
            case LINEUP -> WingProcedureId.LINEUP;
            case HOLDING -> WingProcedureId.ORBIT;
            // The mains carry it: the rollout. A bounce off the strip stays a rollout below 3 m.
            case LAND -> s.wheels || (s.active == WingProcedureId.ROLLOUT && s.agl < 3.0)
                    ? WingProcedureId.ROLLOUT : s.engineOut ? WingProcedureId.EMERGENCY_GLIDE : WingProcedureId.LAND_PATTERN;
            case DEPART -> s.active == WingProcedureId.CLIMBOUT || (!s.wheels && s.agl >= GroundProcedures.ROLL_DONE_AGL)
                    ? WingProcedureId.CLIMBOUT : WingProcedureId.TAKEOFF_ROLL;
        };
        return id == null ? null : new Choice(id, Precedence.ORDER_FORCED);
    }

    public static boolean isRun(WingProcedureId id) {
        return id == WingProcedureId.ATTACK_DIVE || id == WingProcedureId.ATTACK_LEVEL || id == WingProcedureId.ATTACK_MARK;
    }

    public static Choice select(WingSituation s) {
        Choice ground = ground(s);
        if (ground != null) return ground;
        Precedence nav = s.underOrders ? Precedence.ORDERED : Precedence.FREENAV;
        if (s.leash == WingSituation.Leash.RETURN && s.hasAnchor) return new Choice(WingProcedureId.RTB, Precedence.ORDERED);
        // A wingman flies its slot through the whole attack: the leader runs it for the flight.
        if (s.formation) return new Choice(WingProcedureId.FORMATION, Precedence.FREENAV);
        if (s.targetValid && !s.underOrders) {
            boolean inRun = isRun(s.active);
            if (s.leash == WingSituation.Leash.RECALL && s.hasAnchor) {
                return inRun ? new Choice(WingProcedureId.BREAK, Precedence.ATTACK)
                        : new Choice(WingProcedureId.RTB, Precedence.ORDERED);
            }
            if (inRun) return new Choice(WingProcedureId.BREAK, Precedence.ATTACK);
            if (s.targetDistance > s.engageRange || !s.established || !s.runSafe) {
                return new Choice(WingProcedureId.INGRESS, Precedence.ATTACK);
            }
            WingProcedureId run = s.isMark && s.levelDelivery ? WingProcedureId.ATTACK_MARK
                    : s.levelDelivery ? WingProcedureId.ATTACK_LEVEL : WingProcedureId.ATTACK_DIVE;
            return new Choice(run, Precedence.ATTACK);
        }
        if (s.hasDestination) {
            // A flight orbits wider than the airframe would: measured against its own circle, a leader
            // on it read as departed and flew transit legs.
            double orbitR = Double.isNaN(s.orbitMin) ? s.orbitRadius : Math.max(s.orbitRadius, s.orbitMin);
            // Only a settled orbit gets departure hysteresis on MOVE. A fresh click or a
            // return from another procedure needs to fly the leg first.
            boolean approaching = s.moveOrder ? s.newMove || s.active != WingProcedureId.ORBIT
                    : s.active == WingProcedureId.TRANSIT;
            double threshold = approaching ? arrivalRadius(s, orbitR) : DEPART * orbitR;
            return new Choice(s.destDistance > threshold ? WingProcedureId.TRANSIT : WingProcedureId.ORBIT, nav);
        }
        return new Choice(WingProcedureId.ORBIT, nav);
    }

    static double arrivalRadius(WingSituation s, double orbitRadius) {
        return (s.moveOrder ? 0.6 : ARRIVE) * orbitRadius;
    }
}
