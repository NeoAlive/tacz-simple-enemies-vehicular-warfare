package com.neoalive.tacz_sewv.mixin.perf;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.PoseStack;
import com.tacz.guns.client.model.bedrock.BedrockPart;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import com.neoalive.tacz_sewv.client.perf.BoneTransform;
import com.neoalive.tacz_sewv.client.perf.ClientPerfCounters;
import com.neoalive.tacz_sewv.compat.embeddium.EmbeddiumCompat;
import com.neoalive.tacz_sewv.config.PerfFlags;

/**
 * TaCZ bone drawing: the transform through {@link BoneTransform}, and with Embeddium the bone's
 * push and pop recycle pose entries the way Embeddium does for vanilla model parts. TaCZ copies
 * any matrix it keeps past a pop (shell eject, muzzle flash), so recycled entries are never read.
 */
@Mixin(value = BedrockPart.class, remap = false, priority = 900)
public abstract class MixinTaczBoneTransform {

    /** Bone pushes not yet popped, over every bone tree being drawn. */
    @Unique
    private static int tacz_sewv$depth;

    /** Whether this tree recycles. Read only at a root push, so every enable meets its disable. */
    @Unique
    private static boolean tacz_sewv$recycling;

    @Inject(method = "translateAndRotateAndScale(Lcom/mojang/blaze3d/vertex/PoseStack;)V", at = @At("HEAD"),
            cancellable = true, remap = false, require = 0)
    private void tacz_sewv$fastTransform(PoseStack stack, CallbackInfo ci) {
        if (!PerfFlags.taczFastBoneTransform() || !RenderSystem.isOnRenderThread()) return;
        BedrockPart self = (BedrockPart) (Object) this;
        BoneTransform.apply(stack, self.offsetX, self.offsetY, self.offsetZ, self.x, self.y, self.z,
                self.xRot, self.yRot, self.zRot, self.additionalQuaternion, self.xScale, self.yScale, self.zScale);
        ClientPerfCounters.fastBones++;
        ci.cancel();
    }

    @Redirect(
            method = "render(Lcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/world/item/ItemDisplayContext;Lcom/mojang/blaze3d/vertex/VertexConsumer;IIFFFFLnet/minecraft/client/renderer/MultiBufferSource;)V",
            at = @At(value = "INVOKE", target = "Lcom/mojang/blaze3d/vertex/PoseStack;pushPose()V", remap = true),
            remap = false,
            require = 0)
    private void tacz_sewv$recyclingPush(PoseStack stack) {
        if (!RenderSystem.isOnRenderThread()) {
            stack.pushPose();
            return;
        }
        if (tacz_sewv$depth == 0) {
            tacz_sewv$recycling = PerfFlags.taczPoseRecycle() && EmbeddiumCompat.present();
        }
        tacz_sewv$depth++;
        if (tacz_sewv$recycling) EmbeddiumCompat.poseCaching(stack, true);
        stack.pushPose();
    }

    @Redirect(
            method = "render(Lcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/world/item/ItemDisplayContext;Lcom/mojang/blaze3d/vertex/VertexConsumer;IIFFFFLnet/minecraft/client/renderer/MultiBufferSource;)V",
            at = @At(value = "INVOKE", target = "Lcom/mojang/blaze3d/vertex/PoseStack;popPose()V", remap = true),
            remap = false,
            require = 0)
    private void tacz_sewv$recyclingPop(PoseStack stack) {
        stack.popPose();
        if (!RenderSystem.isOnRenderThread() || tacz_sewv$depth == 0) return;
        if (tacz_sewv$recycling) EmbeddiumCompat.poseCaching(stack, false);
        tacz_sewv$depth--;
    }
}
