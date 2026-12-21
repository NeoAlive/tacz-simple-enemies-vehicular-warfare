package com.neoalive.tacz_sewv.mixin;

import com.atsuishio.superbwarfare.entity.vehicle.base.VehicleEntity;
import com.atsuishio.superbwarfare.physics.VehiclePhysics;
import net.minecraft.util.Mth;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import com.neoalive.tacz_sewv.flight.FlightHook;

/**
 * Runs {@link FlightHook#tick} where SBW runs its own engine, and keeps yaw, pitch and roll
 * writes from outside working on hulls with a quaternion body. SBW derives those angles from the
 * quaternion at the end of every tick, so a plain {@code setYRot} (spawners, helipad snap, carrier
 * and runway moves) would be lost. SBW already does this for a hull its physics owns.
 */
@Mixin(VehicleEntity.class)
public abstract class MixinVehicleFlightHook {

    @Unique
    private static final float TACZ_SEWV$WRITE_EPS = 0.01F;

    @Unique
    private float tacz_sewv$leftYaw = Float.NaN;
    @Unique
    private float tacz_sewv$leftPitch;
    @Unique
    private float tacz_sewv$leftRoll;

    @Inject(method = "baseTick", at = @At("HEAD"))
    private void tacz_sewv$adoptAngles(CallbackInfo ci) {
        VehicleEntity self = (VehicleEntity) (Object) this;
        if (self.level().isClientSide() || Float.isNaN(this.tacz_sewv$leftYaw)) return;
        if (!self.usesQuaternionBody() || VehiclePhysics.INSTANCE.isManaged(self)) return;
        float yaw = self.getYRot(), pitch = self.getXRot(), roll = self.getRoll();
        if (Mth.degreesDifferenceAbs(yaw, this.tacz_sewv$leftYaw) > TACZ_SEWV$WRITE_EPS
                || Mth.degreesDifferenceAbs(pitch, this.tacz_sewv$leftPitch) > TACZ_SEWV$WRITE_EPS
                || Mth.degreesDifferenceAbs(roll, this.tacz_sewv$leftRoll) > TACZ_SEWV$WRITE_EPS) {
            self.setBodyRotationFromEuler(yaw, pitch, roll);
        }
    }

    @Inject(method = "baseTick", at = @At("TAIL"))
    private void tacz_sewv$rememberAngles(CallbackInfo ci) {
        VehicleEntity self = (VehicleEntity) (Object) this;
        if (self.level().isClientSide()) return;
        this.tacz_sewv$leftYaw = self.getYRot();
        this.tacz_sewv$leftPitch = self.getXRot();
        this.tacz_sewv$leftRoll = self.getRoll();
    }

    @Inject(method = "baseTick", at = @At(value = "INVOKE", remap = false,
            target = "Lcom/atsuishio/superbwarfare/physics/VehiclePhysics;control(Lcom/atsuishio/superbwarfare/entity/vehicle/base/VehicleEntity;Lkotlin/jvm/functions/Function0;)V"))
    private void tacz_sewv$flyOurs(CallbackInfo ci) {
        FlightHook.tick((VehicleEntity) (Object) this);
    }
}
