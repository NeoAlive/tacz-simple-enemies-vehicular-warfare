package com.neoalive.tacz_sewv.client;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.RenderLevelStageEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

import com.neoalive.tacz_sewv.TaczSewv;
import com.neoalive.tacz_sewv.entity.ai.sensor.CombatantIndex;
import com.neoalive.tacz_sewv.network.PacketWireDebugState;
import com.neoalive.tacz_sewv.network.PacketWireDebugState.Combatant;
import com.neoalive.tacz_sewv.network.PacketWireDebugState.FobBox;
import com.neoalive.tacz_sewv.network.PacketWireDebugState.FobEntry;

/**
 * In-world wireframes for FOB areas and CombatantIndex points. Fed by {@link WireDebugClient}.
 */
@Mod.EventBusSubscriber(modid = TaczSewv.MODID, value = Dist.CLIENT)
public final class WireDebugRenderer {

    private static final float BAND_HALF = 2.0f;
    private static final float MARKER_HALF = 0.2f;

    private static final float[] BUFFER = {0.2f, 0.7f, 0.85f};
    private static final float[] MASTER = {0.2f, 0.9f, 0.3f};
    private static final float[] STOCKPILE = {1.0f, 0.7f, 0.15f};
    private static final float[] PARKING = {0.25f, 0.45f, 1.0f};

    private static final float[] HULL = {1.0f, 0.2f, 0.2f};
    private static final float[] MORTAR = {1.0f, 0.55f, 0.1f};
    private static final float[] UNIT = {1.0f, 0.9f, 0.2f};
    private static final float[] SOFT = {0.6f, 0.6f, 0.6f};

    private static final float SLOT_HALF = 0.3f;
    private static final float FACING_LEN = 4.0f;
    private static final float[] SLOT_LIVE = {0.2f, 0.85f, 0.95f};
    private static final float[] SLOT_PASS = {0.25f, 0.95f, 0.3f};
    private static final float[] SLOT_FAIL = {1.0f, 0.2f, 0.2f};
    private static final float[] FOOTPRINT = {1.0f, 0.85f, 0.2f};
    private static final float[] ANCHOR = {1.0f, 1.0f, 1.0f};

    private WireDebugRenderer() {}

    @SubscribeEvent
    public static void onRenderLevel(RenderLevelStageEvent event) {
        if (event.getStage() != RenderLevelStageEvent.Stage.AFTER_ENTITIES) return;
        if (!WireDebugClient.hasLive()) return;

        Minecraft mc = Minecraft.getInstance();
        if (mc.level == null) return;

        PoseStack pose = event.getPoseStack();
        MultiBufferSource.BufferSource buffers = mc.renderBuffers().bufferSource();
        VertexConsumer lines = buffers.getBuffer(RenderType.lines());
        Vec3 cam = event.getCamera().getPosition();

        for (FobEntry fob : WireDebugClient.fobs()) {
            drawFob(pose, lines, cam, fob);
        }
        for (Combatant c : WireDebugClient.combatants()) {
            drawCombatant(pose, lines, cam, c);
        }
        for (PacketWireDebugState.Formation f : WireDebugClient.formations()) {
            drawFormation(pose, lines, cam, f);
        }

        buffers.endBatch(RenderType.lines());
    }

    private static void drawFob(PoseStack pose, VertexConsumer lines, Vec3 cam, FobEntry fob) {
        double y0 = fob.bandY - BAND_HALF;
        double y1 = fob.bandY + BAND_HALF;
        box(pose, lines, cam, fob.buffer, y0, y1, BUFFER);
        box(pose, lines, cam, fob.master, y0, y1, MASTER);
        box(pose, lines, cam, fob.stockpile, y0, y1, STOCKPILE);
        box(pose, lines, cam, fob.parking, y0, y1, PARKING);
    }

    private static void box(PoseStack pose, VertexConsumer lines, Vec3 cam, FobBox xz,
                            double y0, double y1, float[] rgb) {
        if (xz == null) return;
        AABB world = new AABB(xz.minX, y0, xz.minZ, xz.maxX, y1, xz.maxZ)
                .move(-cam.x, -cam.y, -cam.z);
        LevelRenderer.renderLineBox(pose, lines, world, rgb[0], rgb[1], rgb[2], 0.9f);
    }

    /**
     * Slot boxes (cyan live, green or red for a probed slot that fit or did not), a cross on the anchor, the
     * facing as a line out of it and the footprint around every slot in yellow. A cooling auto group is dimmer.
     */
    private static void drawFormation(PoseStack pose, VertexConsumer lines, Vec3 cam,
                                      PacketWireDebugState.Formation f) {
        float alpha = f.style == PacketWireDebugState.Formation.AUTO_COOLING ? 0.45f : 0.95f;
        int n = f.pass.length;
        float minX = f.ax;
        float maxX = f.ax;
        float minZ = f.az;
        float maxZ = f.az;
        for (int i = 0; i < n; i++) {
            float x = f.slots[i * 3];
            float y = f.slots[i * 3 + 1];
            float z = f.slots[i * 3 + 2];
            float[] rgb = f.style == PacketWireDebugState.Formation.LIVE ? SLOT_LIVE : f.pass[i] ? SLOT_PASS : SLOT_FAIL;
            AABB slot = new AABB(x - SLOT_HALF, y, z - SLOT_HALF, x + SLOT_HALF, y + SLOT_HALF * 2, z + SLOT_HALF)
                    .move(-cam.x, -cam.y, -cam.z);
            LevelRenderer.renderLineBox(pose, lines, slot, rgb[0], rgb[1], rgb[2], alpha);
            minX = Math.min(minX, x);
            maxX = Math.max(maxX, x);
            minZ = Math.min(minZ, z);
            maxZ = Math.max(maxZ, z);
        }
        double y = f.ay + 0.05;
        AABB footprint = new AABB(minX - SLOT_HALF, y, minZ - SLOT_HALF, maxX + SLOT_HALF, y + 0.1, maxZ + SLOT_HALF)
                .move(-cam.x, -cam.y, -cam.z);
        LevelRenderer.renderLineBox(pose, lines, footprint, FOOTPRINT[0], FOOTPRINT[1], FOOTPRINT[2], alpha);

        float h = 0.6f;
        line(pose, lines, cam, f.ax - h, f.ay + 0.1, f.az, f.ax + h, f.ay + 0.1, f.az, ANCHOR, alpha);
        line(pose, lines, cam, f.ax, f.ay + 0.1, f.az - h, f.ax, f.ay + 0.1, f.az + h, ANCHOR, alpha);
        line(pose, lines, cam, f.ax, f.ay + 0.6, f.az, f.ax + f.fx * FACING_LEN, f.ay + 0.6,
                f.az + f.fz * FACING_LEN, ANCHOR, alpha);
    }

    private static void line(PoseStack pose, VertexConsumer lines, Vec3 cam, double x0, double y0, double z0,
                             double x1, double y1, double z1, float[] rgb, float alpha) {
        float dx = (float) (x1 - x0);
        float dy = (float) (y1 - y0);
        float dz = (float) (z1 - z0);
        float len = (float) Math.sqrt(dx * dx + dy * dy + dz * dz);
        if (len < 1.0e-4f) return;
        PoseStack.Pose p = pose.last();
        lines.vertex(p.pose(), (float) (x0 - cam.x), (float) (y0 - cam.y), (float) (z0 - cam.z))
                .color(rgb[0], rgb[1], rgb[2], alpha).normal(p.normal(), dx / len, dy / len, dz / len).endVertex();
        lines.vertex(p.pose(), (float) (x1 - cam.x), (float) (y1 - cam.y), (float) (z1 - cam.z))
                .color(rgb[0], rgb[1], rgb[2], alpha).normal(p.normal(), dx / len, dy / len, dz / len).endVertex();
    }

    private static void drawCombatant(PoseStack pose, VertexConsumer lines, Vec3 cam, Combatant c) {
        float[] rgb = colour(c.kind);
        AABB world = new AABB(
                c.x - MARKER_HALF, c.y - MARKER_HALF, c.z - MARKER_HALF,
                c.x + MARKER_HALF, c.y + MARKER_HALF, c.z + MARKER_HALF)
                .move(-cam.x, -cam.y, -cam.z);
        LevelRenderer.renderLineBox(pose, lines, world, rgb[0], rgb[1], rgb[2], 0.95f);
    }

    private static float[] colour(byte kindOrdinal) {
        CombatantIndex.Kind[] kinds = CombatantIndex.Kind.values();
        if (kindOrdinal < 0 || kindOrdinal >= kinds.length) return SOFT;
        return switch (kinds[kindOrdinal]) {
            case HULL -> HULL;
            case MORTAR_CREW -> MORTAR;
            case UNIT -> UNIT;
            case SOFT -> SOFT;
        };
    }
}
