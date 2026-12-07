package com.neoalive.tacz_sewv.entity.ai.support;

import java.util.EnumSet;

import net.minecraft.world.entity.ai.goal.Goal;
import net.nekoyuni.SimpleEnemyMod.entity.unit.PmcUnitEntity;

import com.neoalive.tacz_sewv.bridge.IPmcDowned;
import com.neoalive.tacz_sewv.order.FireStance;

/**
 * A Cease Fire that lifts itself: a hold-fire {@link FireStance} with a game-time deadline in persistent NBT.
 * Orders do not touch it, like the stance itself; Free Fire or the deadline end it.
 */
public final class TimedCeaseFire {

    public static final String TAG = "sewv:timed_cease_fire";
    public static final int MIN_SECONDS = 10;
    public static final int MAX_SECONDS = 120;
    public static final int STEP_SECONDS = 10;

    private TimedCeaseFire() {}

    public static void write(PmcUnitEntity pmc, int seconds) {
        pmc.getPersistentData().putLong(TAG, pmc.level().getGameTime() + seconds * 20L);
    }

    public static boolean has(PmcUnitEntity pmc) {
        return pmc.getPersistentData().contains(TAG);
    }

    public static void clear(PmcUnitEntity pmc) {
        pmc.getPersistentData().remove(TAG);
    }

    static void expireIfDue(PmcUnitEntity pmc) {
        if (pmc.level().getGameTime() < pmc.getPersistentData().getLong(TAG)) return;
        clear(pmc);
        if (pmc instanceof IPmcDowned d && d.sewv$isDowned()) return;
        FireStance.set(pmc, false);
    }

    /** Flagless watcher; never runs. Checks the deadline and moves a stray CEASE_FIRE order onto the stance. */
    public static final class WatchGoal extends Goal {

        private final PmcUnitEntity unit;

        public WatchGoal(PmcUnitEntity unit) {
            this.unit = unit;
            this.setFlags(EnumSet.noneOf(Flag.class));
        }

        @Override
        public boolean canUse() {
            if (this.unit.level().isClientSide) return false;
            FireStance.migrate(this.unit);
            if (has(this.unit)) expireIfDue(this.unit);
            return false;
        }
    }
}
