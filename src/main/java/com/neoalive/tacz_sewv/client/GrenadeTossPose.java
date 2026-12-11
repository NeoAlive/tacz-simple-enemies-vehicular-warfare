package com.neoalive.tacz_sewv.client;

import java.io.InputStreamReader;
import java.io.Reader;
import java.nio.charset.StandardCharsets;

import com.mojang.logging.LogUtils;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.packs.resources.Resource;
import net.minecraft.server.packs.resources.ResourceManager;
import net.minecraft.server.packs.resources.SimplePreparableReloadListener;
import net.minecraft.util.Mth;
import net.minecraft.util.profiling.ProfilerFiller;
import net.nekoyuni.SimpleEnemyMod.entity.unit.AbstractUnit;
import org.slf4j.Logger;

import com.neoalive.tacz_sewv.TaczSewv;
import com.neoalive.tacz_sewv.bridge.IPmcDowned;
import com.neoalive.tacz_sewv.client.fpas.BedrockClip;
import com.neoalive.tacz_sewv.entity.ai.support.UnitHolster;

/**
 * Grenade toss from {@code animations/grenade.animation.json} (authored in
 * {@code tools/sem_unit_dummy.bbmodel}, eased there and baked to 24 fps linear keys).
 *
 * <p>Left arm is the clip on top of the bind, faded in from and back out to whatever SEM posed,
 * so it leaves a rifle foregrip, a pistol hold or an idle arm without a snap. Head and body are
 * added on top of SEM's pose so look tracking keeps working. Nothing else is touched.
 */
public final class GrenadeTossPose {

    private static final Logger LOGGER = LogUtils.getLogger();
    private static final ResourceLocation RESOURCE =
            new ResourceLocation(TaczSewv.MODID, "animations/grenade.animation.json");
    private static final String CLIP = "grenade_toss";
    private static final float FADE_IN = 0.12F;
    private static final float FADE_OUT = 0.18F;

    private static volatile BedrockClip clip;

    private GrenadeTossPose() {}

    /** Seconds into the toss, or -1 when none is playing. */
    public static float seconds(AbstractUnit unit, float partial) {
        if (unit.getVehicle() != null) return -1.0F;
        if (unit instanceof IPmcDowned downed && downed.sewv$isDownedSynced()) return -1.0F;
        long elapsed = UnitHolster.tossElapsed(unit);
        if (elapsed < 0) return -1.0F;
        return (elapsed + partial) / 20.0F;
    }

    public static void apply(ModelPart root, AbstractUnit unit, float ageInTicks) {
        BedrockClip c = clip;
        if (c == null || !root.hasChild("unit")) return;
        float t = seconds(unit, ageInTicks - (float) Math.floor(ageInTicks));
        if (t < 0.0F) return;
        ModelPart body = root.getChild("unit");

        if (body.hasChild("leftArm")) {
            float[] rot = c.sample("leftArm", BedrockClip.Channel.ROTATION, t);
            if (rot != null) {
                float len = c.length();
                float w = Math.min(Math.min(1.0F, t / FADE_IN), Math.min(1.0F, Math.max(0.0F, len - t) / FADE_OUT));
                w = w * w * (3.0F - 2.0F * w);
                ModelPart arm = body.getChild("leftArm");
                float x = arm.xRot, y = arm.yRot, z = arm.zRot;
                float px = arm.x, py = arm.y, pz = arm.z;
                arm.resetPose();
                arm.xRot = Mth.lerp(w, x, arm.xRot + rot[0] * Mth.DEG_TO_RAD);
                arm.yRot = Mth.lerp(w, y, arm.yRot + rot[1] * Mth.DEG_TO_RAD);
                arm.zRot = Mth.lerp(w, z, arm.zRot + rot[2] * Mth.DEG_TO_RAD);
                arm.x = Mth.lerp(w, px, arm.x);
                arm.y = Mth.lerp(w, py, arm.y);
                arm.z = Mth.lerp(w, pz, arm.z);
            }
        }
        add(c, body, "head", t);
        add(c, body, "body", t);
    }

    private static void add(BedrockClip c, ModelPart unit, String bone, float t) {
        if (!unit.hasChild(bone)) return;
        float[] rot = c.sample(bone, BedrockClip.Channel.ROTATION, t);
        if (rot == null) return;
        ModelPart part = unit.getChild(bone);
        part.xRot += rot[0] * Mth.DEG_TO_RAD;
        part.yRot += rot[1] * Mth.DEG_TO_RAD;
        part.zRot += rot[2] * Mth.DEG_TO_RAD;
    }

    public static final class Loader extends SimplePreparableReloadListener<BedrockClip> {
        @Override
        protected BedrockClip prepare(ResourceManager manager, ProfilerFiller profiler) {
            try {
                Resource resource = manager.getResource(RESOURCE).orElse(null);
                if (resource == null) {
                    LOGGER.warn("Missing grenade clip {}", RESOURCE);
                    return null;
                }
                try (Reader reader = new InputStreamReader(resource.open(), StandardCharsets.UTF_8)) {
                    return BedrockClip.parse(reader).get(CLIP);
                }
            } catch (Exception ex) {
                LOGGER.error("Failed to load grenade clip {}", RESOURCE, ex);
                return null;
            }
        }

        @Override
        protected void apply(BedrockClip parsed, ResourceManager manager, ProfilerFiller profiler) {
            clip = parsed;
        }
    }
}
