package com.neoalive.tacz_sewv.client;

import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.math.Axis;
import net.minecraft.client.Minecraft;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.client.model.geom.PartPose;
import net.minecraft.client.renderer.LightTexture;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.core.particles.ParticleOptions;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.Mth;
import net.minecraft.util.RandomSource;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.Vec3;
import net.nekoyuni.SimpleEnemyMod.entity.unit.AbstractUnit;
import org.joml.Matrix3f;
import org.joml.Matrix4f;
import org.joml.Quaternionf;
import org.joml.Vector3f;
import org.joml.Vector4f;

import com.neoalive.tacz_sewv.TaczSewv;
import com.neoalive.tacz_sewv.client.fpas.BedrockClip;
import com.neoalive.tacz_sewv.entity.ai.support.IdleAnim;
import com.neoalive.tacz_sewv.entity.ai.support.IdleClips;
import com.neoalive.tacz_sewv.init.ModItems;
import com.neoalive.tacz_sewv.init.ModParticles;

/**
 * Draws what the idle clips hold: the unit's own gun from the clip's gun track (SEM's gun layer is off
 * for the whole idle, so the hand-off back to it is exact), and the cigarette, lighter and flame as
 * textured boxes with ember smoke, a lighter flame and an exhale. Prop tracks are unit space, like
 * {@link DronePose}; the boxes below are in Blockbench units and mirrored to model space on the way out.
 */
public final class IdleProps {
    private static final ResourceLocation TEXTURE = new ResourceLocation(TaczSewv.MODID, "textures/entity/idle_props.png");
    private static final ResourceLocation SNORE = new ResourceLocation(TaczSewv.MODID, "textures/entity/zzz.png");
    private static final int SNORE_FRAMES = 4, SNORE_FRAME_TICKS = 12;
    private static final float SNORE_HALF = 0.2F;
    private static final Map<AbstractUnit, Long> LAST_PARTICLE_TICK = new WeakHashMap<>();

    // Atlas tiles (4x4 px each in a 16x16 sheet).
    private static final int PAPER = 0, FILTER = 1, EMBER = 2, LIGHTER = 4, STEEL = 5, FLAME = 6, CORE = 7, CANTEEN = 8;

    /** Lit from the first flame of idle_rifle_2_in; mid and out are always lit. */
    private static final float LIT_AT = 3.95F;
    private static final float EXHALE_MID_FROM = 1.9F, EXHALE_MID_TO = 2.55F;
    private static final float EXHALE_IN_FROM = 5.5F, EXHALE_IN_TO = 5.85F;
    private static final float STRIKE_TO = 4.02F;
    private static final float DRAG_FROM = 0.75F, DRAG_TO = 1.3F;
    private static final int ASH = 3;
    private static final int WHITE = 0xFFFFFFFF;
    /** How far a worn vest pushes the slung rifle off the chest, in blocks. */
    private static final float VEST_DEPTH = 1.1F / 16.0F;

    private IdleProps() {}

    public static void render(ModelPart root, AbstractUnit unit, PoseStack stack, MultiBufferSource buffer,
                              int light, float partial) {
        if (!root.hasChild("unit")) return;
        List<IdlePose.Layer> layers = IdlePose.layers(unit, partial);
        IdlePose.Layer layer = IdlePose.dominant(layers);
        if (layer == null) return;
        BedrockClip clip = layer.clip();
        float s = layer.seconds();
        byte kind = IdleAnim.clip(unit);
        ModelPart unitPart = root.getChild("unit");

        stack.pushPose();
        try {
            root.translateAndRotate(stack);
            unitPart.translateAndRotate(stack);
            ItemStack gun = unit.getMainHandItem();
            if (!gun.isEmpty() && !IdleAnim.commander(kind)) drawGun(unit, stack, buffer, light, clip, s,
                    kind == IdleAnim.PISTOL || (IdleAnim.camp(kind) || IdleClips.anyGun(kind)) && IdleAnim.pistol(gun) ? "sidearm" : "rifle", gun);
            IdlePose.Layer order = IdlePose.dispatch(unit, partial);
            if (order != null && order.weight() > 0.5F && visible(order.clip(), "radio", order.seconds())) {
                drawRadio(unit, stack, buffer, light, order);
            }
            if (IdleAnim.sleeping(kind)) drawSnore(stack, buffer, clip, s, unit.tickCount + partial + unit.getId() * 7.31F);
            if (kind == IdleClips.DRINK && visible(clip, "canteen", s)) drawCanteen(stack, buffer, light, clip, s);
            if (smoking(kind)) {
                float t = unit.tickCount + partial + unit.getId() * 7.31F;
                if (visible(clip, "cigarette", s)) {
                    drawCigarette(stack, buffer, light, clip, s, lit(clip, s), glow(clip, s, t));
                }
                if (visible(clip, "lighter", s)) drawLighter(stack, buffer, light, clip, s, visible(clip, "flame", s), t);
            }
        } finally {
            stack.popPose();
        }
        if (IdleAnim.commander(kind)) commanderGun(root, unit, stack, buffer, light, layers, layer);
        if (smoking(kind)) particles(root, unit, clip, s, partial);
    }

    private static boolean smoking(byte kind) {
        return kind == IdleAnim.RIFLE_SMOKE || kind == IdleAnim.CAMP_SMOKE;
    }

    /** The looping smoke, standing or at the campfire. Both keep one beat. */
    private static boolean smokeLoop(BedrockClip clip) {
        return clip == UnitStancePose.clip("idle_rifle_2_mid") || clip == UnitStancePose.clip("camp_smoke");
    }

    private static boolean lit(BedrockClip clip, float s) {
        return clip != UnitStancePose.clip("idle_rifle_2_in") || s >= LIT_AT;
    }

    /** Ember brightness: a slow breathing flicker, flaring while the unit draws on it. */
    private static float glow(BedrockClip clip, float s, float t) {
        float flicker = 0.08F * Mth.sin(t * 0.9F) + 0.05F * Mth.sin(t * 2.3F);
        return Mth.clamp((drawing(clip, s) ? 1.0F : 0.62F) + flicker, 0.0F, 1.0F);
    }

    /** Cigarette at the lips with the lungs pulling: the lighting and each drag. */
    private static boolean drawing(BedrockClip clip, float s) {
        if (smokeLoop(clip)) return s >= DRAG_FROM && s <= DRAG_TO;
        if (clip == UnitStancePose.clip("idle_rifle_2_in")) return (s >= LIT_AT && s <= 4.3F) || (s >= 5.05F && s <= 5.2F);
        return false;
    }

    private static boolean visible(BedrockClip clip, String bone, float s) {
        float[] v = clip.sampleStep(bone, BedrockClip.Channel.SCALE, s);
        return v != null && v[0] > 0.5F;
    }

    /** Moves the stack onto a prop's track; false when the clip does not drive it. */
    private static boolean onTrack(PoseStack stack, BedrockClip clip, String bone, float s) {
        float[] p = clip.sample(bone, BedrockClip.Channel.POSITION, s);
        float[] r = clip.sample(bone, BedrockClip.Channel.ROTATION, s);
        if (p == null || r == null) return false;
        stack.translate(p[0] / 16.0F, -p[1] / 16.0F, p[2] / 16.0F);
        stack.mulPose(Axis.ZP.rotationDegrees(r[2]));
        stack.mulPose(Axis.YP.rotationDegrees(r[1]));
        stack.mulPose(Axis.XP.rotationDegrees(r[0]));
        return true;
    }

    static void drawGun(AbstractUnit unit, PoseStack stack, MultiBufferSource buffer, int light,
                                BedrockClip clip, float s, String bone, ItemStack gun) {
        stack.pushPose();
        try {
            if (!onTrack(stack, clip, bone, s)) return;
            // The track is the grip frame turned barrel-forward; this undoes that turn and applies
            // SEM's own low-stance item transform, so frame 0 matches SEM's draw exactly.
            stack.mulPose(Axis.XP.rotationDegrees(-90));
            stack.mulPose(Axis.YP.rotationDegrees(-180));
            stack.mulPose(Axis.XP.rotationDegrees(-90));
            stack.scale(1.0F, -1.0F, -1.0F);
            Minecraft.getInstance().getItemRenderer().renderStatic(unit, gun, ItemDisplayContext.THIRD_PERSON_RIGHT_HAND,
                    false, stack, buffer, unit.level(), light, OverlayTexture.NO_OVERLAY, unit.getId());
        } finally {
            stack.popPose();
        }
    }

    /** The clip's gun, carried by the torso as posed, and faded to and from SEM's own gun with the arms. */
    private static void commanderGun(ModelPart root, AbstractUnit unit, PoseStack stack, MultiBufferSource buffer,
                                     int light, List<IdlePose.Layer> layers, IdlePose.Layer layer) {
        ItemStack gun = unit.getMainHandItem();
        if (gun.isEmpty()) return;
        ModelPart unitPart = root.getChild("unit"), body = unitPart.getChild("body"), arm = unitPart.getChild("rightArm");

        PoseStack inClip = new PoseStack();
        PartPose posed = body.storePose();
        UnitStancePose.bone(body, layer.clip(), "body", layer.seconds(), 1.0F, 1.0F);
        body.translateAndRotate(inClip);
        body.loadPose(posed);

        PoseStack track = new PoseStack();
        root.translateAndRotate(track);
        unitPart.translateAndRotate(track);
        body.translateAndRotate(track);
        track.mulPoseMatrix(inClip.last().pose().invert(new Matrix4f()));
        String bone = IdleAnim.clip(unit) == IdleAnim.COMMANDER_PISTOL ? "sidearm" : "rifle";
        if ("rifle".equals(bone) && !unit.getItemBySlot(EquipmentSlot.CHEST).isEmpty()) {
            track.translate(0.0F, 0.0F, -VEST_DEPTH * slung(unit, layer));
        }
        if (!onTrack(track, layer.clip(), bone, layer.seconds())) return;
        track.mulPose(Axis.XP.rotationDegrees(-90));
        track.mulPose(Axis.YP.rotationDegrees(-180));
        track.mulPose(Axis.XP.rotationDegrees(-90));
        Matrix4f to = track.last().pose();

        float loose = 1.0F;
        for (IdlePose.Layer l : layers) loose *= 1.0F - l.weight();
        Matrix4f from = to;
        if (loose > 0.0F && arm.hasChild("rightHandAnchor")) {
            // GunLayerRenderer's transform, which leaves the root out.
            PoseStack sem = new PoseStack();
            unitPart.translateAndRotate(sem);
            arm.translateAndRotate(sem);
            arm.getChild("rightHandAnchor").translateAndRotate(sem);
            boolean combat = unit.isInCombat();
            sem.translate(0.0D, combat ? 0.1D : 0.35D, combat ? 0.28D : 0.13D);
            sem.mulPose(Axis.YP.rotationDegrees(-180));
            sem.mulPose(Axis.XP.rotationDegrees(combat ? -95 : -90));
            from = sem.last().pose();
        }
        Vector3f at = to.getTranslation(new Vector3f()).lerp(from.getTranslation(new Vector3f()), loose);
        Quaternionf turn = to.getNormalizedRotation(new Quaternionf())
                .slerp(from.getNormalizedRotation(new Quaternionf()), loose);

        stack.pushPose();
        stack.translate(at.x, at.y, at.z);
        stack.mulPose(turn);
        stack.scale(1.0F, -1.0F, -1.0F);
        Minecraft.getInstance().getItemRenderer().renderStatic(unit, gun, ItemDisplayContext.THIRD_PERSON_RIGHT_HAND,
                false, stack, buffer, unit.level(), light, OverlayTexture.NO_OVERLAY, unit.getId());
        stack.popPose();
    }

    /** 1 with the rifle on the chest, ramped through the in and out clips. */
    private static float slung(AbstractUnit unit, IdlePose.Layer layer) {
        IdlePose.Clips c = IdlePose.clips(IdleAnim.clip(unit));
        if (c == null || layer.clip() == c.mid()) return 1.0F;
        float done = layer.seconds() / layer.clip().length();
        return IdlePose.smooth(layer.clip() == c.in() ? done : 1.0F - done);
    }

    private static void drawRadio(AbstractUnit unit, PoseStack stack, MultiBufferSource buffer, int light,
                                  IdlePose.Layer order) {
        stack.pushPose();
        try {
            if (!onTrack(stack, order.clip(), "radio", order.seconds())) return;
            // The item model is authored in Blockbench axes: x and y flip into model space.
            stack.mulPose(Axis.ZP.rotationDegrees(180));
            stack.scale(0.5F, 0.5F, 0.5F);
            Minecraft.getInstance().getItemRenderer().renderStatic(new ItemStack(ModItems.HANDHELD_RADIO.get()),
                    ItemDisplayContext.NONE, light, OverlayTexture.NO_OVERLAY, stack, buffer, unit.level(), unit.getId());
        } finally {
            stack.popPose();
        }
    }

    private static void drawCigarette(PoseStack stack, MultiBufferSource buffer, int light, BedrockClip clip, float s,
                                      boolean lit, float glow) {
        stack.pushPose();
        try {
            if (!onTrack(stack, clip, "cigarette", s)) return;
            VertexConsumer solid = buffer.getBuffer(RenderType.entityCutoutNoCull(TEXTURE));
            box(stack, solid, -0.2F, -0.2F, 0.35F, 0.2F, 0.2F, 1.0F, FILTER, light, WHITE);
            if (!lit) {
                box(stack, solid, -0.2F, -0.2F, -1.3F, 0.2F, 0.2F, 0.35F, PAPER, light, WHITE);
                return;
            }
            box(stack, solid, -0.2F, -0.2F, -0.95F, 0.2F, 0.2F, 0.35F, PAPER, light, WHITE);
            box(stack, solid, -0.21F, -0.21F, -1.08F, 0.21F, 0.21F, -0.95F, ASH, light, WHITE);
            // Emissive, so shader packs treat the coal as a light source and it reads in the dark.
            VertexConsumer hot = buffer.getBuffer(RenderType.entityTranslucentEmissive(TEXTURE));
            int c = (int) (150 + 105 * glow);
            box(stack, hot, -0.22F, -0.22F, -1.3F, 0.22F, 0.22F, -1.08F, EMBER, LightTexture.FULL_BRIGHT, argb(255, c, c, c));
            int halo = (int) (40 + 90 * glow);
            box(stack, hot, -0.32F, -0.32F, -1.4F, 0.32F, 0.32F, -1.02F, EMBER, LightTexture.FULL_BRIGHT, argb(halo, 255, 200, 160));
        } finally {
            stack.popPose();
        }
    }

    private static void drawCanteen(PoseStack stack, MultiBufferSource buffer, int light, BedrockClip clip, float s) {
        stack.pushPose();
        try {
            if (!onTrack(stack, clip, "canteen", s)) return;
            VertexConsumer solid = buffer.getBuffer(RenderType.entityCutoutNoCull(TEXTURE));
            box(stack, solid, -1.6F, -2.4F, -0.9F, 1.6F, 1.8F, 0.9F, CANTEEN, light, WHITE);
            box(stack, solid, -0.5F, 1.8F, -0.5F, 0.5F, 2.8F, 0.5F, STEEL, light, WHITE);
        } finally {
            stack.popPose();
        }
    }

    /** A strip of Z frames on a quad that faces the camera, over the sleeper's head. */
    private static void drawSnore(PoseStack stack, MultiBufferSource buffer, BedrockClip clip, float s, float t) {
        float[] p = clip.sample("zzz", BedrockClip.Channel.POSITION, s);
        if (p == null) return;
        Vector3f at = new Matrix4f(stack.last().pose())
                .transformPosition(p[0] / 16.0F, -p[1] / 16.0F, p[2] / 16.0F, new Vector3f());
        // Render space already holds the camera turn, so an unrotated quad faces the viewer.
        Matrix4f m = new Matrix4f().translation(at);
        float v = Mth.floor(t / SNORE_FRAME_TICKS) % SNORE_FRAMES / (float) SNORE_FRAMES;
        quad(buffer.getBuffer(RenderType.entityTranslucentEmissive(SNORE)), m, new Matrix3f(), LightTexture.FULL_BRIGHT,
                WHITE, 0.0F, v, 1.0F, v + 1.0F / SNORE_FRAMES, 0, 0, 1,
                -SNORE_HALF, SNORE_HALF * 2, 0, SNORE_HALF, SNORE_HALF * 2, 0, SNORE_HALF, 0, 0, -SNORE_HALF, 0, 0);
    }

    private static void drawLighter(PoseStack stack, MultiBufferSource buffer, int light, BedrockClip clip, float s,
                                    boolean flame, float t) {
        stack.pushPose();
        try {
            if (!onTrack(stack, clip, "lighter", s)) return;
            VertexConsumer solid = buffer.getBuffer(RenderType.entityCutoutNoCull(TEXTURE));
            box(stack, solid, -0.5F, -0.9F, -0.3F, 0.5F, 0.45F, 0.3F, LIGHTER, light, WHITE);
            box(stack, solid, -0.5F, 0.45F, -0.3F, 0.5F, 0.9F, 0.3F, STEEL, light, WHITE);
            if (flame) {
                // A live flame: its height and lean wander a little every tick.
                float h = 0.95F + 0.15F * Mth.sin(t * 1.7F) + 0.08F * Mth.sin(t * 4.3F);
                float lean = 0.05F * Mth.sin(t * 1.1F);
                VertexConsumer hot = buffer.getBuffer(RenderType.entityTranslucentEmissive(TEXTURE));
                box(stack, hot, -0.12F + lean, 0.9F, -0.12F, 0.12F + lean, 0.9F + 0.45F * h, 0.12F, CORE,
                        LightTexture.FULL_BRIGHT, WHITE);
                box(stack, hot, -0.2F + lean * 2, 0.95F, -0.2F, 0.2F + lean * 2, 0.95F + 0.95F * h, 0.2F, FLAME,
                        LightTexture.FULL_BRIGHT, WHITE);
            }
        } finally {
            stack.popPose();
        }
    }

    /** A box given in Blockbench pixels, mirrored into model space (x and y flip). */
    private static int argb(int a, int r, int g, int b) {
        return (a & 255) << 24 | (r & 255) << 16 | (g & 255) << 8 | (b & 255);
    }

    private static void box(PoseStack stack, VertexConsumer vc, float x0, float y0, float z0, float x1, float y1,
                            float z1, int tile, int light, int color) {
        float ax = -x1 / 16.0F, bx = -x0 / 16.0F, ay = -y1 / 16.0F, by = -y0 / 16.0F;
        float az = z0 / 16.0F, bz = z1 / 16.0F;
        float u0 = (tile % 4) * 4 / 16.0F, v0 = (tile / 4) * 4 / 16.0F, u1 = u0 + 0.25F, v1 = v0 + 0.25F;
        Matrix4f m = stack.last().pose();
        Matrix3f n = stack.last().normal();
        quad(vc, m, n, light, color, u0, v0, u1, v1, 0, 0, -1, bx, by, az, ax, by, az, ax, ay, az, bx, ay, az);
        quad(vc, m, n, light, color, u0, v0, u1, v1, 0, 0, 1, ax, by, bz, bx, by, bz, bx, ay, bz, ax, ay, bz);
        quad(vc, m, n, light, color, u0, v0, u1, v1, -1, 0, 0, ax, by, az, ax, by, bz, ax, ay, bz, ax, ay, az);
        quad(vc, m, n, light, color, u0, v0, u1, v1, 1, 0, 0, bx, by, bz, bx, by, az, bx, ay, az, bx, ay, bz);
        quad(vc, m, n, light, color, u0, v0, u1, v1, 0, -1, 0, ax, ay, az, ax, ay, bz, bx, ay, bz, bx, ay, az);
        quad(vc, m, n, light, color, u0, v0, u1, v1, 0, 1, 0, ax, by, bz, ax, by, az, bx, by, az, bx, by, bz);
    }

    private static void quad(VertexConsumer vc, Matrix4f m, Matrix3f n, int light, int color, float u0, float v0, float u1,
                             float v1, float nx, float ny, float nz, float... p) {
        float[] us = {u0, u1, u1, u0};
        float[] vs = {v0, v0, v1, v1};
        for (int i = 0; i < 4; i++) {
            vc.vertex(m, p[i * 3], p[i * 3 + 1], p[i * 3 + 2]).color(color >> 16 & 255, color >> 8 & 255, color & 255, color >>> 24).uv(us[i], vs[i])
                    .overlayCoords(OverlayTexture.NO_OVERLAY).uv2(light).normal(n, nx, ny, nz).endVertex();
        }
    }

    private static void particles(ModelPart root, AbstractUnit unit, BedrockClip clip, float s, float partial) {
        long tick = unit.level().getGameTime();
        Long last = LAST_PARTICLE_TICK.get(unit);
        if (last != null && last == tick) return;
        LAST_PARTICLE_TICK.put(unit, tick);
        if (Minecraft.getInstance().isPaused()) return;

        RandomSource rnd = unit.getRandom();
        boolean inClip = clip == UnitStancePose.clip("idle_rifle_2_in");
        boolean midClip = smokeLoop(clip);
        boolean outClip = clip == UnitStancePose.clip("idle_rifle_2_out");
        boolean cig = visible(clip, "cigarette", s);
        if (cig && lit(clip, s)) {
            boolean drag = drawing(clip, s);
            // A steady thread off the coal; thicker while drawing, a spark now and then, a trail when flicked.
            if (rnd.nextFloat() < (drag ? 0.75F : 0.5F)) {
                Vec3 tip = propPoint(root, unit, clip, "cigarette", s, 0.0F, 0.0F, -1.35F, partial);
                if (tip != null) {
                    emit(unit, ModParticles.CIG_SMOKE.get(), tip, 0.0, 0.006, 0.0, 0.002);
                    boolean flick = outClip && s < 0.5F;
                    if ((drag && rnd.nextFloat() < 0.12F) || (flick && rnd.nextFloat() < 0.7F)) {
                        emit(unit, ModParticles.SPARK.get(), tip, 0.0, 0.01, 0.0, flick ? 0.03 : 0.012);
                    }
                }
            }
        }
        if (visible(clip, "flame", s)) {
            Vec3 top = propPoint(root, unit, clip, "lighter", s, 0.0F, 1.6F, 0.0F, partial);
            if (top != null) {
                // The strike throws a few sparks off the wheel, then the flame only flickers.
                boolean strike = inClip && s < STRIKE_TO;
                int n = strike ? 3 : rnd.nextFloat() < 0.3F ? 1 : 0;
                for (int i = 0; i < n; i++) {
                    emit(unit, ModParticles.SPARK.get(), top, 0.0, strike ? 0.02 : 0.012, 0.0, strike ? 0.05 : 0.006);
                }
            }
        }
        boolean exhale = (midClip && s >= EXHALE_MID_FROM && s <= EXHALE_MID_TO)
                || (inClip && s >= EXHALE_IN_FROM && s <= EXHALE_IN_TO);
        if (exhale) {
            Vec3[] mouth = mouth(root, unit, partial);
            int n = 1 + rnd.nextInt(2);
            for (int i = 0; i < n; i++) {
                Vec3 v = mouth[1].scale(0.05 + rnd.nextDouble() * 0.03);
                emit(unit, ModParticles.EXHALE.get(), mouth[0], v.x, v.y - 0.004, v.z, 0.016);
            }
        }
    }

    private static void emit(AbstractUnit unit, ParticleOptions type, Vec3 at, double vx, double vy, double vz,
                             double jitter) {
        RandomSource r = unit.getRandom();
        unit.level().addParticle(type, at.x, at.y, at.z, vx + (r.nextDouble() - 0.5) * jitter,
                vy + (r.nextDouble() - 0.5) * jitter, vz + (r.nextDouble() - 0.5) * jitter);
    }

    /** The model's own frame at the entity: LivingEntityRenderer's body turn, flip and lift. */
    private static PoseStack modelFrame(ModelPart root, AbstractUnit unit, float partial) {
        PoseStack ps = new PoseStack();
        ps.mulPose(Axis.YP.rotationDegrees(180.0F - Mth.rotLerp(partial, unit.yBodyRotO, unit.yBodyRot)));
        ps.scale(-1.0F, -1.0F, 1.0F);
        ps.translate(0.0F, -1.501F, 0.0F);
        root.translateAndRotate(ps);
        root.getChild("unit").translateAndRotate(ps);
        return ps;
    }

    private static Vec3 world(AbstractUnit unit, PoseStack ps, float x, float y, float z, float partial) {
        Vector4f v = ps.last().pose().transform(new Vector4f(-x / 16.0F, -y / 16.0F, z / 16.0F, 1.0F));
        Vec3 base = unit.getPosition(partial);
        return new Vec3(base.x + v.x(), base.y + v.y(), base.z + v.z());
    }

    private static Vec3 propPoint(ModelPart root, AbstractUnit unit, BedrockClip clip, String bone, float s,
                                  float x, float y, float z, float partial) {
        PoseStack ps = modelFrame(root, unit, partial);
        if (!onTrack(ps, clip, bone, s)) return null;
        return world(unit, ps, x, y, z, partial);
    }

    /** Mouth position and the way the face points. */
    private static Vec3[] mouth(ModelPart root, AbstractUnit unit, float partial) {
        PoseStack ps = modelFrame(root, unit, partial);
        root.getChild("unit").getChild("head").translateAndRotate(ps);
        Vec3 at = world(unit, ps, 0.3F, 1.44F, -4.9F, partial);
        Vec3 ahead = world(unit, ps, 0.3F, 1.44F, -12.9F, partial);
        Vector3f d = new Vector3f((float) (ahead.x - at.x), (float) (ahead.y - at.y), (float) (ahead.z - at.z)).normalize();
        return new Vec3[] {at, new Vec3(d.x(), d.y(), d.z())};
    }
}
