package com.neoalive.tacz_sewv.mixin;

import com.atsuishio.superbwarfare.entity.vehicle.base.VehicleEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import com.neoalive.tacz_sewv.wing.WingFlight;
import com.neoalive.tacz_sewv.wing.WingRuntime;

/**
 * A wing-flown hull's ground contact is its wheels', not vanilla's. The hull is published resting
 * on the surface the heightmap reports, which over a block shorter than a full cube (mud, soul sand,
 * a slab edge) touches nothing, so vanilla's {@code move} answers airborne. Every reader of
 * {@code onGround()} (orders, the plane goal, the crew) runs after the vehicle's tick, so writing it
 * after SBW's move is enough. Server side only: the client never flies the hull.
 */
@Mixin(targets = "com.atsuishio.superbwarfare.entity.vehicle.base.VehicleEntity")
public abstract class MixinVehicleWingGround {

    @Inject(method = "baseTick", at = @At("TAIL"))
    private void tacz_sewv$wingGround(CallbackInfo ci) {
        VehicleEntity hull = (VehicleEntity) (Object) this;
        if (hull.level().isClientSide) return;
        WingRuntime rt = WingFlight.runtime(hull);
        if (rt != null) hull.setOnGround(rt.state().onGround());
    }
}
