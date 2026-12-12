package com.neoalive.tacz_sewv.client;

import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.util.Mth;
import net.nekoyuni.SimpleEnemyMod.entity.unit.AbstractUnit;

import com.neoalive.tacz_sewv.client.fpas.BedrockClip;
import com.neoalive.tacz_sewv.entity.ai.support.MedicControl;

/** The medic braces with one hand and works across the patient with the other. */
public final class HealingPose {
    private HealingPose() {}

    public static void apply(ModelPart root, AbstractUnit unit, float ageInTicks, float netHeadYaw) {
        if (!MedicControl.playingHeal(unit)) return;
        BedrockClip in = UnitStancePose.clip("healing_in");
        BedrockClip mid = UnitStancePose.clip("healing_mid");
        BedrockClip out = UnitStancePose.clip("healing_out");
        if (in == null || mid == null || out == null || mid.length() <= 0) return;

        long now = unit.level().getGameTime();
        long started = unit.getEntityData().get(MedicControl.HEAL_STARTED);
        long stopped = unit.getEntityData().get(MedicControl.HEAL_STOPPED);
        float partial = ageInTicks - (float) Math.floor(ageInTicks);
        float elapsed = Math.max(0, now - started + partial);
        float exit = stopped < 0 ? -1 : now - stopped + partial;
        float weight = smooth(elapsed / 4) * smooth((MedicControl.OUT_TICKS - exit) / 4);
        if (elapsed < MedicControl.IN_TICKS) {
            UnitStancePose.blend(root, in, elapsed / 20, weight);
        } else {
            // Freeze the exact loop sample on release and blend into the withdrawal.
            if (exit < 3) {
                float loop = (elapsed - MedicControl.IN_TICKS - Math.max(0, exit)) / 20;
                UnitStancePose.blend(root, mid, loop % mid.length(), 1);
            }
            if (exit >= 0) UnitStancePose.blend(root, out, exit / 20, weight * smooth(exit / 3));
        }
        root.getChild("unit").yRot += Mth.clamp(netHeadYaw, -65, 65) * Mth.DEG_TO_RAD * weight;
    }

    private static float smooth(float t) {
        t = Mth.clamp(t, 0, 1);
        return t * t * (3 - 2 * t);
    }
}
