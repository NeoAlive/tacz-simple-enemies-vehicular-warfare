package com.neoalive.tacz_sewv.mixin;

import com.atsuishio.superbwarfare.entity.vehicle.base.VehicleEntity;
import net.minecraft.world.entity.Entity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import com.neoalive.tacz_sewv.airport.RunwayTraffic;

@Mixin(Entity.class)
public abstract class MixinRunwayCollision {
    @Inject(method = "canCollideWith", at = @At("HEAD"), cancellable = true)
    private void sewv$collision(Entity other, CallbackInfoReturnable<Boolean> cir) {
        if ((Object) this instanceof VehicleEntity self && RunwayTraffic.shared(self, other)) cir.setReturnValue(false);
    }

    @Inject(method = "push(Lnet/minecraft/world/entity/Entity;)V", at = @At("HEAD"), cancellable = true)
    private void sewv$push(Entity other, CallbackInfo ci) {
        if ((Object) this instanceof VehicleEntity self && RunwayTraffic.shared(self, other)) ci.cancel();
    }
}
