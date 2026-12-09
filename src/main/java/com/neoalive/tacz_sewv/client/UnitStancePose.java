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

/** Additive SEM kneel and prone clips exported from {@code tools/sem_unit_dummy.bbmodel}. */
public final class UnitStancePose {

    private static final Logger LOGGER = LogUtils.getLogger();
    private static final ResourceLocation RESOURCE =
            new ResourceLocation(TaczSewv.MODID, "animations/stance.animation.json");
    private static final String[] BONES = {
            "fakeRoot", "unit", "head", "body", "rightArm", "leftArm", "rightLeg", "leftLeg"};

    private static volatile Map<String, BedrockClip> clips = Map.of();

    private UnitStancePose() {}

    public static void apply(ModelPart fakeRoot, String name, float seconds) {
        BedrockClip clip = clips.get(name);
        if (clip == null) return;
        ModelPart unit = fakeRoot.hasChild("unit") ? fakeRoot.getChild("unit") : null;
        for (String bone : BONES) {
            ModelPart part = resolve(fakeRoot, unit, bone);
            if (part == null) continue;
            float[] rot = clip.sample(bone, BedrockClip.Channel.ROTATION, seconds);
            float[] pos = clip.sample(bone, BedrockClip.Channel.POSITION, seconds);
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
