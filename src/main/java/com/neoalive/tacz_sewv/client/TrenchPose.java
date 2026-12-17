package com.neoalive.tacz_sewv.client;

import com.atsuishio.superbwarfare.init.ModItems;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.math.Axis;
import net.minecraft.client.Minecraft;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.client.model.geom.PartPose;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.util.Mth;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.item.ItemStack;
import net.nekoyuni.SimpleEnemyMod.entity.unit.AbstractUnit;
import org.joml.Matrix4f;
import org.joml.Vector3f;

import com.neoalive.tacz_sewv.client.fpas.BedrockClip;
import com.neoalive.tacz_sewv.entity.ai.support.SupportRole;
import com.neoalive.tacz_sewv.entity.ai.support.TrenchAnim;

/** Plays the trench clips: a combat engineer digging, and any unit climbing out of a trench. */
public final class TrenchPose {
    private TrenchPose() {}

    public static void apply(ModelPart root, AbstractUnit unit, float ageInTicks) {
        float partial = ageInTicks - (float) Math.floor(ageInTicks);
        if (TrenchAnim.climbing(unit)) climb(root, unit, partial);
        else if (TrenchAnim.digging(unit)) dig(root, unit, partial);
    }

    /**
     * The unit already stands at the top of the wall; the clip starts 26 px down in the pit. The root is
     * pinned to the synced end point and yaw, so the client's position and body yaw catching up with
     * the server never shows.
     */
    private static void climb(ModelPart root, AbstractUnit unit, float partial) {
        BedrockClip clip = UnitStancePose.clip("trench_climb");
        if (clip == null) return;
        float t = unit.level().getGameTime() - unit.getEntityData().get(TrenchAnim.CLIMB_STARTED) + partial;
        float weight = smooth((TrenchAnim.CLIMB_TICKS - t) / 3);
        UnitStancePose.blend(root, clip, t / 20, weight);

        float body = Mth.rotLerp(partial, unit.yBodyRotO, unit.yBodyRot);
        float yaw = unit.getEntityData().get(TrenchAnim.CLIMB_YAW);
        Vector3f end = unit.getEntityData().get(TrenchAnim.CLIMB_POS);
        double dx = end.x - Mth.lerp(partial, unit.xo, unit.getX());
        double dy = end.y - Mth.lerp(partial, unit.yo, unit.getY());
        double dz = end.z - Mth.lerp(partial, unit.zo, unit.getZ());
        // World to model space: undo the renderer's rotY(180 - body), then its scale(-1, -1, 1).
        float a = (180.0F - body) * Mth.DEG_TO_RAD;
        float c = Mth.cos(a), s = Mth.sin(a);
        float lx = (float) (c * dx - s * dz), lz = (float) (s * dx + c * dz);
        root.x += -lx * 16 * weight;
        root.y += (float) -dy * 16 * weight;
        root.z += lz * 16 * weight;
        root.yRot += Mth.wrapDegrees(yaw - body) * Mth.DEG_TO_RAD * weight;
    }

    private static void dig(ModelPart root, AbstractUnit unit, float partial) {
        BedrockClip in = UnitStancePose.clip("digging_in");
        BedrockClip mid = UnitStancePose.clip("digging_mid");
        BedrockClip out = UnitStancePose.clip("digging_out");
        if (in == null || mid == null || out == null || mid.length() <= 0) return;
        Sample s = sample(unit, partial, in, mid, out);
        UnitStancePose.blend(root, s.clip, s.seconds, s.weight);
    }

    private record Sample(BedrockClip clip, float seconds, float weight) {}

    private static Sample sample(AbstractUnit unit, float partial, BedrockClip in, BedrockClip mid, BedrockClip out) {
        long now = unit.level().getGameTime();
        long started = unit.getEntityData().get(TrenchAnim.DIG_STARTED);
        long stopped = unit.getEntityData().get(TrenchAnim.DIG_STOPPED);
        float elapsed = Math.max(0, now - started + partial);
        float weight = smooth(elapsed / 3);
        if (stopped >= 0) {
            float exit = Math.max(0, now - stopped + partial);
            return new Sample(out, exit / 20, smooth((TrenchAnim.DIG_OUT_TICKS - exit) / 3));
        }
        if (elapsed < TrenchAnim.DIG_IN_TICKS) return new Sample(in, elapsed / 20, weight);
        float loop = (elapsed - TrenchAnim.DIG_IN_TICKS) / 20;
        return new Sample(mid, loop % mid.length(), 1);
    }

    /**
     * Draws the shovel off the clip's {@code shovel} track. The track's first frame is the carried
     * shovel, so mapping that frame onto SEM's in-hand draw gives the track-to-item transform; the
     * shovel then rides the arm actually drawn, which matches the track once the clip is fully in.
     */
    public static void renderShovel(ModelPart root, AbstractUnit unit, PoseStack stack, MultiBufferSource buffer,
                                    int light, float partial) {
        if (!root.hasChild("unit")) return;
        BedrockClip in = UnitStancePose.clip("digging_in");
        BedrockClip mid = UnitStancePose.clip("digging_mid");
        BedrockClip out = UnitStancePose.clip("digging_out");
        if (in == null || mid == null || out == null || mid.length() <= 0) return;
        ModelPart unitPart = root.getChild("unit");
        if (!unitPart.hasChild("rightArm")) return;
        ModelPart arm = unitPart.getChild("rightArm");
        Sample s = sample(unit, partial, in, mid, out);
        Matrix4f track = track(s.clip, s.seconds);
        Matrix4f clipArm = clipArm(arm.getInitialPose(), s.clip, s.seconds);
        Matrix4f carry = track(in, 0).invert().mul(clipArm(arm.getInitialPose(), in, 0)).mul(layer());

        ItemStack shovel = SupportRole.isShovel(unit.getMainHandItem()) ? unit.getMainHandItem()
                : SupportRole.isShovel(unit.getOffhandItem()) ? unit.getOffhandItem()
                : new ItemStack(ModItems.MILITARY_SHOVEL.get());
        stack.pushPose();
        try {
            root.translateAndRotate(stack);
            unitPart.translateAndRotate(stack);
            arm.translateAndRotate(stack);
            stack.mulPoseMatrix(clipArm.invert().mul(track).mul(carry));
            Minecraft.getInstance().getItemRenderer().renderStatic(unit, shovel, ItemDisplayContext.THIRD_PERSON_RIGHT_HAND,
                    false, stack, buffer, unit.level(), light, OverlayTexture.NO_OVERLAY, unit.getId());
        } finally {
            stack.popPose();
        }
    }

    /** Prop track in unit space, as {@code IdleProps.onTrack}. */
    private static Matrix4f track(BedrockClip clip, float s) {
        float[] p = clip.sample("shovel", BedrockClip.Channel.POSITION, s);
        float[] r = clip.sample("shovel", BedrockClip.Channel.ROTATION, s);
        Matrix4f m = new Matrix4f();
        if (p == null || r == null) return m;
        return m.translate(p[0] / 16.0F, -p[1] / 16.0F, p[2] / 16.0F)
                .rotate(Axis.ZP.rotationDegrees(r[2]))
                .rotate(Axis.YP.rotationDegrees(r[1]))
                .rotate(Axis.XP.rotationDegrees(r[0]));
    }

    /** The right arm as the clip poses it at full weight, the way {@code UnitStancePose} applies it. */
    private static Matrix4f clipArm(PartPose bind, BedrockClip clip, float s) {
        float[] p = clip.sample("rightArm", BedrockClip.Channel.POSITION, s);
        float[] r = clip.sample("rightArm", BedrockClip.Channel.ROTATION, s);
        float x = bind.x, y = bind.y, z = bind.z;
        float rx = bind.xRot, ry = bind.yRot, rz = bind.zRot;
        if (p != null) {
            x += p[0];
            y -= p[1];
            z += p[2];
        }
        if (r != null) {
            rx += r[0] * Mth.DEG_TO_RAD;
            ry += r[1] * Mth.DEG_TO_RAD;
            rz += r[2] * Mth.DEG_TO_RAD;
        }
        return new Matrix4f().translate(x / 16.0F, y / 16.0F, z / 16.0F).rotateZYX(rz, ry, rx);
    }

    /** {@code SmallArmsLayer}'s arm-local placement of a held item. */
    private static Matrix4f layer() {
        return new Matrix4f().translate(-0.06F, 0.73F, 0.3F)
                .rotate(Axis.YP.rotationDegrees(-180))
                .rotate(Axis.XP.rotationDegrees(-90))
                .scale(1.0F, -1.0F, -1.0F);
    }

    private static float smooth(float t) {
        t = Mth.clamp(t, 0, 1);
        return t * t * (3 - 2 * t);
    }
}
