package com.neoalive.tacz_sewv.entity.ai.support;

import net.minecraft.network.syncher.EntityDataAccessor;
import net.minecraft.network.syncher.EntityDataSerializers;
import net.minecraft.network.syncher.SynchedEntityData;
import net.minecraft.world.entity.Entity;
import net.nekoyuni.SimpleEnemyMod.entity.unit.AbstractUnit;

import com.neoalive.tacz_sewv.bridge.IMedicTreat;
import com.neoalive.tacz_sewv.bridge.IPmcDowned;

/** Aid, including a medic treating itself, has a healing timeline. Revives only raise the flag. */
public final class MedicControl {
    public static final EntityDataAccessor<Long> HEAL_STARTED =
            SynchedEntityData.defineId(AbstractUnit.class, EntityDataSerializers.LONG);
    public static final EntityDataAccessor<Long> HEAL_STOPPED =
            SynchedEntityData.defineId(AbstractUnit.class, EntityDataSerializers.LONG);

    public static final int IN_TICKS = 12;
    public static final int OUT_TICKS = 11;
    /** Goal ticks the heal pose may go without a refresh before the timeline is dropped. */
    private static final int STALE_TICKS = 10;
    private static final String TOUCHED = "sewv:heal_touch";

    private MedicControl() {}

    public static boolean isTreating(Entity entity) {
        return entity instanceof IMedicTreat treat && treat.sewv$isTreating();
    }

    public static void healOther(AbstractUnit unit) {
        if (!(unit instanceof IMedicTreat treat)) return;
        SynchedEntityData data = unit.getEntityData();
        if (data.get(HEAL_STARTED) < 0 || data.get(HEAL_STOPPED) >= 0) {
            data.set(HEAL_STARTED, unit.level().getGameTime());
            data.set(HEAL_STOPPED, -1L);
        }
        treat.sewv$setTreating(true);
        unit.getPersistentData().putLong(TOUCHED, unit.level().getGameTime());
    }

    public static void setTreating(AbstractUnit unit, boolean treating) {
        if (!(unit instanceof IMedicTreat treat)) return;
        SynchedEntityData data = unit.getEntityData();
        if (treating) {
            data.set(HEAL_STARTED, -1L);
        } else if (data.get(HEAL_STARTED) >= 0 && data.get(HEAL_STOPPED) < 0) {
            // A single kit can finish the job before the reaching gesture ends.
            data.set(HEAL_STOPPED, Math.max(unit.level().getGameTime(), data.get(HEAL_STARTED) + IN_TICKS));
        }
        treat.sewv$setTreating(treating);
    }

    /** Drop the pose at once. Death never calls the goal's stop(). */
    public static void abort(AbstractUnit unit) {
        if (!(unit instanceof IMedicTreat treat)) return;
        SynchedEntityData data = unit.getEntityData();
        data.set(HEAL_STARTED, -1L);
        data.set(HEAL_STOPPED, -1L);
        treat.sewv$setTreating(false);
        unit.getPersistentData().remove(TOUCHED);
    }

    /**
     * Server tick: a dead or downed medic drops the pose, a heal whose goal stopped driving it
     * starts the out clip, and a finished out clip is cleared.
     */
    public static void tick(AbstractUnit unit) {
        if (unit.level().isClientSide || !(unit instanceof IMedicTreat)) return;
        if (!unit.isAlive() || unit.deathTime > 0
                || unit instanceof IPmcDowned downed && downed.sewv$isDowned()) {
            if (isTreating(unit) || unit.getEntityData().get(HEAL_STARTED) >= 0) abort(unit);
            return;
        }
        SynchedEntityData data = unit.getEntityData();
        long started = data.get(HEAL_STARTED);
        if (started < 0) return;
        long now = unit.level().getGameTime();
        long stopped = data.get(HEAL_STOPPED);
        if (stopped < 0) {
            long touched = unit.getPersistentData().getLong(TOUCHED);
            if (!isTreating(unit) || now - touched > STALE_TICKS) setTreating(unit, false);
            return;
        }
        if (now - stopped >= OUT_TICKS) {
            data.set(HEAL_STARTED, -1L);
            data.set(HEAL_STOPPED, -1L);
        }
    }

    public static boolean playingHeal(Entity unit) {
        if (!(unit instanceof IMedicTreat) || unit.getEntityData().get(HEAL_STARTED) < 0) return false;
        long stop = unit.getEntityData().get(HEAL_STOPPED);
        if (stop >= 0 && unit.level().getGameTime() >= stop + OUT_TICKS) return false;
        // An open timeline with the treating flag already down is a goal that never stopped.
        if (stop < 0 && !isTreating(unit)) return false;
        return unit.isAlive() && !unit.isPassenger()
                && !(unit instanceof IPmcDowned downed && downed.sewv$isDownedSynced())
                && unit.getEntityData().get(PushSupport.CLIP) == PushSupport.NONE
                && !unit.getEntityData().get(UnitHolster.THROWING_GRENADE);
    }
}
