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
import net.nekoyuni.SimpleEnemyMod.entity.unit.AbstractUnit;
import org.slf4j.Logger;

import com.neoalive.tacz_sewv.TaczSewv;
import com.neoalive.tacz_sewv.client.fpas.BedrockClip;
import com.neoalive.tacz_sewv.entity.ai.support.PushSupport;

/**
 * Shove clips from {@code animations/push.animation.json}. Blockbench's bedrock compile already
 * negated rotation X/Y and position X. Position Y is still Blockbench-up, so apply negates it,
 * the same flip as {@link SandbagSeatPose}.
 *
 * <p>A clip is a delta from the bind. The first and last frames are that weapon's hold, so
 * {@link #apply} resets each driven bone and then adds the sample. Playing it on top of SEM's
 * procedural aim would double the pistol and minigun holds.
 */
public final class PushPose {

    private static final Logger LOGGER = LogUtils.getLogger();

    public static final ResourceLocation RESOURCE =
            new ResourceLocation(TaczSewv.MODID, "animations/push.animation.json");

    public static final String RIFLE = "push_rifle";
    public static final String PISTOL = "push_pistol";
    public static final String IDLE = "push_idle";
    public static final String MINIGUN = "push_minigun";

    private static final String[] BONES = {
            "fakeRoot", "unit", "head", "body", "rightArm", "leftArm", "rightLeg", "leftLeg"};

    private static volatile Map<String, BedrockClip> clips = Map.of();

    private PushPose() {}

    @Nullable
    public static BedrockClip clip(String name) {
        return clips.get(name);
    }

    /** Last keyframe, in seconds. Zero when the clip is missing. */
    public static float length(String name) {
        BedrockClip clip = clips.get(name);
        return clip == null ? 0.0F : clip.length();
    }

    /**
     * Plays the unit's current shove, if one is in progress. {@code ageInTicks} supplies only the
     * fractional tick; the start time is the level clock, which is what the server stored.
     */
    public static void applyShove(ModelPart root, AbstractUnit unit, float ageInTicks) {
        int duration = PushSupport.ticks(unit.getEntityData().get(PushSupport.CLIP));
        if (duration <= 0 || unit.getVehicle() != null) return;
        float partial = ageInTicks - (float) Math.floor(ageInTicks);
        long start = unit.getEntityData().get(PushSupport.STARTED) & 0xFFFFFFFFL;
        float seconds = (unit.level().getGameTime() - start + partial) / 20.0F;
        if (seconds < 0.0F || seconds >= duration / 20.0F) return;
        String name = PushSupport.name(unit.getEntityData().get(PushSupport.CLIP));
        if (name != null) apply(root, name, seconds);
    }

    /**
     * Poses the rig at {@code seconds} into {@code name}. Bones the clip does not drive are left
     * as they are.
     */
    public static void apply(ModelPart fakeRoot, String name, float seconds) {
        BedrockClip clip = clips.get(name);
        if (clip == null || fakeRoot == null) return;
        ModelPart unit = fakeRoot.hasChild("unit") ? fakeRoot.getChild("unit") : null;
        for (String bone : BONES) {
            ModelPart part = resolve(fakeRoot, unit, bone);
            if (part == null) continue;
            float[] rot = clip.sample(bone, BedrockClip.Channel.ROTATION, seconds);
            float[] pos = clip.sample(bone, BedrockClip.Channel.POSITION, seconds);
            if (rot == null && pos == null) continue;
            part.resetPose();
            if (rot != null) {
                part.xRot += rot[0] * Mth.DEG_TO_RAD;
                part.yRot += rot[1] * Mth.DEG_TO_RAD;
                part.zRot += rot[2] * Mth.DEG_TO_RAD;
            }
            if (pos != null) {
                part.x += pos[0];
                part.y += -pos[1];
                part.z += pos[2];
            }
        }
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
            return parse(manager);
        }

        @Override
        protected void apply(Map<String, BedrockClip> parsed, ResourceManager manager, ProfilerFiller profiler) {
            clips = parsed;
        }
    }

    static Map<String, BedrockClip> parse(ResourceManager manager) {
        try {
            Resource resource = manager.getResource(RESOURCE).orElse(null);
            if (resource == null) {
                LOGGER.warn("Missing push clips {}", RESOURCE);
                return Map.of();
            }
            try (Reader reader = new InputStreamReader(resource.open(), StandardCharsets.UTF_8)) {
                return Map.copyOf(BedrockClip.parse(reader));
            }
        } catch (Exception ex) {
            LOGGER.error("Failed to load push clips {}", RESOURCE, ex);
            return Map.of();
        }
    }
}
