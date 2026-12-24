package com.neoalive.tacz_sewv.client;

import java.util.ArrayList;
import java.util.List;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.math.Axis;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.Sheets;
import net.minecraft.client.renderer.block.model.BakedQuad;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.client.resources.model.BakedModel;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.util.Mth;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.RenderLevelStageEvent;
import net.minecraftforge.client.model.data.ModelData;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

import com.neoalive.tacz_sewv.TaczSewv;
import com.neoalive.tacz_sewv.client.fpas.BedrockClip;

/** Kicked in door panels. They fall by the {@code door_breach} clip, lie a while and fade. Drawing only. */
@Mod.EventBusSubscriber(modid = TaczSewv.MODID, value = Dist.CLIENT)
public final class BreachedDoors {

    private static final int LIE = 160;
    private static final int FADE = 20;

    private record Panel(ClientLevel level, BlockPos pos, BlockState state, Direction in, long start) {}

    private static final List<Panel> PANELS = new ArrayList<>();

    private BreachedDoors() {}

    public static void add(BlockPos pos, BlockState state, Direction in) {
        ClientLevel level = Minecraft.getInstance().level;
        if (level == null || !(state.getBlock() instanceof DoorBlock) || in.getAxis().isVertical()) return;
        PANELS.add(new Panel(level, pos, state.setValue(DoorBlock.OPEN, false), in, level.getGameTime()));
    }

    public static void clear() {
        PANELS.clear();
    }

    @SubscribeEvent
    public static void onRenderLevel(RenderLevelStageEvent event) {
        if (PANELS.isEmpty() || event.getStage() != RenderLevelStageEvent.Stage.AFTER_ENTITIES) return;
        Minecraft mc = Minecraft.getInstance();
        PANELS.removeIf(p -> {
            long age = p.level != mc.level ? -1 : p.level.getGameTime() - p.start;
            return age < 0 || age >= LIE + FADE;
        });
        BedrockClip clip = UnitStancePose.clip("door_breach");
        if (PANELS.isEmpty() || clip == null) return;

        PoseStack pose = event.getPoseStack();
        Vec3 cam = event.getCamera().getPosition();
        MultiBufferSource.BufferSource buffers = mc.renderBuffers().bufferSource();
        VertexConsumer out = buffers.getBuffer(Sheets.translucentCullBlockSheet());
        for (Panel p : PANELS) {
            if (!event.getFrustum().isVisible(new AABB(p.pos).inflate(3))) continue;
            float age = p.level.getGameTime() - p.start + event.getPartialTick();
            pose.pushPose();
            pose.translate(p.pos.getX() - cam.x, p.pos.getY() - cam.y, p.pos.getZ() - cam.z);
            draw(mc, p, clip, age, pose, out);
            pose.popPose();
        }
        buffers.endBatch(Sheets.translucentCullBlockSheet());
    }

    private static void draw(Minecraft mc, Panel p, BedrockClip clip, float age, PoseStack pose, VertexConsumer out) {
        float t = Math.min(age / 20, clip.length());
        float[] rot = clip.sample("door", BedrockClip.Channel.ROTATION, t);
        float[] pos = clip.sample("door", BedrockClip.Channel.POSITION, t);
        if (rot == null || pos == null) return;

        // A closed panel stands on the edge its facing points away from.
        Direction facing = p.state.getValue(DoorBlock.FACING);
        float x = 0.5F - facing.getStepX() * 6.5F / 16;
        float z = 0.5F - facing.getStepZ() * 6.5F / 16;
        // The clip falls toward -z. Its x and y turns are stored flipped, as in every shipped clip.
        float yaw = 180 - p.in.toYRot();
        pose.translate(x, 0, z);
        pose.mulPose(Axis.YP.rotationDegrees(yaw));
        pose.translate(-pos[0] / 16, pos[1] / 16, pos[2] / 16);
        pose.mulPose(Axis.ZP.rotationDegrees(rot[2]));
        pose.mulPose(Axis.YP.rotationDegrees(-rot[1]));
        pose.mulPose(Axis.XP.rotationDegrees(-rot[0]));
        pose.mulPose(Axis.YP.rotationDegrees(-yaw));
        pose.translate(-x, 0, -z);

        float alpha = Mth.clamp((LIE + FADE - age) / FADE, 0, 1);
        int light = LevelRenderer.getLightColor(p.level, p.pos.relative(p.in));
        half(mc, p.state.setValue(DoorBlock.HALF, DoubleBlockHalf.LOWER), pose, out, alpha, light);
        pose.translate(0, 1, 0);
        half(mc, p.state.setValue(DoorBlock.HALF, DoubleBlockHalf.UPPER), pose, out, alpha, light);
    }

    private static void half(Minecraft mc, BlockState state, PoseStack pose, VertexConsumer out, float alpha, int light) {
        BakedModel model = mc.getBlockRenderer().getBlockModel(state);
        RandomSource random = RandomSource.create(42);
        for (int i = 0; i <= 6; i++) {
            Direction side = i == 6 ? null : Direction.from3DDataValue(i);
            for (BakedQuad quad : model.getQuads(state, side, random, ModelData.EMPTY, null)) {
                out.putBulkData(pose.last(), quad, 1, 1, 1, alpha, light, OverlayTexture.NO_OVERLAY, false);
            }
        }
    }
}
