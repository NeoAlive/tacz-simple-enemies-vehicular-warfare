package com.neoalive.tacz_sewv.wing.control;

import com.neoalive.tacz_sewv.wing.guidance.WingReference;
import com.neoalive.tacz_sewv.wing.physics.Propulsion;
import com.neoalive.tacz_sewv.wing.physics.WingAirframe;
import com.neoalive.tacz_sewv.wing.physics.WingControl;
import com.neoalive.tacz_sewv.wing.physics.WingEnv;
import com.neoalive.tacz_sewv.wing.physics.WingGear;
import com.neoalive.tacz_sewv.wing.physics.WingPhysics;
import com.neoalive.tacz_sewv.wing.physics.WingState;

/**
 * The controller on the wheels: pure pursuit of the reference's carrot through the nose wheel, and
 * past the nose wheel's lock a pivot (nose wheel castering, inside main braked); speed on throttle
 * and wheel brakes; wings held level and the rotation pitch flown through the air controller's own
 * rate loops; rudder joining the steering as the air starts to bite.
 */
public final class GroundController {

    /** Rotation pitch rate, rad/s: about what a pilot pulls on a real rotation. */
    public static final double ROTATE_RATE = StrictMath.toRadians(6.0);
    /** Below this a pivot is allowed, m/s. */
    static final double PIVOT_SPEED = 3.0;
    static final double KP_SPEED = 0.3, KI_SPEED = 0.2, KB_SPEED = 0.5;

    private final WingAirframe af;
    private final double g;
    private final WingController air;
    private double thrI;
    /** Extra pull through a rotation: the rate loop does not know the mains resist it. */
    private double rotI;
    static final double KI_ROTATE = 4.0;

    public GroundController(WingAirframe af, double g, WingController air) {
        this.af = af;
        this.g = g;
        this.air = air;
    }

    /** Hand the wheels back: nothing steered, nothing braked. */
    public void release(WingControl u) {
        u.steer = 0.0;
        u.brakeL = u.brakeR = 0.0;
        u.caster = false;
        u.reverse = 0.0;
    }

    public void reset() {
        thrI = 0.0;
        rotI = 0.0;
    }

    private static double clamp(double x, double lo, double hi) {
        return x < lo ? lo : (x > hi ? hi : x);
    }

    public void step(WingReference r, WingState s, WingEnv env, WingControl u) {
        double fx = 0.0, fz = 1.0;
        org.joml.Vector3d fwd = s.q.transform(new org.joml.Vector3d(0.0, 0.0, 1.0));
        double fl = StrictMath.sqrt(fwd.x * fwd.x + fwd.z * fwd.z);
        if (fl > 1.0E-6) {
            fx = fwd.x / fl;
            fz = fwd.z / fl;
        }
        double rx = -fz, rz = fx;
        double vg = s.v.x * fx + s.v.z * fz;
        double roll = WingGear.roll(s);
        double pitch = WingGear.pitch(s);
        double pCmd = af.bwAtt * WingController.ROLL_ATT * -roll;

        if (r.mode() == WingReference.Mode.TOW) {
            u.throttle = 0.0;
            u.reverse = 0.0;
            u.steer = 0.0;
            u.caster = true;
            u.brakeL = u.brakeR = 0.0;
            thrI = 0.0;
            air.surfaces(pCmd, 0.0, 0.0, s, env, u);
            u.elevator = 0.0;
            u.rudder = 0.0;
            return;
        }

        // Steering: pure pursuit, a pivot past the nose wheel's lock.
        double dx = r.p().x() - s.p.x, dz = r.p().z() - s.p.z;
        double along = dx * fx + dz * fz, lat = dx * rx + dz * rz;
        double l2 = dx * dx + dz * dz;
        double limit = WingGear.steerLimit(af, Math.abs(vg));
        double kappa = l2 > 1.0E-6 ? 2.0 * lat / l2 : 0.0;
        if (along < 0.0 && l2 > 1.0E-6) kappa = (lat >= 0.0 ? 1.0 : -1.0) * 10.0 / af.wheelbase;
        double delta = StrictMath.atan(af.wheelbase * kappa);
        u.steer = clamp(delta / limit, -1.0, 1.0);
        double over = Math.abs(kappa) * af.wheelbase / StrictMath.tan(limit) - 1.0;
        boolean pivot = over > 0.0 && Math.abs(vg) < PIVOT_SPEED;
        u.caster = pivot;
        double inside = pivot ? clamp(1.5 * over, 0.0, 1.0) : 0.0;

        // Speed: throttle and wheel brakes; a hold when stopped.
        double vt = r.v().length();
        double e = vt - vg;
        double speedBrake;
        double reverse = Double.isNaN(r.n()) ? 0.0 : clamp(r.n(), 0.0, 1.0);
        if (vt < 0.05 && Math.abs(vg) < 0.5) {
            u.throttle = 0.0;
            speedBrake = 1.0;
            thrI = 0.0;
        } else {
            double base = af.rollFriction * af.mass * g / Math.max(Propulsion.maxThrust(af, Math.abs(vg)), 1.0);
            if (e > 0.0) {
                thrI = clamp(thrI + KI_SPEED * e * WingPhysics.H, 0.0, 0.5);
                speedBrake = 0.0;
            } else {
                thrI = Math.max(0.0, thrI + KI_SPEED * e * WingPhysics.H);
                speedBrake = e < -0.3 ? clamp(-KB_SPEED * e, 0.0, 1.0) : 0.0;
            }
            u.throttle = reverse > 0.0 || speedBrake > 0.0 ? 0.0 : clamp(base + KP_SPEED * e + thrI, 0.0, 1.0);
        }
        u.reverse = reverse;
        u.brakeL = Math.max(speedBrake, kappa < 0.0 ? inside : 0.0);
        u.brakeR = Math.max(speedBrake, kappa > 0.0 ? inside : 0.0);

        // Attitude: wings level; nose held down, or rotated to the pitch asked for.
        double qCmd = Double.isNaN(r.phi()) ? 0.0 : clamp(af.bwAtt * (r.phi() - pitch), -ROTATE_RATE, ROTATE_RATE);
        air.surfaces(pCmd, qCmd, 0.0, s, env, u);
        if (Double.isNaN(r.phi())) {
            rotI = 0.0;
            u.elevator = af.tailWheel ? 0.0 : -0.2 * clamp(vg / af.vRotate, 0.0, 1.0);
        } else {
            rotI = clamp(rotI + KI_ROTATE * (qCmd - (-s.w.x)) * WingPhysics.H, -0.5, 1.0);
            u.elevator = clamp(u.elevator + rotI, -1.0, 1.0);
        }
        u.rudder = u.steer * clamp(Math.abs(vg) / 15.0, 0.0, 1.0);
    }
}
