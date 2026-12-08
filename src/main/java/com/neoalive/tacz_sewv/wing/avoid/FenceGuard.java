package com.neoalive.tacz_sewv.wing.avoid;

import org.joml.Vector3d;

import com.neoalive.tacz_sewv.wing.guidance.WingProcedures;
import com.neoalive.tacz_sewv.wing.guidance.WingReference;
import com.neoalive.tacz_sewv.wing.guidance.WingSituation;
import com.neoalive.tacz_sewv.wing.physics.WingAirframe;
import com.neoalive.tacz_sewv.wing.physics.WingState;

/**
 * The range fence as a reference override, like the terrain guard: past the fence and still moving
 * outward, fly the tightest level turn the wing can hold toward the player's side (L1 line
 * tracking caps lateral acceleration near 0.84 V, which turned a fast jet wide), then straight in,
 * until back inside the fence; then the procedure's own reference passes through again. The procedure underneath keeps its state, which a
 * pre-empting return-to-base would throw away (an ingress re-planned from scratch on every turn-back
 * near the fence never gets to run). The fence is already shrunk by the turn the hull needs, so the
 * turn this starts stays inside the hard limit. Pure.
 */
public final class FenceGuard {

    private boolean active;

    public boolean active() {
        return active;
    }

    public WingReference apply(WingReference r, WingState s, WingSituation sit, WingAirframe af, double g) {
        if (r == null || sit == null || !sit.hasFence) {
            active = false;
            return r;
        }
        if (sit.fenceR <= 0.0) {
            // The turn alone does not fit inside the limit: any pass through the player would carry
            // the turn-back out past it. Circle the player at the airframe's own orbit instead.
            active = true;
            return WingProcedures.circleAbout(r.t(), s, sit.fenceX, sit.fenceZ, sit.orbitRadius, s.p.y, af.cruiseSpeed, sit.clockwise);
        }
        double dx = s.p.x - sit.fenceX, dz = s.p.z - sit.fenceZ, d = StrictMath.sqrt(dx * dx + dz * dz);
        // Latched until back inside: let go while still past the fence and the procedure may turn
        // it outward again, each re-engagement further out than the fence was sized for.
        if (!active && d > sit.fenceR && dx * s.v.x + dz * s.v.z > 0.0) active = true;
        else if (active && d < sit.fenceR - RELEASE_INSET) active = false;
        if (!active) return r;
        double vh = StrictMath.sqrt(s.v.x * s.v.x + s.v.z * s.v.z);
        double toC = (-dx * s.v.x - dz * s.v.z) / Math.max(d * vh, 1.0E-6);
        if (toC > StrictMath.cos(STRAIGHT_IN)) {
            double ux = -dx / Math.max(d, 1.0E-6), uz = -dz / Math.max(d, 1.0E-6);
            return WingReference.flypath(r.t(), new Vector3d(s.p.x, s.p.y, s.p.z),
                    new Vector3d(ux * af.cruiseSpeed, 0.0, uz * af.cruiseSpeed), new Vector3d());
        }
        // Positive bank turns the heading from +x toward +z, which is toward the centre when
        // heading x toCentre is positive.
        double side = s.v.x * -dz - s.v.z * -dx >= 0.0 ? 1.0 : -1.0;
        double v = s.v.length();
        double bank = WingProcedures.levelTurnBank(af, g, v);
        double n = Math.min(WingProcedures.loadAvailable(af, g, v), 1.0 / StrictMath.cos(bank));
        return WingReference.attitude(r.t(), new Vector3d(s.p), new Vector3d(s.v).normalize(af.cruiseSpeed),
                side * bank, n);
    }

    /** Released this far back inside the fence, m; heading this close to the player flies straight in, rad. */
    private static final double RELEASE_INSET = 10.0, STRAIGHT_IN = StrictMath.toRadians(20.0);
}
