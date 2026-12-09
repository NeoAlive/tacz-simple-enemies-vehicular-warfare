package com.neoalive.tacz_sewv.wing.guidance;

import org.joml.Vector3dc;

/**
 * One sample of a time-parameterised fixed-wing reference: world-frame position, velocity and
 * acceleration (SI). Unlike a helicopter reference there is no heading: a fixed wing points where
 * it flies, so attitude is entirely the controller's business.
 *
 * <p>{@link Mode#FLYPATH} tracks the path (L1 laterally, TECS on height and speed, where the speed
 * is {@code |v|}). {@link Mode#NOSE_AIM} instead points the weapon boresight along {@code aim}
 * (a world-frame unit vector, already boresight-corrected by whoever built it) while holding the
 * speed {@code |v|}; position is ignored, which is what an attack run's final seconds want.
 * {@link Mode#ATTITUDE} flies a bank angle {@code phi} (rad, any value, inverted included) and a
 * load factor {@code n} while the throttle holds {@code |v|}: the aerobatic mode, for the manoeuvres
 * a coordinated turn cannot express (split-S, wingover, roll-in, jinks). The terrain guard still
 * overrides it.
 *
 * <p>{@link Mode#GROUND} is on the wheels: steer toward the point {@code p} (a carrot on the route)
 * at the speed {@code |v|}, hold the nose down unless {@code phi} is a pitch to rotate to (rad,
 * nose up), with {@code n} the reverse thrust lever. {@link Mode#TOW}: a tug has the aircraft;
 * brakes off, engine idle, nose wheel free.
 */
public record WingReference(double t, Vector3dc p, Vector3dc v, Vector3dc a, Mode mode, Vector3dc aim,
                            double phi, double n) {

    public enum Mode { FLYPATH, NOSE_AIM, ATTITUDE, GROUND, TOW }

    public static WingReference ground(double t, Vector3dc carrot, Vector3dc v, double pitch, double reverse) {
        return new WingReference(t, carrot, v, ZERO, Mode.GROUND, null, pitch, reverse);
    }

    public static WingReference tow(double t, Vector3dc p) {
        return new WingReference(t, p, ZERO, ZERO, Mode.TOW, null, Double.NaN, 0.0);
    }

    public static WingReference flypath(double t, Vector3dc p, Vector3dc v, Vector3dc a) {
        return new WingReference(t, p, v, a, Mode.FLYPATH, null, Double.NaN, Double.NaN);
    }

    public static WingReference noseAim(double t, Vector3dc p, Vector3dc v, Vector3dc aim) {
        return new WingReference(t, p, v, ZERO, Mode.NOSE_AIM, aim, Double.NaN, Double.NaN);
    }

    public static WingReference attitude(double t, Vector3dc p, Vector3dc v, double phi, double n) {
        return new WingReference(t, p, v, ZERO, Mode.ATTITUDE, null, phi, n);
    }

    private static final Vector3dc ZERO = new org.joml.Vector3d();
}
