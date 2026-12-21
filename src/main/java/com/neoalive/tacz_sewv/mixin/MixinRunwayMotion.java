package com.neoalive.tacz_sewv.mixin;

import com.atsuishio.superbwarfare.entity.vehicle.base.VehicleEntity;
import net.minecraft.world.entity.Entity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import com.neoalive.tacz_sewv.airport.RunwayTraffic;

@Mixin(value = com.atsuishio.superbwarfare.entity.vehicle.utils.VehicleMotionUtils.class, remap = false)
public abstract class MixinRunwayMotion {
    @Inject(method = "preventStacking$lambda$0", at = @At("HEAD"), cancellable = true)
    private static void sewv$stack(VehicleEntity self, VehicleEntity other, CallbackInfoReturnable<Boolean> cir) {
        if (RunwayTraffic.shared(self, other)) cir.setReturnValue(false);
    }

    @Inject(method = {"supportEntities$lambda$2", "crushEntities$lambda$5", "crushEntities$lambda$7"},
            at = @At("HEAD"), cancellable = true)
    private static void sewv$contact(VehicleEntity self, Entity other, CallbackInfoReturnable<Boolean> cir) {
        if (RunwayTraffic.shared(self, other)) cir.setReturnValue(false);
    }
}
