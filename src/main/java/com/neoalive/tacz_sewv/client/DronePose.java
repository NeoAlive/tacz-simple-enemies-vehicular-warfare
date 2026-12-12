package com.neoalive.tacz_sewv.client;

import com.atsuishio.superbwarfare.init.ModItems;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.math.Axis;
import net.minecraft.client.Minecraft;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.item.ItemStack;

import com.neoalive.tacz_sewv.client.fpas.BedrockClip;
import com.neoalive.tacz_sewv.entity.ai.support.DroneControl;
import com.neoalive.tacz_sewv.entity.ai.support.DronePoseData;
import com.neoalive.tacz_sewv.entity.ai.support.PushSupport;
import com.neoalive.tacz_sewv.entity.ai.support.UnitHolster;

/** Both prop tracks are relative to the unit pivot, just like the arms. */
public final class DronePose {
    private static final float DRAW = 18.0F / DronePoseData.IN_TICKS;
    private static final ItemStack MONITOR = new ItemStack(ModItems.MONITOR.get());

    private DronePose() {}

    public static boolean active(LivingEntity entity) {
        DronePoseData data = DronePoseData.of(entity);
        if (data == null || entity.isDeadOrDying() || entity.isPassenger()) return false;
        boolean entering = DroneControl.isLocked(entity);
        if (!entering && elapsed(entity, data) >= DronePoseData.OUT_TICKS) return false;
        return entity.getEntityData().get(PushSupport.CLIP) == PushSupport.NONE
                && !UnitHolster.isThrowingGrenade(entity) && UnitStancePose.droneClip(entering) != null;
    }

    private static long elapsed(LivingEntity entity, DronePoseData data) {
        long start = entity.getEntityData().get(data.started());
        return start == Long.MIN_VALUE ? DronePoseData.IN_TICKS : Math.max(0, entity.level().getGameTime() - start);
    }

    private static float progress(LivingEntity entity, boolean entering, float partial) {
        float ticks = elapsed(entity, DronePoseData.of(entity)) + partial;
        return Math.min(1, ticks / (entering ? DronePoseData.IN_TICKS : DronePoseData.OUT_TICKS));
    }

    public static void apply(ModelPart root, LivingEntity entity, float ageInTicks) {
        if (!active(entity)) return;
        boolean entering = DroneControl.isLocked(entity);
        BedrockClip clip = UnitStancePose.droneClip(entering);
        float t = progress(entity, entering, ageInTicks - (float) Math.floor(ageInTicks));
        float w = Math.min(1, (entering ? t : 1 - t) * 7);
        UnitStancePose.apply(root, clip, t * clip.length(), w * w * (3 - 2 * w), true);
    }

    static void renderItems(ModelPart root, LivingEntity entity, PoseStack stack,
                            MultiBufferSource buffer, int light, float partial) {
        if (!root.hasChild("unit")) return;
        boolean entering = DroneControl.isLocked(entity);
        BedrockClip clip = UnitStancePose.droneClip(entering);
        float t = progress(entity, entering, partial);
        float seconds = t * clip.length();
        stack.pushPose();
        try {
            root.translateAndRotate(stack);
            root.getChild("unit").translateAndRotate(stack);
            ItemStack gun = entity.getEntityData().get(DronePoseData.of(entity).sidearm());
            if (!gun.isEmpty()) draw(entity, stack, buffer, light, clip, seconds, "sidearm", gun, false);
            if ((entering ? t : 1 - t) >= DRAW) {
                draw(entity, stack, buffer, light, clip, seconds, "monitor", MONITOR, true);
            }
        } finally {
            stack.popPose();
        }
    }

    private static void draw(LivingEntity entity, PoseStack stack, MultiBufferSource buffer, int light,
                             BedrockClip clip, float seconds, String bone, ItemStack item, boolean monitor) {
        float[] p = clip.sample(bone, BedrockClip.Channel.POSITION, seconds);
        float[] r = clip.sample(bone, BedrockClip.Channel.ROTATION, seconds);
        if (p == null || r == null) return;
        stack.pushPose();
        try {
            stack.translate(p[0] / 16, -p[1] / 16, p[2] / 16);
            stack.mulPose(Axis.ZP.rotationDegrees(r[2]));
            stack.mulPose(Axis.YP.rotationDegrees(r[1]));
            stack.mulPose(Axis.XP.rotationDegrees(r[0]));
            if (monitor) {
                // The SBW inventory sprite is diagonal with the antennae at top right.
                stack.scale(-0.74F, -0.74F, 0.74F);
                stack.mulPose(Axis.ZP.rotationDegrees(45));
            } else {
                stack.mulPose(Axis.YP.rotationDegrees(-180));
                stack.mulPose(Axis.XP.rotationDegrees(-95));
                stack.scale(1, -1, -1);
            }
            Minecraft.getInstance().getItemRenderer().renderStatic(entity, item,
                    monitor ? ItemDisplayContext.NONE : ItemDisplayContext.THIRD_PERSON_RIGHT_HAND,
                    false, stack, buffer, entity.level(), light, OverlayTexture.NO_OVERLAY, entity.getId());
        } finally {
            stack.popPose();
        }
    }
}
