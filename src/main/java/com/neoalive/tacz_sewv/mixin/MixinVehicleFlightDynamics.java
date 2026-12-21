package com.neoalive.tacz_sewv.mixin;


import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;

import com.neoalive.tacz_sewv.heli.HeliRuntime;
import com.neoalive.tacz_sewv.heli.IFlightDynamics;

/** Gives every SBW hull the {@link IFlightDynamics} slots. */
@Mixin(targets = "com.atsuishio.superbwarfare.entity.vehicle.base.VehicleEntity")
public abstract class MixinVehicleFlightDynamics implements IFlightDynamics {

    @Unique
    private HeliRuntime tacz_sewv$heliRuntime;
    @Unique
    private com.neoalive.tacz_sewv.wing.WingRuntime tacz_sewv$wingRuntime;
    @Unique
    private int tacz_sewv$flightMode;
    @Unique
    private float tacz_sewv$clientRoll = Float.NaN;
    @Unique
    private long tacz_sewv$clientRollTime = Long.MIN_VALUE;

    @Override
    public HeliRuntime sewv$heliRuntime() {
        return this.tacz_sewv$heliRuntime;
    }

    @Override
    public void sewv$setHeliRuntime(HeliRuntime runtime) {
        this.tacz_sewv$heliRuntime = runtime;
    }

    @Override
    public com.neoalive.tacz_sewv.wing.WingRuntime sewv$wingRuntime() {
        return this.tacz_sewv$wingRuntime;
    }

    @Override
    public void sewv$setWingRuntime(com.neoalive.tacz_sewv.wing.WingRuntime runtime) {
        this.tacz_sewv$wingRuntime = runtime;
    }

    @Override
    public int sewv$flightMode() {
        return this.tacz_sewv$flightMode;
    }

    @Override
    public void sewv$setFlightMode(int mode) {
        this.tacz_sewv$flightMode = mode;
    }

    @Override
    public float sewv$clientRoll() {
        return this.tacz_sewv$clientRoll;
    }

    @Override
    public void sewv$setClientRoll(float roll) {
        this.tacz_sewv$clientRoll = roll;
    }

    @Override
    public long sewv$clientRollTime() {
        return this.tacz_sewv$clientRollTime;
    }

    @Override
    public void sewv$setClientRollTime(long gameTime) {
        this.tacz_sewv$clientRollTime = gameTime;
    }
}
