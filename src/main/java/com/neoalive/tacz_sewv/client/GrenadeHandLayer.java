package com.neoalive.tacz_sewv.client;

import java.util.Collections;
import java.util.Set;
import java.util.WeakHashMap;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.logging.LogUtils;
import com.mojang.math.Axis;
import net.minecraft.client.Minecraft;
import net.minecraft.client.model.EntityModel;
import net.minecraft.client.model.HierarchicalModel;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.entity.RenderLayerParent;
import net.minecraft.client.renderer.entity.layers.RenderLayer;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.item.ItemStack;
import net.nekoyuni.SimpleEnemyMod.entity.unit.AbstractUnit;
import org.slf4j.Logger;

import com.neoalive.tacz_sewv.entity.ai.support.UnitHolster;

/**
 * Draws the grenade in the left hand between the pouch grab and the release of the toss clip.
 *
 * <p>The item is whatever the server synced, so its renderer may belong to any mod. A throw from
 * it costs that item its drawing for the rest of the session, logged once, and never the frame.
 */
public class GrenadeHandLayer<T extends LivingEntity, M extends EntityModel<T>> extends RenderLayer<T, M> {

    private static final Logger LOGGER = LogUtils.getLogger();
    private static final Set<Item> BROKEN = Collections.newSetFromMap(new WeakHashMap<>());

    public GrenadeHandLayer(RenderLayerParent<T, M> parent) {
        super(parent);
    }

    @Override
    public void render(PoseStack poseStack, MultiBufferSource buffer, int packedLight, T entity,
                       float limbSwing, float limbSwingAmount, float partialTicks, float ageInTicks,
                       float netHeadYaw, float headPitch) {
        if (!(entity instanceof AbstractUnit unit) || entity.isDeadOrDying()) return;
        float t = GrenadeTossPose.seconds(unit, partialTicks);
        if (t < UnitHolster.TOSS_GRAB_TICK / 20.0F || t >= UnitHolster.TOSS_RELEASE_TICK / 20.0F) return;
        ItemStack stack = unit.getEntityData().get(UnitHolster.GRENADE_ITEM);
        if (stack.isEmpty() || BROKEN.contains(stack.getItem())) return;
        if (!(this.getParentModel() instanceof HierarchicalModel<?> model)) return;
        ModelPart root = model.root();
        if (!root.hasChild("unit")) return;
        ModelPart body = root.getChild("unit");
        if (!body.hasChild("leftArm")) return;

        poseStack.pushPose();
        try {
            root.translateAndRotate(poseStack);
            body.translateAndRotate(poseStack);
            body.getChild("leftArm").translateAndRotate(poseStack);
            // Vanilla ItemInHandLayer placement; SEM's arm box matches the humanoid one.
            poseStack.mulPose(Axis.XP.rotationDegrees(-90.0F));
            poseStack.mulPose(Axis.YP.rotationDegrees(180.0F));
            poseStack.translate(-1.0F / 16.0F, 0.125F, -0.625F);
            Minecraft.getInstance().getItemRenderer().renderStatic(
                    entity, stack, ItemDisplayContext.THIRD_PERSON_LEFT_HAND, true,
                    poseStack, buffer, entity.level(), packedLight, OverlayTexture.NO_OVERLAY,
                    entity.getId());
        } catch (Throwable e) {
            BROKEN.add(stack.getItem());
            LOGGER.warn("Grenade {} failed to render in a unit's hand; it stays hidden this session",
                    stack.getItem(), e);
        } finally {
            poseStack.popPose();
        }
    }
}
