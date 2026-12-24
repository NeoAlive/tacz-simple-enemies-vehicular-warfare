package com.neoalive.tacz_sewv.mixin;

import net.nekoyuni.SimpleEnemyMod.entity.ai.goals.PeekFromCoverGoal;
import net.nekoyuni.SimpleEnemyMod.entity.ai.goals.SeekCoverGoal;
import net.nekoyuni.SimpleEnemyMod.entity.ai.goals.TacticalInvestigateSoundGoal;
import net.nekoyuni.SimpleEnemyMod.entity.ai.goals.TacticalManeuverGoal;
import net.nekoyuni.SimpleEnemyMod.entity.unit.AbstractUnit;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import com.neoalive.tacz_sewv.entity.ai.goal.CoverFightGoal;
import com.neoalive.tacz_sewv.entity.ai.support.CoverHoldOrders;
import com.neoalive.tacz_sewv.entity.ai.support.FollowLeash;
import com.neoalive.tacz_sewv.entity.ai.support.VehicleCrew;
import com.neoalive.tacz_sewv.entity.ai.support.WallCover;

/**
 * SEM tactical MOVE goals (cover, peek, maneuver, sound-investigate) outrank or contend with
 * CommanderOrderGoal's follow (SeekCover is priority 2; follow is 3). Two cases must not let
 * them steal MOVE:
 * <ul>
 *   <li>crewing an SBW hull — drive / mortar / bail own locomotion;</li>
 *   <li>{@link FollowLeash#ownsMove} — FOLLOW/FORM/sweep glue, or MOVE still en route;
 *       HOLD and arrived MOVE still take local cover, through {@link CoverFightGoal}.</li>
 * </ul>
 * Seatless mortar crews are on foot beside the tube and are left alone unless sticks-to-leader.
 */
@Mixin({
        SeekCoverGoal.class,
        PeekFromCoverGoal.class,
        TacticalManeuverGoal.class,
        TacticalInvestigateSoundGoal.class
})
public abstract class MixinSemOnFootTacticalGoals {

    @Shadow(remap = false)
    @Final
    private AbstractUnit unit;

    @Inject(method = "canUse", at = @At("HEAD"), cancellable = true)
    private void tacz_sewv$blockCombatMove(CallbackInfoReturnable<Boolean> cir) {
        if (tacz_sewv$blocked() || tacz_sewv$ourCover()) cir.setReturnValue(false);
    }

    @Inject(method = "canContinueToUse", at = @At("HEAD"), cancellable = true)
    private void tacz_sewv$stopCombatMove(CallbackInfoReturnable<Boolean> cir) {
        if (tacz_sewv$blocked()) cir.setReturnValue(false);
    }

    /**
     * Cover is {@link CoverFightGoal}'s job, so SEM's peek never starts and its seek only where ours found nothing:
     * its evasion is what keeps men moving on open ground.
     */
    @Unique
    private boolean tacz_sewv$ourCover() {
        if ((Object) this instanceof PeekFromCoverGoal) return true;
        return (Object) this instanceof SeekCoverGoal
                && this.unit.level().getGameTime() >= WallCover.of(this.unit).openUntil;
    }

    /** A Cover and Hold order also keeps SEM from flanking off the ground it was given. */
    @Unique
    private boolean tacz_sewv$blocked() {
        if (VehicleCrew.suppressOnFootAi(this.unit) || FollowLeash.ownsMove(this.unit)) return true;
        return this.unit.getVehicle() == null && CoverHoldOrders.has(this.unit);
    }
}
