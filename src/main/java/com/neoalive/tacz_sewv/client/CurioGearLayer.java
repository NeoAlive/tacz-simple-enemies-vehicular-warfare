package com.neoalive.tacz_sewv.client;

import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.Minecraft;
import net.minecraft.client.model.EntityModel;
import net.minecraft.client.model.HierarchicalModel;
import net.minecraft.client.model.HumanoidModel;
import net.minecraft.client.model.geom.ModelLayers;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.entity.RenderLayerParent;
import net.minecraft.client.renderer.entity.layers.RenderLayer;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.ItemStack;
import top.theillusivec4.curios.api.SlotContext;
import top.theillusivec4.curios.api.client.CuriosRendererRegistry;
import top.theillusivec4.curios.api.client.ICurioRenderer;

import com.neoalive.tacz_sewv.client.perf.CameraDistance;
import com.neoalive.tacz_sewv.config.PerfFlags;
import com.neoalive.tacz_sewv.crew.CurioGear;

/**
 * Draws {@link CurioGear} on SEM units through each item's own Curios renderer. Curios hangs its
 * layer on player skins only, and a renderer built for players wants a {@link HumanoidModel}, so it
 * gets a stand in parent holding the unit's pose, under the same bones as {@link BedrockArmorLayer}.
 */
public class CurioGearLayer<T extends LivingEntity, M extends EntityModel<T>> extends RenderLayer<T, M> {

    private final HumanoidModel<T> pose =
            new HumanoidModel<>(Minecraft.getInstance().getEntityModels().bakeLayer(ModelLayers.PLAYER));

    private final RenderLayerParent<T, HumanoidModel<T>> wearer = new RenderLayerParent<>() {
        @Override
        public HumanoidModel<T> getModel() {
            return CurioGearLayer.this.pose;
        }

        @Override
        public ResourceLocation getTextureLocation(T entity) {
            return CurioGearLayer.this.getTextureLocation(entity);
        }
    };

    public CurioGearLayer(RenderLayerParent<T, M> parent) {
        super(parent);
    }

    @Override
    public void render(PoseStack poseStack, MultiBufferSource buffer, int packedLight, T entity,
                       float limbSwing, float limbSwingAmount, float partialTicks, float ageInTicks,
                       float netHeadYaw, float headPitch) {
        if (CameraDistance.beyond(entity.getX(), entity.getY(), entity.getZ(), PerfFlags.semArmorLodDistance())) return;
        if (!(this.getParentModel() instanceof HierarchicalModel<?> model) || !model.root().hasChild("unit")) return;

        boolean posed = false;
        for (String slot : CurioGear.SLOTS) {
            ItemStack stack = CurioGear.worn(entity, slot);
            if (stack == null || stack.isEmpty()) continue;
            ICurioRenderer renderer = CuriosRendererRegistry.getRenderer(stack.getItem()).orElse(null);
            if (renderer == null) continue;

            ModelPart root = model.root();
            ModelPart unit = root.getChild("unit");
            if (!posed) {
                BedrockArmorLayer.copyPose(unit, this.pose);
                this.pose.young = entity.isBaby();
                posed = true;
            }
            poseStack.pushPose();
            root.translateAndRotate(poseStack);
            unit.translateAndRotate(poseStack);
            renderer.render(stack, new SlotContext(slot, entity, 0, false, true), poseStack, this.wearer, buffer,
                    packedLight, limbSwing, limbSwingAmount, partialTicks, ageInTicks, netHeadYaw, headPitch);
            poseStack.popPose();
        }
    }
}
