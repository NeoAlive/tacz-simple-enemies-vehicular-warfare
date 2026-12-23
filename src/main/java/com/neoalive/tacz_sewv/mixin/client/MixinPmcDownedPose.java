package com.neoalive.tacz_sewv.mixin.client;

import net.minecraft.client.model.HierarchicalModel;
import net.minecraft.world.entity.Entity;
import net.nekoyuni.SimpleEnemyMod.entity.client.pmc_unit.PmcUnitModel;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import com.neoalive.tacz_sewv.client.DownedPose;

/**
 * Gives a downed PMC's whole body to {@link DownedPose}. At HEAD, because SEM returns early for its
 * hurt and death clips and a TAIL hook would let another hit stand the unit up for a moment. The few
 * ticks of fade at either end go through {@link MixinUnitModelSeatPose}.
 */
@Mixin(PmcUnitModel.class)
public abstract class MixinPmcDownedPose {

    @Inject(method = "setupAnim", at = @At("HEAD"), cancellable = true)
    private void tacz_sewv$downedPose(Entity entity, float limbSwing, float limbSwingAmount,
                                      float ageInTicks, float netHeadYaw, float headPitch, CallbackInfo ci) {
        if (DownedPose.replace(((HierarchicalModel<?>) (Object) this).root(), entity, ageInTicks)) ci.cancel();
    }
}
