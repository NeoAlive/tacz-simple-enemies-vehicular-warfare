package com.neoalive.tacz_sewv.client;

import java.util.ArrayList;
import java.util.List;

import javax.annotation.Nullable;

import com.mojang.blaze3d.vertex.PoseStack;
import com.tacz.guns.api.item.IGun;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.item.ItemStack;
import net.nekoyuni.SimpleEnemyMod.entity.unit.AbstractUnit;

import com.neoalive.tacz_sewv.bridge.IPmcDowned;
import com.neoalive.tacz_sewv.client.fpas.BedrockClip;
import com.neoalive.tacz_sewv.entity.ai.support.DownedClips;
import com.neoalive.tacz_sewv.entity.ai.support.RoleKit;

/** Replays a PMC's fall, its time on the ground and its way back up, with the gun it dropped. */
public final class DownedPose {
    private static final float BLEND = 3.0F;
    /** The get up may start anywhere in the loop, so it takes a little longer to blend. */
    private static final float RISE_BLEND = 6.0F;

    private DownedPose() {}

    public static boolean active(Entity entity) {
        return entity instanceof IPmcDowned downed && downed.sewv$isDownedSynced();
    }

    private static List<IdlePose.Layer> layers(Entity unit, float partial) {
        List<IdlePose.Layer> out = new ArrayList<>(2);
        IPmcDowned downed = (IPmcDowned) unit;
        String prefix = DownedClips.prefix(downed.sewv$downedClip());
        BedrockClip in = UnitStancePose.clip(prefix + "_in");
        BedrockClip mid = UnitStancePose.clip(prefix + "_mid");
        BedrockClip rise = UnitStancePose.clip(prefix + "_out");
        if (in == null || mid == null || rise == null || mid.length() <= 0.0F) return out;

        long now = unit.level().getGameTime(), risen = downed.sewv$risenAt();
        float up = risen < 0 ? -1.0F : Math.max(0.0F, now - risen + partial);
        if (up < RISE_BLEND) {
            float t = Math.max(0.0F, (risen < 0 ? now + partial : risen) - downed.sewv$downedAt());
            float weight = IdlePose.smooth(t / BLEND);
            out.add(t < DownedClips.IN ? new IdlePose.Layer(in, t / 20.0F, weight)
                    : new IdlePose.Layer(mid, (t - DownedClips.IN) / 20.0F % mid.length(), weight));
        }
        if (up >= 0.0F) {
            float gone = IdlePose.smooth((up - DownedClips.OUT) / DownedClips.TAIL);
            out.add(new IdlePose.Layer(rise, Math.min(up, DownedClips.OUT) / 20.0F,
                    IdlePose.smooth(up / RISE_BLEND) * (1.0F - gone)));
        }
        return out;
    }

    /**
     * Poses the whole body and answers true once the clip owns it, so SEM's animation is skipped,
     * its hurt and death clips included. False while the pose still fades to or from SEM's own.
     */
    public static boolean replace(ModelPart root, Entity entity, float ageInTicks) {
        if (!active(entity)) return false;
        List<IdlePose.Layer> layers = layers(entity, ageInTicks - Mth.floor(ageInTicks));
        boolean dying = entity instanceof AbstractUnit unit && unit.isDeadOrDying();
        if (layers.isEmpty() || !dying && layers.get(0).weight() < 1.0F) return false;
        root.getAllParts().forEach(ModelPart::resetPose);
        for (IdlePose.Layer l : layers) UnitStancePose.blend(root, l.clip(), l.seconds(), l.weight());
        return true;
    }

    /** The fades {@link #replace} leaves over, on top of SEM's pose. */
    public static void apply(ModelPart root, AbstractUnit unit, float ageInTicks) {
        if (!active(unit)) return;
        for (IdlePose.Layer l : layers(unit, ageInTicks - Mth.floor(ageInTicks))) {
            UnitStancePose.blend(root, l.clip(), l.seconds(), l.weight());
        }
    }

    public static void renderGun(ModelPart root, AbstractUnit unit, PoseStack stack, MultiBufferSource buffer,
                                 int light, float partial) {
        ItemStack gun = unit.getMainHandItem();
        if (IGun.getIGunOrNull(gun) == null || !root.hasChild("unit")) return;
        @Nullable IdlePose.Layer layer = IdlePose.dominant(layers(unit, partial));
        if (layer == null) return;
        stack.pushPose();
        try {
            root.translateAndRotate(stack);
            root.getChild("unit").translateAndRotate(stack);
            IdleProps.drawGun(unit, stack, buffer, light, layer.clip(), layer.seconds(),
                    RoleKit.isPistol(gun) ? "sidearm" : "rifle", gun);
        } finally {
            stack.popPose();
        }
    }
}
