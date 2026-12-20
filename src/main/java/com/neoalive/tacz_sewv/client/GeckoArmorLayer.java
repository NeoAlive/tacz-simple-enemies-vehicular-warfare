package com.neoalive.tacz_sewv.client;

import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.Minecraft;
import net.minecraft.client.model.EntityModel;
import net.minecraft.client.model.HierarchicalModel;
import net.minecraft.client.model.HumanoidModel;
import net.minecraft.client.model.Model;
import net.minecraft.client.model.geom.ModelLayers;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.entity.RenderLayerParent;
import net.minecraft.client.renderer.entity.layers.RenderLayer;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraftforge.client.ForgeHooksClient;
import net.nekoyuni.SimpleEnemyMod.compat.geckolib.GeckoCompat;
import net.nekoyuni.SimpleEnemyMod.compat.geckolib.GeckoCompatClient;
import net.nekoyuni.SimpleEnemyMod.compat.geckolib.internal.GeckoArmorAdjuster;
import software.bernie.geckolib.renderer.GeoArmorRenderer;

/** Gecko armor for units without SEM's PMC layer. */
public class GeckoArmorLayer<T extends LivingEntity, M extends EntityModel<T>> extends RenderLayer<T, M> {

    private static final EquipmentSlot[] ARMOR_SLOTS = {
            EquipmentSlot.FEET, EquipmentSlot.LEGS, EquipmentSlot.CHEST, EquipmentSlot.HEAD
    };

    private final HumanoidModel<LivingEntity> pose =
            new HumanoidModel<>(Minecraft.getInstance().getEntityModels().bakeLayer(ModelLayers.PLAYER_INNER_ARMOR));

    public GeckoArmorLayer(RenderLayerParent<T, M> parent) {
        super(parent);
    }

    @Override
    public void render(PoseStack poseStack, MultiBufferSource buffer, int packedLight, T entity,
                       float limbSwing, float limbSwingAmount, float partialTicks, float ageInTicks,
                       float netHeadYaw, float headPitch) {

        if (!GeckoCompat.LOADED) return;
        if (!(this.getParentModel() instanceof HierarchicalModel<?> model)) return;

        ModelPart root = model.root();
        if (!root.hasChild("unit")) return;
        ModelPart unit = root.getChild("unit");

        for (EquipmentSlot slot : ARMOR_SLOTS) {
            ItemStack stack = entity.getItemBySlot(slot);
            if (stack.isEmpty() || !GeckoCompatClient.isGeckoArmor(stack)) continue;

            copyLocalPose(unit, this.pose);
            this.pose.young = entity.isBaby();

            Model armor = ForgeHooksClient.getArmorModel(entity, stack, slot, this.pose);
            if (!(armor instanceof HumanoidModel<?> humanoid) || armor == this.pose) continue;

            if (armor instanceof GeoArmorRenderer<?> geo) {
                geo.prepForRender(entity, stack, slot, this.pose);
                GeckoArmorAdjuster.applyAdjustments(geo, this.pose, slot);
            }

            poseStack.pushPose();
            applyUnitPose(poseStack, root, this.pose);
            // GeoArmorRenderer.renderToBuffer ignores this VertexConsumer's texture and builds its
            // own from the GeoModel — same call shape SEM's gecko layer uses.
            humanoid.renderToBuffer(poseStack,
                    buffer.getBuffer(RenderType.armorCutoutNoCull(this.getTextureLocation(entity))),
                    packedLight, OverlayTexture.NO_OVERLAY, 1.0F, 1.0F, 1.0F, 1.0F);
            poseStack.popPose();
        }
    }

    /** SEM adjusts bone scales and carrier positions. Keep the scales and replace the standing offsets. */
    public static void applyUnitPose(PoseStack stack, ModelPart root, HumanoidModel<?> pose) {
        ModelPart unit = root.getChild("unit");
        root.translateAndRotate(stack);
        unit.translateAndRotate(stack);
        copyLocalPose(unit, pose);
    }

    private static void copyLocalPose(ModelPart unit, HumanoidModel<?> pose) {
        pose.head.copyFrom(unit.getChild("head"));
        pose.body.copyFrom(unit.getChild("body"));
        pose.rightArm.copyFrom(unit.getChild("rightArm"));
        pose.leftArm.copyFrom(unit.getChild("leftArm"));
        pose.rightLeg.copyFrom(unit.getChild("rightLeg"));
        pose.leftLeg.copyFrom(unit.getChild("leftLeg"));
        pose.crouching = false;
        pose.riding = false;
    }
}
