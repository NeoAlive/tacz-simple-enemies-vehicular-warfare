package com.neoalive.tacz_sewv.mixin;

import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.nekoyuni.SimpleEnemyMod.entity.unit.AbstractUnit;
import net.nekoyuni.SimpleEnemyMod.entity.unit.PmcUnitEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import com.neoalive.tacz_sewv.bridge.IDelayedFire;
import com.neoalive.tacz_sewv.bridge.IFireHesitation;
import com.neoalive.tacz_sewv.bridge.ILodUnit;
import com.neoalive.tacz_sewv.config.EasyModePlayerEvents;
import com.neoalive.tacz_sewv.entity.ai.breach.BreachKick;
import com.neoalive.tacz_sewv.entity.ai.core.VehicleTargeting;
import com.neoalive.tacz_sewv.entity.ai.plane.PlaneRoleFilter;
import com.neoalive.tacz_sewv.entity.ai.sensor.ContactBoard;
import com.neoalive.tacz_sewv.entity.ai.support.AutoFormation;
import com.neoalive.tacz_sewv.entity.ai.support.IdleAnim;
import com.neoalive.tacz_sewv.entity.ai.support.MedicControl;
import com.neoalive.tacz_sewv.entity.ai.support.PatrolSupport;
import com.neoalive.tacz_sewv.entity.ai.support.PushSupport;
import com.neoalive.tacz_sewv.entity.ai.support.SmallArmsSupport;
import com.neoalive.tacz_sewv.entity.ai.support.SupportRole;
import com.neoalive.tacz_sewv.entity.ai.support.TacticalRun;
import com.neoalive.tacz_sewv.entity.ai.support.TrenchAnim;
import com.neoalive.tacz_sewv.entity.ai.support.UnitHolster;
import com.neoalive.tacz_sewv.entity.ai.support.UnitLod;
import com.neoalive.tacz_sewv.entity.ai.support.UnitStance;
import com.neoalive.tacz_sewv.entity.ai.support.WallCover;
import com.neoalive.tacz_sewv.fob.FobSupport;
import com.neoalive.tacz_sewv.map.MapIdentity;
import com.neoalive.tacz_sewv.notify.HudNotify;
import com.neoalive.tacz_sewv.order.AttackOrderRestore;

/**
 * Hard friendly-fire gate, applied at the source. SEM's retaliation goal
 * (NoPlayerHurtByTargetGoal, priority 1) only refuses to retaliate against
 * players, so a unit clipped by an ally's stray shot — splash damage from a
 * crewed vehicle is the usual culprit — takes that ally as its target, and
 * every downstream system (drive goals, SBW's vehicle fire loop, SEM's rifle
 * goal) faithfully attacks it, cascading into a blue-on-blue firefight.
 *
 * <p>Cancelling the same-faction setTarget here means the friendly target
 * never exists at all, whatever tries to assign it: retaliation, vanilla
 * alertOthers propagation, or a player's ATTACK_THAT_TARGET order. Vanilla's
 * HurtByTargetGoal stamps its hurt-timestamp in start() regardless, so the
 * cancelled retaliation doesn't retry every tick — it stays dormant until the
 * unit is hurt again.
 *
 * <p>The same hook carries the <b>support roles</b> ({@link SupportRole}) for
 * the same reason: a unit holding a medical kit or a repair tool is not a
 * combatant, and the cheapest way to say so is that it never acquires a target
 * — every goal that fights, chases or drives at something reads getTarget().
 */
@Mixin(AbstractUnit.class)
public abstract class MixinAbstractUnit implements IDelayedFire, IFireHesitation, ILodUnit, TacticalRun.Holder, WallCover.Holder, UnitStance.Holder {

    @Unique
    private final UnitStance tacz_sewv$stance = new UnitStance();

    @Override
    public UnitStance sewv$stance() {
        return tacz_sewv$stance;
    }

    @Unique
    private final WallCover tacz_sewv$cover = new WallCover();

    @Override
    public WallCover sewv$cover() {
        return tacz_sewv$cover;
    }

    @Unique
    private final TacticalRun tacz_sewv$run = new TacticalRun();

    @Override
    public TacticalRun sewv$run() {
        return tacz_sewv$run;
    }

    // FireHesitation state: the target the clock was started for, and when it may fire.
    @Unique
    private int tacz_sewv$hesTargetId = -1;
    @Unique
    private long tacz_sewv$hesReadyAt;

    @Override
    public int sewv$getHesTargetId() {
        return this.tacz_sewv$hesTargetId;
    }

    @Override
    public void sewv$setHesTargetId(int id) {
        this.tacz_sewv$hesTargetId = id;
    }

    @Override
    public long sewv$getHesReadyAt() {
        return this.tacz_sewv$hesReadyAt;
    }

    @Override
    public void sewv$setHesReadyAt(long gameTime) {
        this.tacz_sewv$hesReadyAt = gameTime;
    }

    // UnitLod state: tier + when it was assigned, and the full-rate wake window.
    @Unique
    private byte tacz_sewv$lodTier;
    @Unique
    private long tacz_sewv$lodStamp;
    @Unique
    private long tacz_sewv$lodWakeUntil;
    @Unique
    private int tacz_sewv$lodWakeTargetId = -1;

    @Override
    public byte sewv$lodTier() {
        return this.tacz_sewv$lodTier;
    }

    @Override
    public long sewv$lodStamp() {
        return this.tacz_sewv$lodStamp;
    }

    @Override
    public void sewv$setLod(byte tier, long gameTime) {
        this.tacz_sewv$lodTier = tier;
        this.tacz_sewv$lodStamp = gameTime;
    }

    @Override
    public long sewv$lodWakeUntil() {
        return this.tacz_sewv$lodWakeUntil;
    }

    @Override
    public void sewv$setLodWakeUntil(long gameTime) {
        this.tacz_sewv$lodWakeUntil = gameTime;
    }

    @Override
    public int sewv$lodWakeTargetId() {
        return this.tacz_sewv$lodWakeTargetId;
    }

    @Override
    public void sewv$setLodWakeTargetId(int id) {
        this.tacz_sewv$lodWakeTargetId = id;
    }

    static {
        // SynchedEntityData IDs must be allocated parent-before-child. UnitHolster's
        // MANNING_MORTAR is defineId(AbstractUnit); if that class only loads on the first
        // defineSynchedData call, PmcUnitEntity (and RU/US) have already taken those id
        // numbers via their own static defineId — and every PMC construction then dies with
        // "Duplicate id value for 21!". Touching it here runs while AbstractUnit is loading,
        // before any subclass static fields.
        if (UnitHolster.MANNING_MORTAR == null) {
            throw new ExceptionInInitializerError("UnitHolster.MANNING_MORTAR");
        }
        if (UnitHolster.THROWING_GRENADE == null || UnitHolster.GRENADE_ITEM == null
                || UnitHolster.GRENADE_STARTED == null) {
            throw new ExceptionInInitializerError("UnitHolster.THROWING_GRENADE");
        }
        if (MedicControl.HEAL_STARTED == null || MedicControl.HEAL_STOPPED == null) {
            throw new ExceptionInInitializerError("MedicControl");
        }
        if (PushSupport.CLIP == null || PushSupport.STARTED == null) {
            throw new ExceptionInInitializerError("PushSupport");
        }
        if (UnitStance.STATE == null || UnitStance.STARTED == null) {
            throw new ExceptionInInitializerError("UnitStance");
        }
        if (IdleAnim.CLIP == null || IdleAnim.STARTED == null || IdleAnim.STOPPED == null || IdleAnim.EXIT == null) {
            throw new ExceptionInInitializerError("IdleAnim");
        }
        if (BreachKick.STARTED == null) throw new ExceptionInInitializerError("BreachKick");
        if (WallCover.START == null) throw new ExceptionInInitializerError("WallCover");
        if (TrenchAnim.DIG_STARTED == null || TrenchAnim.CLIMB_YAW == null) {
            throw new ExceptionInInitializerError("TrenchAnim");
        }
    }

    // tick is vanilla's (SEM overrides it), so remapped like setTarget below.
    @Inject(method = "tick", at = @At("HEAD"))
    private void tacz_sewv$restoreAttackOrder(CallbackInfo ci) {
        if ((Object) this instanceof PmcUnitEntity pmc) AttackOrderRestore.tick(pmc);
    }

    @Inject(method = "tick", at = @At("HEAD"))
    private void tacz_sewv$stanceBody(CallbackInfo ci) {
        UnitStance.applyBody((AbstractUnit) (Object) this);
    }

    @Inject(method = "tick", at = @At("TAIL"))
    private void tacz_sewv$onTickTail(CallbackInfo ci) {
        AbstractUnit unit = (AbstractUnit) (Object) this;
        PushSupport.tryPush(unit);
        this.tacz_sewv$run.tick(unit);
        this.tacz_sewv$run.faceCourse(unit);
        tacz_sewv$cover.tick(unit);
        UnitStance.tick(unit);
        IdleAnim.tick(unit);
        MedicControl.tick(unit);
    }

    @Inject(method = "defineSynchedData", at = @At("TAIL"))
    private void tacz_sewv$defineManningMortar(CallbackInfo ci) {
        Entity self = (Entity) (Object) this;
        self.getEntityData().define(UnitHolster.MANNING_MORTAR, false);
        self.getEntityData().define(UnitHolster.THROWING_GRENADE, false);
        self.getEntityData().define(UnitHolster.GRENADE_ITEM, ItemStack.EMPTY);
        self.getEntityData().define(UnitHolster.GRENADE_STARTED, 0);
        self.getEntityData().define(MedicControl.HEAL_STARTED, -1L);
        self.getEntityData().define(MedicControl.HEAL_STOPPED, -1L);
        self.getEntityData().define(PushSupport.CLIP, PushSupport.NONE);
        self.getEntityData().define(PushSupport.STARTED, 0);
        self.getEntityData().define(UnitStance.STATE, UnitStance.STANDING);
        self.getEntityData().define(UnitStance.STARTED, 0);
        IdleAnim.define(self.getEntityData());
        WallCover.define(self.getEntityData());
        self.getEntityData().define(BreachKick.STARTED, -1L);
        TrenchAnim.define(self.getEntityData());
    }

    /** The target held before this setTarget call, for the rising edge at TAIL. */
    @Unique
    private LivingEntity tacz_sewv$prevTarget;

    @Inject(method = "setTarget", at = @At("HEAD"))
    private void tacz_sewv$stashTarget(LivingEntity target, CallbackInfo ci) {
        this.tacz_sewv$prevTarget = ((AbstractUnit) (Object) this).getTarget();
    }

    /** A new target, not SEM re-asserting the old one: auto formation reads the enemy kind off it. */
    @Inject(method = "setTarget", at = @At("TAIL"))
    private void tacz_sewv$autoFormation(LivingEntity target, CallbackInfo ci) {
        LivingEntity prev = this.tacz_sewv$prevTarget;
        this.tacz_sewv$prevTarget = null;
        if (target == null || target == prev) return;
        if (!((Object) this instanceof PmcUnitEntity pmc) || pmc.level().isClientSide()) return;
        if (pmc.getTarget() != target) return; // HEAD veto cancelled it
        AutoFormation.onContact(pmc, target);
        com.neoalive.tacz_sewv.entity.ai.command.commander.CommanderEvents.contact(pmc);
    }

    // setTarget is a vanilla Mob method SEM overrides, so the target is remapped
    // (unlike the remap=false mod-declared methods elsewhere in this package).
    @Inject(method = "setTarget", at = @At("HEAD"), cancellable = true)
    private void tacz_sewv$blockFriendlyTarget(LivingEntity target, CallbackInfo ci) {
        // Never veto CLEARING a target. The veto's whole job is to stop a unit ACQUIRING one it
        // shouldn't; setTarget(null) is the opposite — it releases whatever was held — and
        // cancelling it would freeze a dead/stale target on the unit. SupportRole.refusesTarget
        // returns true for null (a medic refuses everything; an engineer refuses null), so without
        // this guard a PMC that became a medic/engineer mid-combat could never shed its target and
        // would sit neither fighting nor supporting. isFriendly/isMedic already pass a null through.
        if (target == null) return;
        AbstractUnit self = (AbstractUnit) (Object) this;

        // Easy Mode respawn grace, at the source so it covers on-foot infantry too (every SEM scan
        // funnels through here); a unit the player has just hurt may still answer.
        if (target instanceof Player player && EasyModePlayerEvents.refusesPlayer(self, player)) {
            ci.cancel();
            return;
        }

        // Airplane Mode filter. An explicit attack order on this very target still wins.
        if (PlaneRoleFilter.rejects(self, target) && !tacz_sewv$orderedOnto(self, target)) {
            ci.cancel();
            return;
        }

        if (FobSupport.refusesTarget(self, target)) {
            ci.cancel();
            return;
        }

        boolean diplEnemy = VehicleTargeting.isDiplomacyEnemy(self, target);
        boolean sameClassFriendly = VehicleTargeting.isFriendly(self, target);
        boolean medic = VehicleTargeting.isMedic(target);
        boolean supportRefuse = SupportRole.refusesTarget(self, target);

        // Stage 4 ENEMY pairs must reach setTarget even when SEM class says "same faction" (PMC↔PMC).
        if (diplEnemy) {
            if (!VehicleTargeting.categoryAllowed(self, target)) {
                ci.cancel();
            }
            return;
        }
        // Same-faction friends and medics (neutral to everyone) are never taken as a target.
        if (sameClassFriendly || medic) {
            ci.cancel();
            return;
        }
        // An anti-tank launcher only ever points at armour: a crewed hull whose engine type is
        // declared. Vetoing here keeps SEM's own scans, retaliation and player orders from ever
        // handing a gunner an infantry target its tube cannot answer — see SmallArmsSupport.
        if (SmallArmsSupport.refusesTarget(self, target)) {
            ci.cancel();
            return;
        }
        // ...and a unit whose own hands say it is not here to fight refuses the target outright.
        if (supportRefuse) {
            ci.cancel();
            return;
        }
        // Sweep / patrol / S&D: refuse locks outside the ordered ground so SEM's infantry scan
        // (and any other setTarget path) cannot pin a distant mob and stall Sweep & Advance quiet.
        if (self instanceof PmcUnitEntity pmc && PatrolSupport.refusesOutOfAreaTarget(pmc, target)) {
            ci.cancel();
            return;
        }
        if (!VehicleTargeting.categoryAllowed(self, target)) {
            ci.cancel();
        }
    }

    @Unique
    private static boolean tacz_sewv$orderedOnto(AbstractUnit self, LivingEntity target) {
        return self instanceof PmcUnitEntity pmc
                && pmc.getOrder() == net.nekoyuni.SimpleEnemyMod.entity.ai.orders.OrderType.ATTACK_THAT_TARGET
                && pmc.getAttackTargetId() == target.getId();
    }

    /**
     * After vetoes: every accepted lock, of any unit type, goes on the faction contact board. One hook
     * covers infantry, crews, radio orders and delegation, so no unit type needs its own publisher.
     * Map fog-of-war sticky ID rides the same rising edge — next marker sync rewrites Kind.
     */
    @Inject(method = "setTarget", at = @At("TAIL"))
    private void tacz_sewv$publishContact(LivingEntity target, CallbackInfo ci) {
        if (target == null) return;
        AbstractUnit self = (AbstractUnit) (Object) this;
        if (self.level().isClientSide() || self.getTarget() != target) return; // HEAD veto cancelled it
        ContactBoard.onTargetAcquired(self, target);
        ContactBoard.relayIfvContact(self, target);
        MapIdentity.onTargetAcquired(self, target);
        UnitLod.onTargetAcquired(self, target);
    }

    /** After vetoes: owned PMC acquired a live hostile — rising-edge toast with cooldown. */
    @Inject(method = "setTarget", at = @At("TAIL"))
    private void tacz_sewv$notifyEngage(LivingEntity target, CallbackInfo ci) {
        if (target == null) return;
        AbstractUnit self = (AbstractUnit) (Object) this;
        if (!(self instanceof PmcUnitEntity pmc)) return;
        if (self.level().isClientSide()) return;
        if (self.getTarget() != target) return; // HEAD veto cancelled the assign
        HudNotify.pmcEngaging(pmc, target);
    }
}
