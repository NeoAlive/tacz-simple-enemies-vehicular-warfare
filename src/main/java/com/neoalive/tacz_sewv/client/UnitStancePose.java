package com.neoalive.tacz_sewv.client;

import java.io.InputStreamReader;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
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
import com.neoalive.tacz_sewv.entity.ai.support.RoleKit;
import com.neoalive.tacz_sewv.entity.ai.support.TacticalRun;
import com.neoalive.tacz_sewv.entity.ai.support.UnitStance;

/** Additive SEM kneel and prone clips exported from {@code tools/sem_unit_dummy.bbmodel}. */
public final class UnitStancePose {

    private static final Logger LOGGER = LogUtils.getLogger();
    private static final ResourceLocation RESOURCE =
            new ResourceLocation(TaczSewv.MODID, "animations/stance.animation.json");
    private static final ResourceLocation DRONE =
            new ResourceLocation(TaczSewv.MODID, "animations/drone.animation.json");
    private static final ResourceLocation HEALING =
            new ResourceLocation(TaczSewv.MODID, "animations/healing.animation.json");
    private static final ResourceLocation RUN =
            new ResourceLocation(TaczSewv.MODID, "animations/run.animation.json");
    private static final ResourceLocation IDLE =
            new ResourceLocation(TaczSewv.MODID, "animations/idle.animation.json");
    private static final ResourceLocation DIGGING =
            new ResourceLocation(TaczSewv.MODID, "animations/digging.animation.json");
    private static final ResourceLocation WALL_COVER =
            new ResourceLocation(TaczSewv.MODID, "animations/wall_cover.animation.json");
    private static final ResourceLocation TRENCH_CLIMB =
            new ResourceLocation(TaczSewv.MODID, "animations/trench_climb.animation.json");
    private static final ResourceLocation COMMANDER =
            new ResourceLocation(TaczSewv.MODID, "animations/commander.animation.json");
    private static final ResourceLocation CAMP =
            new ResourceLocation(TaczSewv.MODID, "animations/camp.animation.json");
    private static final ResourceLocation DOWNED =
            new ResourceLocation(TaczSewv.MODID, "animations/downed.animation.json");
    private static final ResourceLocation BREACH =
            new ResourceLocation(TaczSewv.MODID, "animations/breach.animation.json");
    private static final ResourceLocation DOOR =
            new ResourceLocation(TaczSewv.MODID, "animations/door.animation.json");
    private static final ResourceLocation PARACHUTE =
            new ResourceLocation(TaczSewv.MODID, "animations/parachute.animation.json");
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
        apply(fakeRoot, clips.get(name), seconds, armLock, false);
    }

    /** The whole body from the parachute loop. The canopy turns with the head, so the body does too. */
    public static void parachute(ModelPart root, AbstractUnit unit, float ageInTicks, float netHeadYaw) {
        BedrockClip clip = clips.get("parachute");
        if (clip == null || clip.length() <= 0.0F) return;
        blend(root, clip, (ageInTicks / 20.0F + unit.getId() * 0.37F) % clip.length(), 1.0F);
        root.getChild("unit").yRot += netHeadYaw * Mth.DEG_TO_RAD;
    }

    public static void run(ModelPart root, AbstractUnit unit, float swing, float amount,
                           float age, float yaw, float pitch) {
        float weight = TacticalRun.of(unit).weight(age - Mth.floor(age))
                * Mth.clamp((amount - 0.05F) * 2.0F, 0.0F, 1.0F);
        if (weight <= 0.0F || !TacticalRun.allowed(unit)) return;
        BedrockClip clip = clips.get(RoleKit.isPistol(unit.getMainHandItem()) ? "run_pistol" : "run_rifle");
        if (clip == null || clip.length() <= 0.0F) return;

        // WalkAnimationState advances up to one unit per tick.
        float cycle = swing / (20.0F * clip.length());
        blend(root, clip, (cycle - Mth.floor(cycle)) * clip.length(), weight);
        ModelPart head = root.getChild("unit").getChild("head");
        head.yRot += Mth.clamp(yaw, -65.0F, 65.0F) * Mth.DEG_TO_RAD * weight;
        head.xRot += Mth.clamp(pitch, -35.0F, 35.0F) * Mth.DEG_TO_RAD * weight;
    }

    static BedrockClip clip(String name) {
        return clips.get(name);
    }

    static BedrockClip droneClip(boolean entering) {
        return clips.get(entering ? "drone_in" : "drone_out");
    }

    static void apply(ModelPart fakeRoot, BedrockClip clip, float seconds, float weight, boolean fullBody) {
        apply(fakeRoot, clip, seconds, weight, fullBody, 1.0F);
    }

    static void blend(ModelPart root, BedrockClip clip, float seconds, float weight) {
        apply(root, clip, seconds, weight, true, weight);
    }

    /** Upper body from the clip, {@code legs} of the lower body, and the head added to SEM's look. */
    static void overlay(ModelPart root, BedrockClip clip, float seconds, float weight, float legs, float head) {
        ModelPart unit = root.getChild("unit");
        bone(unit, clip, "unit", seconds, legs, legs);
        bone(unit.getChild("rightLeg"), clip, "rightLeg", seconds, legs, legs);
        bone(unit.getChild("leftLeg"), clip, "leftLeg", seconds, legs, legs);
        bone(unit.getChild("body"), clip, "body", seconds, weight, weight);
        bone(unit.getChild("rightArm"), clip, "rightArm", seconds, weight, weight);
        bone(unit.getChild("leftArm"), clip, "leftArm", seconds, weight, weight);
        bone(unit.getChild("head"), clip, "head", seconds, 0.0F, head);
    }

    private static void apply(ModelPart fakeRoot, BedrockClip clip, float seconds, float weight,
                              boolean fullBody, float scale) {
        if (clip == null) return;
        ModelPart unit = fakeRoot.hasChild("unit") ? fakeRoot.getChild("unit") : null;
        for (String bone : BONES) {
            ModelPart part = resolve(fakeRoot, unit, bone);
            if (part == null) continue;
            boolean arm = "rightArm".equals(bone) || "leftArm".equals(bone);
            bone(part, clip, bone, seconds, fullBody || arm ? weight : 0.0F, scale);
        }
    }

    /** Pulls a part to its bind by {@code bind}, then adds the clip's keys by {@code scale}. */
    static void bone(ModelPart part, BedrockClip clip, String bone, float seconds, float bind, float scale) {
        float[] rot = clip.sample(bone, BedrockClip.Channel.ROTATION, seconds);
        float[] pos = clip.sample(bone, BedrockClip.Channel.POSITION, seconds);
        if (bind > 0.0F) {
            float x = part.xRot, y = part.yRot, z = part.zRot;
            float px = part.x, py = part.y, pz = part.z;
            part.resetPose();
            part.xRot = Mth.lerp(bind, x, part.xRot);
            part.yRot = Mth.lerp(bind, y, part.yRot);
            part.zRot = Mth.lerp(bind, z, part.zRot);
            part.x = Mth.lerp(bind, px, part.x);
            part.y = Mth.lerp(bind, py, part.y);
            part.z = Mth.lerp(bind, pz, part.z);
        }
        if (rot != null) {
            part.xRot += rot[0] * Mth.DEG_TO_RAD * scale;
            part.yRot += rot[1] * Mth.DEG_TO_RAD * scale;
            part.zRot += rot[2] * Mth.DEG_TO_RAD * scale;
        }
        if (pos != null) {
            part.x += pos[0] * scale;
            part.y -= pos[1] * scale;
            part.z += pos[2] * scale;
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
            Map<String, BedrockClip> result = new HashMap<>();
            result.putAll(read(manager, RESOURCE));
            result.putAll(read(manager, DRONE));
            result.putAll(read(manager, HEALING));
            result.putAll(read(manager, RUN));
            result.putAll(read(manager, IDLE));
            result.putAll(read(manager, COMMANDER));
            result.putAll(read(manager, CAMP));
            result.putAll(read(manager, DOWNED));
            result.putAll(read(manager, BREACH));
            result.putAll(read(manager, DOOR));
            result.putAll(read(manager, PARACHUTE));
            result.putAll(read(manager, DIGGING));
            result.putAll(read(manager, TRENCH_CLIMB));
            result.putAll(read(manager, WALL_COVER));
            return Map.copyOf(result);
        }

        private Map<String, BedrockClip> read(ResourceManager manager, ResourceLocation location) {
            try {
                Resource resource = manager.getResource(location).orElse(null);
                if (resource == null) {
                    LOGGER.warn("Missing stance clips {}", location);
                    return Map.of();
                }
                try (Reader reader = new InputStreamReader(resource.open(), StandardCharsets.UTF_8)) {
                    return BedrockClip.parse(reader);
                }
            } catch (Exception ex) {
                LOGGER.error("Failed to load stance clips {}", location, ex);
                return Map.of();
            }
        }

        @Override
        protected void apply(Map<String, BedrockClip> parsed, ResourceManager manager, ProfilerFiller profiler) {
            clips = parsed;
        }
    }
}
