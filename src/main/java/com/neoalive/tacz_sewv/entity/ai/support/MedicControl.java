package com.neoalive.tacz_sewv.entity.ai.support;

import net.minecraft.network.syncher.EntityDataAccessor;
import net.minecraft.network.syncher.EntityDataSerializers;
import net.minecraft.network.syncher.SynchedEntityData;
import net.minecraft.world.entity.Entity;
import net.nekoyuni.SimpleEnemyMod.entity.unit.AbstractUnit;

import com.neoalive.tacz_sewv.bridge.IMedicTreat;
import com.neoalive.tacz_sewv.bridge.IPmcDowned;

/** Only aid to another unit has a healing timeline. Revives and self care share the treating flag. */
public final class MedicControl {
    public static final EntityDataAccessor<Long> HEAL_STARTED =
            SynchedEntityData.defineId(AbstractUnit.class, EntityDataSerializers.LONG);
    public static final EntityDataAccessor<Long> HEAL_STOPPED =
            SynchedEntityData.defineId(AbstractUnit.class, EntityDataSerializers.LONG);

    public static final int IN_TICKS = 12;
    public static final int OUT_TICKS = 11;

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

    public static boolean playingHeal(Entity unit) {
        if (!(unit instanceof IMedicTreat) || unit.getEntityData().get(HEAL_STARTED) < 0) return false;
        long stop = unit.getEntityData().get(HEAL_STOPPED);
        if (stop >= 0 && unit.level().getGameTime() >= stop + OUT_TICKS) return false;
        return unit.isAlive() && !unit.isPassenger()
                && !(unit instanceof IPmcDowned downed && downed.sewv$isDownedSynced())
                && unit.getEntityData().get(PushSupport.CLIP) == PushSupport.NONE
                && !unit.getEntityData().get(UnitHolster.THROWING_GRENADE);
    }
}
