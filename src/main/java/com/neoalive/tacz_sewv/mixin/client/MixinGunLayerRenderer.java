package com.neoalive.tacz_sewv.mixin.client;

import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.world.entity.LivingEntity;
import net.nekoyuni.SimpleEnemyMod.entity.client.GunLayerRenderer;
import net.nekoyuni.SimpleEnemyMod.entity.unit.AbstractUnit;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import com.neoalive.tacz_sewv.client.DronePose;
import com.neoalive.tacz_sewv.client.IdlePose;
import com.neoalive.tacz_sewv.entity.ai.support.UnitHolster;
import com.neoalive.tacz_sewv.entity.ai.support.WallCover;

/** Suppresses SEM's GunLayer while holstered. TACZ held guns stay on stock GunLayer. */
@Mixin(value = GunLayerRenderer.class, remap = false)
public abstract class MixinGunLayerRenderer {

    @Inject(method = "render", at = @At("HEAD"), cancellable = true)
    private void tacz_sewv$hideHolstered(PoseStack poseStack, MultiBufferSource buffer,
                                         int packedLight, LivingEntity entity,
                                         float limbSwing, float limbSwingAmount,
                                         float partialTicks, float ageInTicks,
                                         float netHeadYaw, float headPitch,
                                         CallbackInfo ci) {
        // An idle draws the gun itself (IdleProps), off its own track.
        // A boarding scene plays empty-handed player clips: no rifle in the climbing hand.
        if (UnitHolster.hideHeldItems(entity) || DronePose.active(entity) || IdlePose.active(entity)
                || (entity instanceof AbstractUnit unit && WallCover.active(unit))
                || com.neoalive.tacz_sewv.compat.ia.IaClientCompat.drawingActor(entity)) {
            ci.cancel();
        }
    }
}
