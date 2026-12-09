package com.neoalive.tacz_sewv.wing.guidance;

import org.joml.Vector3d;

import com.neoalive.tacz_sewv.wing.physics.WingState;

/**
 * Station-keeping assist for a wingman, the formation's counterpart of the gun's shot steer: the
 * guidance brings it near its slot, and inside a few spacings each tick moves it part of the way
 * there and blends its velocity toward the leader's. A leader whose height follows the terrain and
 * whose circle re-centres on a moving ally keeps the slot moving faster than the airframe can
 * follow cleanly, which left live wingmen tens of metres out. Never over terrain: a slot too close
 * to the ground or the rooftops around is left to the guidance and its guards.
 */
public final class FormationAssist {

    /** Reach in slot spacings, share of the error taken per tick, its cap in blocks, velocity blend. */
    static final double REACH = 4.0, GAIN = 0.1, MAX_STEP = 0.75, V_BLEND = 0.05, CLEARANCE = 15.0;

    private FormationAssist() {}

    /** @return the distance moved this tick */
    public static double apply(WingState s, WingSituation sit) {
        if (!sit.formation) return 0.0;
        double floor = Math.max(sit.localTop, sit.groundBelow);
        if (sit.slotY - floor < CLEARANCE) return 0.0;
        Vector3d e = new Vector3d(sit.slotX - s.p.x, sit.slotY - s.p.y, sit.slotZ - s.p.z);
        double d = e.length();
        if (d < 1.0E-6 || d > REACH * sit.slotSpacing) return 0.0;
        double step = Math.min(GAIN * d, MAX_STEP);
        s.p.add(e.mul(step / d));
        s.v.x += (sit.leadVx - s.v.x) * V_BLEND;
        s.v.y += (sit.leadVy - s.v.y) * V_BLEND;
        s.v.z += (sit.leadVz - s.v.z) * V_BLEND;
        return step;
    }
}
