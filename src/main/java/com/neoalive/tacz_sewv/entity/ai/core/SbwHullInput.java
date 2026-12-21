package com.neoalive.tacz_sewv.entity.ai.core;

import com.atsuishio.superbwarfare.data.vehicle.subdata.EngineType;
import com.atsuishio.superbwarfare.entity.vehicle.base.VehicleEntity;
import net.minecraft.world.entity.Entity;
import org.joml.Vector3f;

/** {@link HullInput} over an SBW hull: the four key setters the drive code always called. */
public final class SbwHullInput implements HullInput {

    private final VehicleEntity vehicle;

    public SbwHullInput(VehicleEntity vehicle) {
        this.vehicle = vehicle;
    }

    public VehicleEntity vehicle() {
        return this.vehicle;
    }

    @Override
    public Entity hull() {
        return this.vehicle;
    }

    @Override
    public void setInputs(boolean forward, boolean back, boolean left, boolean right) {
        // Our steering is written for a rudder that inverts astern. SBW's tracks no longer do.
        if (back && !forward && left != right
                && HullFacts.engineType(this.vehicle) == EngineType.TRACK) {
            left = !left;
            right = !right;
        }
        this.vehicle.setForwardInputDown(forward);
        this.vehicle.setBackInputDown(back);
        this.vehicle.setLeftInputDown(left);
        this.vehicle.setRightInputDown(right);
        // Only brake() raises it, so every other write releases it and it can never stay latched.
        this.vehicle.setUpInputDown(false);
    }

    /** SBW's wheeled brake is the up key: power x0.6 per tick, which keeps its sign while it drains. */
    @Override
    public void brake(boolean left, boolean right) {
        setInputs(false, false, left, right);
        this.vehicle.setUpInputDown(true);
    }

    @Override
    public Vector3f forwardDirection() {
        return this.vehicle.getForwardDirection();
    }
}
