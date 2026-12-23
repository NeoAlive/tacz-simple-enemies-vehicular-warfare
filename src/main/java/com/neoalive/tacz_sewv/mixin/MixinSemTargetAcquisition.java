package com.neoalive.tacz_sewv.mixin;

import java.util.List;
import java.util.function.Predicate;

import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.ai.goal.target.NearestAttackableTargetGoal;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.AABB;
import net.nekoyuni.SimpleEnemyMod.entity.ai.goals.VerticalAwareTargetGoal;
import net.nekoyuni.SimpleEnemyMod.entity.unit.AbstractUnit;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import com.neoalive.tacz_sewv.entity.ai.sensor.UnitAcquisition;
import com.neoalive.tacz_sewv.entity.ai.sensor.UnitScanShare;

/**
 * SEM infantry notice targets over time instead of instantly. SEM's proactive scan
 * ({@code VerticalAwareTargetGoal.canUse}) writes the candidate into vanilla's
 * {@code NearestAttackableTargetGoal.target} and answers true; at RETURN this asks
 * {@link UnitAcquisition} whether the unit has had long enough to notice it, and answers false
 * until it has. The scan keeps re-running, so acquisition lands on the first scan after the delay.
 *
 * <p>Only this proactive path is gated. Retaliation, radio orders ({@code AttackSpecificTargetGoal}),
 * drone broadcasts and anything at point blank go straight through. Extends the vanilla parent so
 * {@code target} and {@code mob} are plain inherited fields. {@code require = 0}: without it, SEM's
 * instant acquisition is unchanged.
 */
@Mixin(VerticalAwareTargetGoal.class)
public abstract class MixinSemTargetAcquisition<T extends LivingEntity> extends NearestAttackableTargetGoal<T> {

    private MixinSemTargetAcquisition(Mob mob, Class<T> targetType, boolean mustSee) {
        super(mob, targetType, mustSee);
    }

    /**
     * A unit crewing an SBW hull is ranked by VehicleTargetScanGoal (the cylinder scan and the
     * priority stack). SEM's nearest-first scan would otherwise lock it first and hold the flag at
     * the same priority, so the stack could never re-rank it.
     */
    @Inject(method = "canUse", at = @At("HEAD"), cancellable = true, require = 0)
    private void tacz_sewv$crewsUseTheStack(CallbackInfoReturnable<Boolean> cir) {
        if (this.mob.getVehicle() instanceof com.atsuishio.superbwarfare.entity.vehicle.base.VehicleEntity) {
            cir.setReturnValue(false);
        }
    }

    /**
     * A unit's four or five scan goals walk the same box and differ only in the predicate, so they
     * share one gather ({@link UnitScanShare}). Same answer, filtered live.
     */
    @SuppressWarnings({"rawtypes", "unchecked"})
    @Redirect(method = "findNearestTacticalTarget", remap = false, require = 0,
            at = @At(value = "INVOKE", remap = true,
                    target = "Lnet/minecraft/world/level/Level;getEntitiesOfClass(Ljava/lang/Class;Lnet/minecraft/world/phys/AABB;Ljava/util/function/Predicate;)Ljava/util/List;"))
    private List tacz_sewv$sharedScan(Level level, Class cls, AABB box, Predicate predicate) {
        return UnitScanShare.candidates(this.mob, level, cls, box, predicate);
    }

    @Inject(method = "canUse", at = @At("RETURN"), cancellable = true, require = 0)
    private void tacz_sewv$noticeOverTime(CallbackInfoReturnable<Boolean> cir) {
        if (!cir.getReturnValueZ() || !(this.mob instanceof AbstractUnit unit) || this.target == null) return;
        if (com.neoalive.tacz_sewv.fob.FobSupport.refusesTarget(unit, this.target)
                || UnitAcquisition.denies(unit, this.target, unit.level().getGameTime())) {
            cir.setReturnValue(false);
        }
    }
}
