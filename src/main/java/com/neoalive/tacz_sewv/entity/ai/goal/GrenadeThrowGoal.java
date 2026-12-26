package com.neoalive.tacz_sewv.entity.ai.goal;

import java.util.EnumSet;

import com.atsuishio.superbwarfare.entity.vehicle.base.VehicleEntity;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.goal.Goal;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.nekoyuni.SimpleEnemyMod.entity.unit.AbstractUnit;

import com.neoalive.tacz_sewv.bridge.IPmcDowned;
import com.neoalive.tacz_sewv.entity.ai.support.GrenadeSupport;
import com.neoalive.tacz_sewv.entity.ai.support.MedicControl;
import com.neoalive.tacz_sewv.entity.ai.support.SmallArmsSupport;
import com.neoalive.tacz_sewv.entity.ai.support.SuppressOrders;
import com.neoalive.tacz_sewv.entity.ai.support.UnitHolster;
import com.neoalive.tacz_sewv.entity.ai.support.UnitStance;

/**
 * On-foot grenade toss, timed to the {@code grenade_toss} clip: reach for the pouch, pin at the
 * mouth, throw on {@link UnitHolster#TOSS_RELEASE_TICK}.
 *
 * <p>Claims MOVE and LOOK, so the unit stands still for the whole toss, and
 * {@code MixinRangedGunAttackGoal} keeps the rifle silent while {@link UnitHolster#THROWING_GRENADE}
 * is set. The rifle stays in hand. The grenade is only taken from the unit at the release, so an
 * aborted toss spends nothing. Priority 1, so a man fighting from cover ({@link CoverFightGoal}) can throw.
 */
public class GrenadeThrowGoal extends Goal {

    private final AbstractUnit unit;
    private String pendingId;
    private boolean thrown;

    public GrenadeThrowGoal(AbstractUnit unit) {
        this.unit = unit;
        this.setFlags(EnumSet.of(Flag.MOVE, Flag.LOOK));
    }

    @Override
    public boolean canUse() {
        if (this.unit.level().isClientSide()) return false;
        UnitHolster.sweepGrenadeStashIfStale(this.unit);
        if (GrenadeSupport.Cadence.forUnit(this.unit) == GrenadeSupport.Cadence.NONE) return false;

        if (this.unit.getVehicle() instanceof VehicleEntity) return false;
        if (this.unit.isPassenger()) return false;
        if (UnitHolster.parachuting(this.unit)) return false;
        if (UnitStance.inTrench(this.unit)) return false;
        if (SuppressOrders.preemptsRifle(this.unit)) return false;
        if (MedicControl.isTreating(this.unit)) return false;
        if (this.unit instanceof IPmcDowned downed && downed.sewv$isDownedSynced()) return false;
        LivingEntity target = this.unit.getTarget();
        if (target == null || !target.isAlive()) return false;
        if (GrenadeSupport.onCooldown(this.unit)) return false;
        if (UnitHolster.isThrowingGrenade(this.unit)) return false;
        if (SmallArmsSupport.holdsLauncher(this.unit)) return false;
        // Lifetime NBT ceilings: bail before LOS / pick when nothing left to throw.
        if (GrenadeSupport.allCapsExhausted(this.unit)) return false;
        if (!this.unit.getSensing().hasLineOfSight(target)) return false;

        String id = GrenadeSupport.pick(this.unit, target);
        if (id == null) return false;
        // Pick first so M18 vs armour uses the longer smoke band (no close-in required).
        if (!GrenadeSupport.inThrowRange(this.unit, target, id)) return false;
        return GrenadeSupport.permitThrow(this.unit);
    }

    @Override
    public boolean canContinueToUse() {
        if (this.thrown || this.pendingId == null) return false;
        if (this.unit.getVehicle() != null || UnitHolster.parachuting(this.unit)) return false;
        if (UnitStance.inTrench(this.unit)) return false;
        if (this.unit instanceof IPmcDowned downed && downed.sewv$isDownedSynced()) return false;
        LivingEntity target = this.unit.getTarget();
        if (target == null || !target.isAlive()) return false;
        return UnitHolster.tossElapsed(this.unit) >= 0;
    }

    @Override
    public void start() {
        this.thrown = false;
        this.pendingId = null;

        LivingEntity target = this.unit.getTarget();
        if (target == null) return;
        String id = GrenadeSupport.pick(this.unit, target);
        Item item = id == null ? null : GrenadeSupport.itemFor(id);
        if (item == null) return;

        this.pendingId = id;
        hold();
        UnitHolster.beginGrenadeThrow(this.unit, new ItemStack(item));
    }

    @Override
    public void stop() {
        UnitHolster.endGrenadeThrow(this.unit, this.thrown);
        this.pendingId = null;
        this.thrown = false;
    }

    @Override
    public boolean requiresUpdateEveryTick() {
        return true;
    }

    @Override
    public void tick() {
        LivingEntity target = this.unit.getTarget();
        if (target == null || this.pendingId == null || this.thrown) return;

        hold();
        this.unit.getLookControl().setLookAt(target, 30.0F, 30.0F);
        faceTarget(target);

        if (UnitHolster.tossElapsed(this.unit) < UnitHolster.TOSS_RELEASE_TICK) return;

        // Pin is out by now, but a grenade into a wall at arm's length is worse than none.
        if (!this.unit.getSensing().hasLineOfSight(target)) {
            this.pendingId = null;
            return;
        }
        if (!GrenadeSupport.takeForThrow(this.unit, this.pendingId).isEmpty()
                && GrenadeSupport.throwGrenade(this.unit, this.pendingId)) {
            GrenadeSupport.armCooldown(this.unit);
            this.thrown = true;
        } else {
            this.pendingId = null;
        }
    }

    private void hold() {
        this.unit.getNavigation().stop();
        this.unit.setSprinting(false);
        this.unit.setZza(0.0F);
        this.unit.setXxa(0.0F);
        this.unit.setSpeed(0.0F);
    }

    private void faceTarget(LivingEntity target) {
        double dx = target.getX() - this.unit.getX();
        double dz = target.getZ() - this.unit.getZ();
        double dy = target.getEyeY() - this.unit.getEyeY();
        double flat = Math.sqrt(dx * dx + dz * dz);

        float yaw = (float) (Mth.atan2(dz, dx) * Mth.RAD_TO_DEG) - 90.0F;
        float pitch = (float) (-(Mth.atan2(dy, flat) * Mth.RAD_TO_DEG));

        this.unit.setYRot(yaw);
        this.unit.yBodyRot = yaw;
        this.unit.yHeadRot = yaw;
        this.unit.setXRot(pitch);
    }
}
