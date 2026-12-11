package com.neoalive.tacz_sewv.client;

import java.io.InputStreamReader;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.util.Map;

import javax.annotation.Nullable;

import com.mojang.logging.LogUtils;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.packs.resources.Resource;
import net.minecraft.server.packs.resources.ResourceManager;
import net.minecraft.server.packs.resources.SimplePreparableReloadListener;
import net.minecraft.util.Mth;
import net.minecraft.util.profiling.ProfilerFiller;
import org.slf4j.Logger;

import com.neoalive.tacz_sewv.TaczSewv;
import com.neoalive.tacz_sewv.client.fpas.BedrockClip;
import com.neoalive.tacz_sewv.entity.ai.support.UnitStance;

/** Additive SEM kneel and prone clips exported from {@code tools/sem_unit_dummy.bbmodel}. */
public final class UnitStancePose {

    private static final Logger LOGGER = LogUtils.getLogger();
    private static final ResourceLocation RESOURCE =
            new ResourceLocation(TaczSewv.MODID, "animations/stance.animation.json");
    private static final String[] BONES = {
            "fakeRoot", "unit", "head", "body", "rightArm", "leftArm", "rightLeg", "leftLeg"};

    private static final float LOCK_FADE_IN = 0.2F;
    private static final float LOCK_FADE_OUT = 0.25F;

    private static volatile Map<String, BedrockClip> clips = Map.of();

    private UnitStancePose() {}

    public static void apply(ModelPart fakeRoot, String name, float seconds) {
        apply(fakeRoot, name, seconds, 0.0F);
    }

    /**
     * {@code armLock} 0 adds the arm keys to SEM's pose, 1 poses the arms from the bind plus the
     * clip. Prone needs the lock: SEM bends both arms by the head's pitch, and stacking the
     * clip's 76 degree counter-rotation on that swings the arms up off the ground.
     */
    public static void apply(ModelPart fakeRoot, String name, float seconds, float armLock) {
        BedrockClip clip = clips.get(name);
        if (clip == null) return;
        ModelPart unit = fakeRoot.hasChild("unit") ? fakeRoot.getChild("unit") : null;
        for (String bone : BONES) {
            ModelPart part = resolve(fakeRoot, unit, bone);
            if (part == null) continue;
            float[] rot = clip.sample(bone, BedrockClip.Channel.ROTATION, seconds);
            float[] pos = clip.sample(bone, BedrockClip.Channel.POSITION, seconds);
            if (rot == null && pos == null) continue;
            boolean arm = "rightArm".equals(bone) || "leftArm".equals(bone);
            if (arm && armLock > 0.0F) {
                float x = part.xRot, y = part.yRot, z = part.zRot;
                float px = part.x, py = part.y, pz = part.z;
                part.resetPose();
                part.xRot = Mth.lerp(armLock, x, part.xRot);
                part.yRot = Mth.lerp(armLock, y, part.yRot);
                part.zRot = Mth.lerp(armLock, z, part.zRot);
                part.x = Mth.lerp(armLock, px, part.x);
                part.y = Mth.lerp(armLock, py, part.y);
                part.z = Mth.lerp(armLock, pz, part.z);
            }
            if (rot != null) {
                part.xRot += rot[0] * Mth.DEG_TO_RAD;
                part.yRot += rot[1] * Mth.DEG_TO_RAD;
                part.zRot += rot[2] * Mth.DEG_TO_RAD;
            }
            if (pos != null) {
                part.x += pos[0];
                part.y -= pos[1];
                part.z += pos[2];
            }
        }
    }

    /** Arm lock for a stance state: faded in at the start of prone_in, out at the end of prone_out. */
    public static float armLock(byte state, String name, float seconds) {
        float w = switch (state) {
            case UnitStance.PRONE -> 1.0F;
            case UnitStance.PRONE_IN -> seconds / LOCK_FADE_IN;
            case UnitStance.PRONE_OUT -> {
                BedrockClip clip = clips.get(name);
                yield clip == null ? 0.0F : (clip.length() - seconds) / LOCK_FADE_OUT;
            }
            default -> 0.0F;
        };
        w = Mth.clamp(w, 0.0F, 1.0F);
        return w * w * (3.0F - 2.0F * w);
    }

    @Nullable
    private static ModelPart resolve(ModelPart fakeRoot, @Nullable ModelPart unit, String name) {
        if ("fakeRoot".equals(name)) return fakeRoot;
        if ("unit".equals(name)) return unit;
        return unit != null && unit.hasChild(name) ? unit.getChild(name) : null;
    }

    public static final class Loader extends SimplePreparableReloadListener<Map<String, BedrockClip>> {
        @Override
        protected Map<String, BedrockClip> prepare(ResourceManager manager, ProfilerFiller profiler) {
            try {
                Resource resource = manager.getResource(RESOURCE).orElse(null);
                if (resource == null) {
                    LOGGER.warn("Missing stance clips {}", RESOURCE);
                    return Map.of();
                }
                try (Reader reader = new InputStreamReader(resource.open(), StandardCharsets.UTF_8)) {
                    return Map.copyOf(BedrockClip.parse(reader));
                }
            } catch (Exception ex) {
                LOGGER.error("Failed to load stance clips {}", RESOURCE, ex);
                return Map.of();
            }
        }

        @Override
        protected void apply(Map<String, BedrockClip> parsed, ResourceManager manager, ProfilerFiller profiler) {
            clips = parsed;
        }
    }
}
