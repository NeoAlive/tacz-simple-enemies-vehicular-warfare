package com.neoalive.tacz_sewv.entity.ai.support;

import java.util.EnumSet;

import net.minecraft.world.entity.ai.goal.Goal;
import net.nekoyuni.SimpleEnemyMod.entity.ai.orders.OrderType;
import net.nekoyuni.SimpleEnemyMod.entity.unit.PmcUnitEntity;

import com.neoalive.tacz_sewv.bridge.IPmcDowned;
import com.neoalive.tacz_sewv.order.FireStance;
import com.neoalive.tacz_sewv.order.OrderBatch;

/**
 * Cease Fire, Free Fire and Hold Position that lift themselves: a game-time deadline per kind in persistent NBT.
 * Cease and Free Fire end by flipping the {@link FireStance}; Hold hands the unit back idle if it is still holding.
 * A commander's automatic patrol or search (AUTO_TASK) ends only if the unit is still on that same task.
 */
public final class TimedOrders {

    public enum Kind {
        CEASE_FIRE("sewv:timed_cease_fire"),
        FREE_FIRE("sewv:timed_free_fire"),
        HOLD("sewv:timed_hold"),
        AUTO_TASK("sewv:timed_auto_task");

        final String tag;

        Kind(String tag) {
            this.tag = tag;
        }
    }

    public static final int MIN_SECONDS = 10;
    public static final int MAX_SECONDS = 120;
    public static final int STEP_SECONDS = 10;

    private static final String TAG_AUTO_BATCH = "sewv:auto_task_batch";

    private TimedOrders() {}

    /** Call right after the area task is set: its batch tells it apart from any order given later. */
    public static void writeAutoTask(PmcUnitEntity pmc, int seconds) {
        write(pmc, Kind.AUTO_TASK, seconds);
        pmc.getPersistentData().putLong(TAG_AUTO_BATCH, OrderBatch.of(pmc));
    }

    public static void write(PmcUnitEntity pmc, Kind kind, int seconds) {
        pmc.getPersistentData().putLong(kind.tag, pmc.level().getGameTime() + seconds * 20L);
    }

    public static boolean has(PmcUnitEntity pmc, Kind kind) {
        return pmc.getPersistentData().contains(kind.tag);
    }

    public static void clear(PmcUnitEntity pmc, Kind kind) {
        pmc.getPersistentData().remove(kind.tag);
    }

    public static void clearAll(PmcUnitEntity pmc) {
        for (Kind k : Kind.values()) clear(pmc, k);
    }

    static void expireIfDue(PmcUnitEntity pmc, Kind kind) {
        if (pmc.level().getGameTime() < pmc.getPersistentData().getLong(kind.tag)) return;
        clear(pmc, kind);
        if (pmc instanceof IPmcDowned d && d.sewv$isDowned()) return;
        switch (kind) {
            case CEASE_FIRE -> FireStance.set(pmc, false);
            case FREE_FIRE -> FireStance.set(pmc, true);
            case HOLD -> {
                if (pmc.getOrder() == OrderType.HOLD_POSITION) OrderStandDown.toIdle(pmc);
            }
            case AUTO_TASK -> {
                if (pmc.getPersistentData().getLong(TAG_AUTO_BATCH) == OrderBatch.of(pmc)) PatrolSupport.clear(pmc);
            }
        }
    }

    /** Flagless watcher; never runs. Checks the deadlines and moves a stray CEASE_FIRE order onto the stance. */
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
            for (Kind k : Kind.values()) {
                if (has(this.unit, k)) expireIfDue(this.unit, k);
            }
            return false;
        }
    }
}
