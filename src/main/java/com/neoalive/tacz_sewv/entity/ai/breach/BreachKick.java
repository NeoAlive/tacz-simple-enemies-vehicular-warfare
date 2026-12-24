package com.neoalive.tacz_sewv.entity.ai.breach;

import net.minecraft.network.syncher.EntityDataAccessor;
import net.minecraft.network.syncher.EntityDataSerializers;
import net.minecraft.network.syncher.SynchedEntityData;
import net.minecraft.world.entity.Entity;
import net.nekoyuni.SimpleEnemyMod.entity.unit.AbstractUnit;

/** Game time the unit's door kick started, synced for the client clip. */
public final class BreachKick {

    public static final EntityDataAccessor<Long> STARTED =
            SynchedEntityData.defineId(AbstractUnit.class, EntityDataSerializers.LONG);

    /** Length and boot strike of the {@code breach_kick} clip. */
    public static final int TICKS = 20;
    public static final int IMPACT = 9;

    private BreachKick() {}

    public static void start(AbstractUnit unit) {
        unit.getEntityData().set(STARTED, unit.level().getGameTime());
    }

    /** Ticks into the kick, -1 when not kicking. */
    public static long elapsed(AbstractUnit unit) {
        long started = unit.getEntityData().get(STARTED);
        long t = unit.level().getGameTime() - started;
        return started < 0 || t < 0 || t >= TICKS ? -1 : t;
    }

    public static boolean active(Entity entity) {
        return entity instanceof AbstractUnit unit && elapsed(unit) >= 0;
    }
}
