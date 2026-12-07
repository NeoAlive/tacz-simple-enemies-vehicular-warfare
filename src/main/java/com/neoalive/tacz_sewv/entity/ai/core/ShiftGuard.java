package com.neoalive.tacz_sewv.entity.ai.core;

import java.util.function.BooleanSupplier;

import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.Vec3;
import org.joml.Vector3f;

import com.neoalive.tacz_sewv.debug.PathingPerf;
import com.neoalive.tacz_sewv.entity.ai.maneuver.WheeledHelm;

/**
 * Wraps a wheeled hull's keys so no writer can shift between ahead and astern while the hull still
 * has way on ({@link WheeledHelm#mustBrake}): the request is held as a brake until it stops. Every
 * reverse path in the driver writes through here, so none of them has to remember the rule.
 *
 * <p>While braking the requested steering keys are mirrored: they were chosen for the new direction,
 * but SBW still turns the bow by the old power sign, so the mirror keeps the bow swinging the way the
 * next leg wants and leaves the rudder settled on the opposite key, which is the start state the
 * maneuver planner already models at a reversal.
 */
final class ShiftGuard implements HullInput {

    private final HullInput inner;
    private final BooleanSupplier applies;
    private int brakeTicks;

    ShiftGuard(HullInput inner, BooleanSupplier applies) {
        this.inner = inner;
        this.applies = applies;
    }

    @Override
    public Entity hull() {
        return this.inner.hull();
    }

    @Override
    public void setInputs(boolean forward, boolean back, boolean left, boolean right) {
        int want = forward == back ? 0 : forward ? 1 : -1;
        if (want != 0 && this.applies.getAsBoolean()
                && WheeledHelm.mustBrake(want, alongSpeed(), this.brakeTicks)) {
            if (this.brakeTicks++ == 0) PathingPerf.shiftBrakes++;
            this.inner.brake(right, left);
            return;
        }
        this.brakeTicks = 0;
        this.inner.setInputs(forward, back, left, right);
    }

    @Override
    public void brake(boolean left, boolean right) {
        this.inner.brake(left, right);
    }

    @Override
    public Vector3f forwardDirection() {
        return this.inner.forwardDirection();
    }

    private double alongSpeed() {
        Vec3 m = this.inner.hull().getDeltaMovement();
        Vector3f f = this.inner.forwardDirection();
        double n = Math.sqrt(f.x * f.x + f.z * f.z);
        if (n < 1.0E-6) return 0.0;
        return (m.x * f.x + m.z * f.z) / n;
    }
}
