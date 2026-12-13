package com.neoalive.tacz_sewv.wing.guidance;

/**
 * The world as guidance sees it for one tick: a plain snapshot the plane drive goal fills at 20 Hz
 * from the world (destinations, the leash, the cruise height the terrain allows, ground heights
 * ahead). Procedures and the selector read only this and the hull state, never the world, which
 * is what lets the headless checks fly them. The counterpart of the helicopter {@code Situation}.
 */
public final class WingSituation {

    /** A strip operation the goal is running; NONE flies the normal rows. */
    public enum GroundOp { NONE, PARK, TAXI, HOLD_SHORT, PUSHBACK, LINEUP, DEPART, LAND, HOLDING }

    public GroundOp groundOp = GroundOp.NONE;
    /** The strip it runs on, or null (a field, or none). */
    public com.neoalive.tacz_sewv.wing.ground.Runway runway;
    /** The route a TAXI follows, built by the goal. */
    public com.neoalive.tacz_sewv.wing.ground.TaxiRoute taxiRoute;
    /** Where a takeoff roll starts and the way it runs (atan2(x, z)); NaN = from where it stands. */
    public double lineupX = Double.NaN, lineupZ = Double.NaN, lineupHeading = Double.NaN;
    /** The stand a parked aircraft settles on; NaN = none. */
    public double standX = Double.NaN, standZ = Double.NaN, standHeading = Double.NaN;
    /** An arrival's aim point and the point it must have stopped by, along the strip; NaN = none. */
    public double landAim = Double.NaN, stopBy = Double.NaN;
    /** The tower lets this aircraft onto the lane (an arrival past the fix, a departure). */
    public boolean towerCleared = true;
    /** The strip is shorter than a normal rollout: the rollout's braking assist stops it by {@code stopBy}. */
    public boolean shortField;
    /** No engine: an arrival is flown dead stick. */
    public boolean engineOut;
    /** Something stands on the lane ahead of an arrival: a go-around. */
    public boolean laneBlocked;
    /** Weight on wheels at the snapshot. */
    public boolean wheels;
    public double taxiStep;
    public boolean acceleratedTaxi;
    public boolean assistedRunway;
    public double finalDistance;
    /** Height over the ground below at the snapshot, m. */
    public double agl = Double.POSITIVE_INFINITY;

    /** Strip left ahead of (x, z) along (dx, dz); infinite with no strip. */
    public double runwayRemaining(double x, double z, double dx, double dz) {
        if (runway == null) return Double.POSITIVE_INFINITY;
        double toward = dx * runway.dirX() + dz * runway.dirZ();
        double a = runway.along(x, z);
        return toward >= 0.0 ? runway.length() - a : a;
    }

    /** Mirrors {@code PlaneLeash.State}, without the dependency. */
    public enum Leash { FREE, RECALL, RETURN }

    /** Sim time the snapshot was taken (game time / 20). */
    public double time;
    /** The procedure running when the snapshot was taken (for the selector's hysteresis). */
    public WingProcedureId active;
    /** A player order owns the flight path (PMC movement / hold orders). */
    public boolean underOrders;
    /** RU/US: nobody to answer to, so an aircraft with no destination patrols instead of holding. */
    public boolean autonomous;
    public int pilotId;
    /** Orbit direction (entity-id parity, so two aircraft on one anchor turn opposite ways). */
    public boolean clockwise;
    /**
     * Random per sortie, rolled by the goal at the start and again at every break: approach axis,
     * break manoeuvre, jinks, orbit size and patrol legs are all drawn from it, so no two passes
     * fly the same geometry. Procedures latch their draws at begin.
     */
    public long sortie;

    public boolean hasDestination;
    public double destX, destY, destZ, destDistance;
    public boolean moveOrder;
    public boolean newMove;

    /** A MOVE can visit the edge of the usable area even when a full orbit there would not fit. */
    public void planMove(double x, double z, boolean changed) {
        moveOrder = true;
        newMove = changed;
        double[] point = WingProcedures.fenced(this, destX, destZ, 0.0, new double[2]);
        destX = point[0];
        destZ = point[1];
        destDistance = StrictMath.hypot(destX - x, destZ - z);
    }

    public boolean hasAnchor;
    public double anchorX, anchorY, anchorZ, anchorDistance;
    public Leash leash = Leash.FREE;
    /** Orbit centre when there is no destination: the anchor, else where the hold was entered. */
    public double holdX, holdZ;
    /**
     * The range fence: every point a procedure plans to fly to stays within {@code fenceR} of the
     * nearest player. Already shrunk by the goal so a turn-back started on it stays inside the hard
     * limit; zero means the airframe's turn does not fit and it only circles the player.
     */
    public boolean hasFence;
    public double fenceX, fenceZ, fenceR;

    /** Altitude to fly at (terrain-relative, already capped by the ceiling); NaN = hold current. */
    public double cruiseY = Double.NaN;
    public double ceilingY = Double.POSITIVE_INFINITY;
    /**
     * Ground heights ahead along the current track: sample {@code i} is {@code (i + 1) * floorStep}
     * metres out. Unloaded columns are {@code -infinity} (no sample).
     */
    public double[] floor = new double[0];
    public double floorStep = 16.0;
    /** Sample count the drive goal takes (and the self-checks mirror): 24 at 0.75 s of flight. */
    public static final int FLOOR_SAMPLES = 24;
    public static final double FLOOR_SECONDS_PER_SAMPLE = 0.75;
    /** Orbit radius the airframe flies comfortably at cruise (set by the runtime from its airframe). */
    public double orbitRadius = 80.0;

    public double healthFrac = 1.0;

    /** A wingman in an idle flight: hold the slot, laid off the leader at its velocity. */
    public boolean formation;
    public double slotX, slotY, slotZ, leadX, leadZ, leadVx, leadVy, leadVz, leadAx, leadAz, slotSpacing = 20.0;
    /** Idle speed cap (a flight leader slows so its wingmen have speed in hand); NaN = none. */
    public double speedCap = Double.NaN;
    /** Leading a flight of two or more: plain reversals only, so the wingmen can hold slot. */
    public boolean flightLead;
    /** Smallest orbit a flight leader may fly, so its wingmen's circles stay flyable; NaN = none. */
    public double orbitMin = Double.NaN;
    /** Ground height under the hull (unloaded: -infinity). */
    public double groundBelow = Double.NEGATIVE_INFINITY;
    /** Highest rooftop within about 1.5 turn radii, any direction (-infinity: not sampled). */
    public double localTop = Double.NEGATIVE_INFINITY;

    // --- Combat (filled only while there is a target or a radio grid mark) ------------------------

    /** A live target, or a radio grid mark ({@link #isMark}), to work. */
    public boolean targetValid;
    public boolean isMark;
    public double targetX, targetY, targetZ, targetVx, targetVy, targetVz, targetDistance;
    /** The selected store is dropped from level flight (a bomb) rather than aimed by the nose. */
    public boolean levelDelivery;
    /** The bomb stick for this run has all gone. */
    public boolean stickComplete;
    /** Nose already within the run alignment of the bearing to the target. */
    public boolean established;
    /** A run from here clears the terrain all the way in (the goal's dive-safety probe). */
    public boolean runSafe = true;
    /** How far out the run begins (engage bubble, or the bomb release range plus margin). */
    public double engageRange = 192.0;
    /** Altitude the run is flown at (briefed by the goal from the delivery geometry). */
    public double runY = Double.NaN;
    /** Longest run before breaking off, m. */
    public double runLength = 200.0;
    /** Deepest dive the selected store is delivered at, rad. */
    public double maxDive = StrictMath.toRadians(55.0);
    /**
     * World direction the hull NOSE must point so the weapon's own line passes through the aim
     * point (lead included): the goal measures the gun line against the nose and folds the offset
     * in, so the pure controller can track it without knowing anything about the gun.
     */
    public boolean hasAimDir;
    public double aimDirX, aimDirY, aimDirZ;
    /** Ground point the bomb track has to pass over (led): what a level run steers along. */
    public double bombAimX, bombAimZ;
    /** Run-exit thresholds from the goal's tuning: clearance floor, sink lead (s), overfly margin, break height. */
    public double minAttackClearance = 24.0, pullupLead = 0.7, overflyMargin = 16.0, entryAgl = 80.0;
}
