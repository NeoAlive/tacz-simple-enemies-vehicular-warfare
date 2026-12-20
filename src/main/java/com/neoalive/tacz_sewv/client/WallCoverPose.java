package com.neoalive.tacz_sewv.client;

import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.util.Mth;
import net.nekoyuni.SimpleEnemyMod.entity.unit.AbstractUnit;

import com.neoalive.tacz_sewv.client.fpas.BedrockClip;
import com.neoalive.tacz_sewv.entity.ai.support.RoleKit;
import com.neoalive.tacz_sewv.entity.ai.support.WallCover;

public final class WallCoverPose {
    private static final String[] ARMS = {"rightArm", "leftArm"};

    private WallCoverPose() {}

    private record Sample(BedrockClip clip, String gun, float seconds, float weight, float alignment) {}

    private static Sample sample(AbstractUnit unit, float partial) {
        var data = unit.getEntityData();
        long now = unit.level().getGameTime();
        float elapsed = Math.max(0, now - data.get(WallCover.START) + partial);
        long stop = data.get(WallCover.STOP);
        float exit = stop < 0 ? 0 : Math.max(0, now - stop + partial);
        boolean pistol = RoleKit.isPistol(unit.getMainHandItem());
        String prefix = pistol ? "wall_cover_pistol_" : "wall_cover_rifle_";
        // Reverse an interrupted turn from the pose reached so far.
        if (stop >= 0 && stop - data.get(WallCover.START) < WallCover.IN) {
            elapsed = (stop - data.get(WallCover.START)) * (1 - exit / WallCover.OUT);
            exit = 0;
        }
        boolean entering = elapsed < WallCover.IN;
        BedrockClip clip = UnitStancePose.clip(prefix + (entering ? "in" : stop >= 0 ? "out" : "mid"));
        if (clip == null || clip.length() <= 0) return null;
        float seconds = entering ? elapsed / 20 : stop >= 0 ? exit / 20 : (elapsed - WallCover.IN) / 20 % clip.length();
        float weight = smooth(Math.min(elapsed, WallCover.OUT - exit) / 2);
        float alignment = smooth(elapsed / WallCover.IN) * (1 - smooth(exit / WallCover.OUT));
        return new Sample(clip, pistol ? "sidearm" : "rifle", seconds, weight, alignment);
    }

    public static void renderGun(ModelPart root, AbstractUnit unit, PoseStack stack, MultiBufferSource buffer,
                                 int light, float partial) {
        Sample s = sample(unit, partial);
        if (s == null || !root.hasChild("unit")) return;
        stack.pushPose();
        try {
            root.translateAndRotate(stack);
            root.getChild("unit").translateAndRotate(stack);
            IdleProps.drawGun(unit, stack, buffer, light, s.clip, s.seconds, s.gun, unit.getMainHandItem());
        } finally {
            stack.popPose();
        }
    }

    public static void apply(ModelPart root, AbstractUnit unit, float age) {
        if (!WallCover.active(unit)) return;
        float partial = age - Mth.floor(age);
        Sample s = sample(unit, partial);
        if (s == null) return;
        var data = unit.getEntityData();
        float weight = s.weight;
        UnitStancePose.blend(root, s.clip, s.seconds, weight);
        ModelPart unitPart = root.getChild("unit");
        for (String arm : ARMS) {
            float[] scale = s.clip.sample(arm, BedrockClip.Channel.SCALE, s.seconds);
            if (scale != null && unitPart.hasChild(arm)) unitPart.getChild(arm).yScale = Mth.lerp(weight, 1, scale[1]);
        }

        // Align the clip's back wall with the block face while SEM keeps its own look direction.
        Direction wall = data.get(WallCover.WALL);
        float body = Mth.rotLerp(partial, unit.yBodyRotO, unit.yBodyRot);
        float turn = Mth.wrapDegrees(wall.getOpposite().toYRot() - body) * Mth.DEG_TO_RAD * weight;
        root.yRot += turn;
        // Rotate the off-centre root pivot around the feet.
        float pivot = root.getInitialPose().z;
        root.x += pivot * Mth.sin(turn);
        root.z += pivot * (Mth.cos(turn) - 1);
        BlockPos spot = data.get(WallCover.SPOT);
        double dx = spot.getX() + 0.5 - Mth.lerp(partial, unit.xo, unit.getX());
        double dz = spot.getZ() + 0.5 - Mth.lerp(partial, unit.zo, unit.getZ());
        double offset = Mth.clamp(dx * wall.getStepX() + dz * wall.getStepZ(), -0.25, 0.25);
        float alignment = s.alignment;
        float angle = (180 - body) * Mth.DEG_TO_RAD;
        float x = (float) offset * wall.getStepX() * 16 * alignment;
        float z = (float) offset * wall.getStepZ() * 16 * alignment;
        root.x += Mth.sin(angle) * z - Mth.cos(angle) * x;
        root.z += Mth.sin(angle) * x + Mth.cos(angle) * z;
    }

    private static float smooth(float t) {
        t = Mth.clamp(t, 0, 1);
        return t * t * (3 - 2 * t);
    }
}
