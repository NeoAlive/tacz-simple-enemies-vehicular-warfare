package com.neoalive.tacz_sewv.mixin.client;

import javax.annotation.Nullable;

import com.atsuishio.superbwarfare.entity.vehicle.base.VehicleEntity;
import net.minecraft.client.model.HierarchicalModel;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.world.entity.AnimationState;
import net.minecraft.world.entity.Entity;
import net.nekoyuni.SimpleEnemyMod.entity.client.pmc_unit.PmcUnitModel;
import net.nekoyuni.SimpleEnemyMod.entity.client.ru_unit.RUunitModel;
import net.nekoyuni.SimpleEnemyMod.entity.client.us_unit.USunitModel;
import net.nekoyuni.SimpleEnemyMod.entity.unit.AbstractUnit;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import com.neoalive.tacz_sewv.bridge.IPmcDowned;
import com.neoalive.tacz_sewv.client.DownedPose;
import com.neoalive.tacz_sewv.client.DronePose;
import com.neoalive.tacz_sewv.client.GrenadeTossPose;
import com.neoalive.tacz_sewv.client.HealingPose;
import com.neoalive.tacz_sewv.client.IdlePose;
import com.neoalive.tacz_sewv.client.PushPose;
import com.neoalive.tacz_sewv.client.SandbagSeatPose;
import com.neoalive.tacz_sewv.client.TrenchPose;
import com.neoalive.tacz_sewv.client.UnitStancePose;
import com.neoalive.tacz_sewv.client.WallCoverPose;
import com.neoalive.tacz_sewv.entity.SandbagSeatEntity;
import com.neoalive.tacz_sewv.entity.ai.breach.BreachKick;
import com.neoalive.tacz_sewv.entity.ai.support.MedicControl;
import com.neoalive.tacz_sewv.entity.ai.support.TrenchAnim;
import com.neoalive.tacz_sewv.entity.ai.support.UnitHolster;
import com.neoalive.tacz_sewv.entity.ai.support.UnitStance;
import com.neoalive.tacz_sewv.entity.ai.support.WallCover;
import com.neoalive.tacz_sewv.entity.client.pmc_commander.PmcCommanderModel;

/**
 * Seat posing for SEM units: sandbag Bedrock pose, or vanilla riding legs on SBW vehicles.
 *
 * <p>SEM's unit models drive every limb from a {@code LayeredAnimationManager} inside
 * {@code setupAnim} and never consult {@code EntityModel.riding}. Sandbag pose and vehicle
 * sitting both apply at TAIL after that stack. Head and arms are left alone on sandbags so look
 * tracking and aiming stay unlocked.
 *
 * <p>No dismount cleanup here, unlike the player's {@code HumanoidModel} counterpart: SEM opens
 * every {@code setupAnim} with {@code root().getAllParts().forEach(ModelPart::resetPose)}, so a
 * seated bone's transform cannot survive into the next frame.
 *
 * <p>SEM's hurt clip early-returns before TAIL, which would wipe a kneeling/prone freeze for the
 * whole hurt window. The {@code isStarted} redirect answers false for that state alone while a
 * stance is active, so locomotion and the stance pose keep running.
 */
@Mixin({RUunitModel.class, USunitModel.class, PmcUnitModel.class, PmcCommanderModel.class})
public abstract class MixinUnitModelSeatPose {

    @Unique
    @Nullable
    private Entity tacz_sewv$animEntity;

    @Inject(method = "setupAnim", at = @At("HEAD"))
    private void tacz_sewv$rememberEntity(Entity entity, float limbSwing, float limbSwingAmount,
                                          float ageInTicks, float netHeadYaw, float headPitch, CallbackInfo ci) {
        this.tacz_sewv$animEntity = entity;
    }

    @Redirect(method = "setupAnim",
            at = @At(value = "INVOKE", target = "Lnet/minecraft/world/entity/AnimationState;isStarted()Z"))
    private boolean tacz_sewv$suppressHurtWhileStanced(AnimationState state) {
        Entity entity = this.tacz_sewv$animEntity;
        if (entity instanceof AbstractUnit unit
                && state == unit.hurtAnimationState
                && (UnitStance.kind(unit) != UnitStance.Kind.STAND || DownedPose.active(unit) || DronePose.active(unit)
                    || MedicControl.playingHeal(unit) || IdlePose.active(unit) || TrenchAnim.busy(unit) || WallCover.active(unit) || BreachKick.active(unit)
                    || UnitHolster.parachuting(unit))) {
            return false;
        }
        return state.isStarted();
    }

    @Inject(method = "setupAnim", at = @At("RETURN"))
    private void tacz_sewv$clearEntity(Entity entity, float limbSwing, float limbSwingAmount,
                                       float ageInTicks, float netHeadYaw, float headPitch, CallbackInfo ci) {
        this.tacz_sewv$animEntity = null;
    }

    @Inject(method = "setupAnim", at = @At("TAIL"))
    private void tacz_sewv$seatPose(Entity entity, float limbSwing, float limbSwingAmount,
                                    float ageInTicks, float netHeadYaw, float headPitch, CallbackInfo ci) {
        ModelPart root = ((HierarchicalModel<?>) (Object) this).root();
        if (!root.hasChild("unit")) return;
        ModelPart unit = root.getChild("unit");

        if (entity.getVehicle() instanceof SandbagSeatEntity) {
            SandbagSeatPose.applyToUnit(unit);
            return;
        }

        if (entity.getVehicle() instanceof VehicleEntity) {
            // Vanilla HumanoidModel's riding leg-bend.
            tacz_sewv$setLeg(unit, "rightLeg", -1.4137167F, 0.31415927F, 0.07853982F);
            tacz_sewv$setLeg(unit, "leftLeg", -1.4137167F, -0.31415927F, -0.07853982F);
            return;
        }

        if (entity instanceof AbstractUnit soldier) {
            if (UnitHolster.parachuting(soldier)) {
                UnitStancePose.parachute(root, soldier, ageInTicks, netHeadYaw);
                return;
            }
            if (!(soldier instanceof IPmcDowned downed && downed.sewv$isDownedSynced())) {
                byte state = UnitStance.state(soldier);
                String clip = UnitStance.clip(state);
                if (clip != null && UnitStance.footed(soldier)) {
                    float partial = ageInTicks - (float) Math.floor(ageInTicks);
                    float seconds = UnitStance.poseSeconds(soldier, partial);
                    UnitStancePose.apply(root, clip, seconds, UnitStancePose.armLock(state, clip, seconds));
                }
            }
            UnitStancePose.run(root, soldier, limbSwing, limbSwingAmount, ageInTicks, netHeadYaw, headPitch);
            DownedPose.apply(root, soldier, ageInTicks);
            DronePose.apply(root, soldier, ageInTicks);
            HealingPose.apply(root, soldier, ageInTicks, netHeadYaw);
            TrenchPose.apply(root, soldier, ageInTicks);
            IdlePose.apply(root, soldier, ageInTicks);
            WallCoverPose.apply(root, soldier, ageInTicks);
            PushPose.applyShove(root, soldier, ageInTicks);
            GrenadeTossPose.apply(root, soldier, ageInTicks);
            long kick = BreachKick.elapsed(soldier);
            if (kick >= 0) {
                UnitStancePose.apply(root, "breach_kick", (kick + ageInTicks - (float) Math.floor(ageInTicks)) / 20.0F);
            }
            // Last: an IA scene actor gets a player rest pose for IA to pose from.
            com.neoalive.tacz_sewv.compat.ia.IaClientCompat.poseBridge(soldier, root);
        }
    }

    @Unique
    private static void tacz_sewv$setLeg(ModelPart unit, String bone, float xRot, float yRot, float zRot) {
        if (!unit.hasChild(bone)) return;
        ModelPart leg = unit.getChild(bone);
        leg.xRot = xRot;
        leg.yRot = yRot;
        leg.zRot = zRot;
    }
}
