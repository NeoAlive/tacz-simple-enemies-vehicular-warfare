package com.neoalive.tacz_sewv.compat.ia;

import java.util.ArrayList;
import java.util.List;

import com.kltyton.interactiveanimation.client.playback.ClientActor;
import com.kltyton.interactiveanimation.client.render.LegacyActorRenderer;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.client.model.geom.PartPose;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;

/**
 * Lets player-authored IA clips pose a SEM unit.
 *
 * <p>IA poses a bone as "initial pose plus clip", and SEM's initial pose is its bladed rifle stance (arms
 * up in the aim, body yawed 37 degrees, a 5 degree lean), so a player clip on it comes out aiming and
 * twisted. For the one draw in which IA renders a unit as a scene actor, this gives the six limbs a player
 * rest pose instead: no rotation, and the vanilla HumanoidModel pivots expressed in SEM's {@code unit}
 * space. It also straightens {@code fakeRoot} and {@code unit}, which player clips never key, by IA's
 * own blend weight so the scene eases in. IA's after-draw list puts SEM's initial poses back, so no other
 * unit sharing the model sees the swap. Only bone values on SEM's own parts change, nothing else.
 *
 * <p>Client only. Runs from setupAnim TAIL, which IA's renderer hook follows.
 */
final class IaPoseBridge {

    /** Vanilla HumanoidModel pivots, model space. */
    private static final String[] LIMBS = {"head", "body", "rightArm", "leftArm", "rightLeg", "leftLeg"};
    private static final float[][] PIVOTS = {
        {0.0F, 0.0F, 0.0F}, {0.0F, 0.0F, 0.0F},
        {-5.0F, 2.0F, 0.0F}, {5.0F, 2.0F, 0.0F},
        {-1.9F, 12.0F, 0.0F}, {1.9F, 12.0F, 0.0F}
    };

    private IaPoseBridge() {}

    static boolean isActor(Entity entity) {
        ClientActor actor = LegacyActorRenderer.current();
        return actor != null && actor.visual() == entity;
    }

    static void apply(Entity entity, ModelPart fakeRoot) {
        ClientActor actor = LegacyActorRenderer.current();
        if (actor == null || actor.visual() != entity || !fakeRoot.hasChild("unit")) return;
        ModelPart unit = fakeRoot.getChild("unit");
        PartPose rootRest = fakeRoot.getInitialPose();
        PartPose unitRest = unit.getInitialPose();
        float ox = rootRest.x + unitRest.x;
        float oy = rootRest.y + unitRest.y;
        float oz = rootRest.z + unitRest.z;

        float w = Mth.clamp(actor.boneBlendWeight(), 0.0F, 1.0F);
        straighten(fakeRoot, w);
        straighten(unit, w);

        List<Runnable> undo = new ArrayList<>(LIMBS.length);
        for (int i = 0; i < LIMBS.length; i++) {
            if (!unit.hasChild(LIMBS[i])) continue;
            ModelPart part = unit.getChild(LIMBS[i]);
            PartPose sem = part.getInitialPose();
            part.setInitialPose(PartPose.offset(PIVOTS[i][0] - ox, PIVOTS[i][1] - oy, PIVOTS[i][2] - oz));
            undo.add(() -> part.setInitialPose(sem));
        }
        LegacyActorRenderer.restoreAfterDraw(() -> undo.forEach(Runnable::run));
    }

    private static void straighten(ModelPart part, float w) {
        part.xRot = Mth.lerp(w, part.xRot, 0.0F);
        part.yRot = Mth.lerp(w, part.yRot, 0.0F);
        part.zRot = Mth.lerp(w, part.zRot, 0.0F);
    }
}
