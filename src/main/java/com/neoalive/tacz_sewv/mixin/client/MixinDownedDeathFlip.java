package com.neoalive.tacz_sewv.mixin.client;

import net.minecraft.client.renderer.entity.LivingEntityRenderer;
import net.minecraft.world.entity.LivingEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import com.neoalive.tacz_sewv.client.DownedPose;

/** A downed unit already lies on the ground, so dying there must not tip it over again. */
@Mixin(LivingEntityRenderer.class)
public abstract class MixinDownedDeathFlip {

    @Inject(method = "getFlipDegrees", at = @At("HEAD"), cancellable = true)
    private void tacz_sewv$lieStill(LivingEntity entity, CallbackInfoReturnable<Float> cir) {
        if (DownedPose.active(entity)) cir.setReturnValue(0.0F);
    }
}
