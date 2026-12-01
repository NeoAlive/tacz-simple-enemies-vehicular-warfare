package com.neoalive.tacz_sewv.client;

import com.github.mcmodderanchor.simplebedrockmodel.v2.common.model.runtime.BakedModelInstance;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.math.Axis;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.blockentity.BlockEntityRenderer;
import net.minecraft.client.renderer.blockentity.BlockEntityRendererProvider;

import com.neoalive.tacz_sewv.block.RunwayBlockEntity;

/**
 * Draws the whole runway marker from its SBM geo (base + mast + dish). Spin is code-driven on
 * the {@code dish} bone while a cleared airport is cached.
 */
public class RunwayBlockRenderer implements BlockEntityRenderer<RunwayBlockEntity> {

    public RunwayBlockRenderer(BlockEntityRendererProvider.Context context) {
    }

    @Override
    public void render(RunwayBlockEntity be, float partialTick, PoseStack poseStack,
                       MultiBufferSource buffer, int packedLight, int packedOverlay) {
        FobBlockClient.Kind kind = FobBlockClient.kindFor(be.getBlockState());
        if (kind == null) return;
        BakedModelInstance instance = FobBlockClient.instance(be);
        if (instance == null) return;

        poseStack.pushPose();
        poseStack.translate(0.5D, 0.0D, 0.5D);

        instance.resetPose();
        if (be.hasCachedAirport()) {
            var bone = instance.getBone("dish");
            if (bone != null) {
                bone.rotation.mul(Axis.YP.rotationDegrees(RunwayBlockClient.spinAngleDeg(be, partialTick)));
            }
        }

        FobBlockClient.render(instance, kind, poseStack, buffer, packedLight, packedOverlay);
        poseStack.popPose();
    }

    @Override
    public boolean shouldRenderOffScreen(RunwayBlockEntity animatable) {
        return false;
    }
}
