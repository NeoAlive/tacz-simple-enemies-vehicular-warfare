package com.neoalive.tacz_sewv.entity.ai.support;

import net.minecraft.network.syncher.EntityDataAccessor;
import net.minecraft.network.syncher.EntityDataSerializers;
import net.minecraft.network.syncher.SynchedEntityData;
import net.minecraft.world.entity.Entity;
import net.nekoyuni.SimpleEnemyMod.entity.unit.AbstractUnit;
import org.joml.Vector3f;

/**
 * Synced timelines for the trench clips: a combat engineer digging ({@code digging_in/mid/out}) and
 * any unit climbing out of a two block trench ({@code trench_climb}). The server writes them, the
 * client poses from them. Tick lengths must match the animation files.
 */
public final class TrenchAnim {
    public static final EntityDataAccessor<Long> DIG_STARTED =
            SynchedEntityData.defineId(AbstractUnit.class, EntityDataSerializers.LONG);
    public static final EntityDataAccessor<Long> DIG_STOPPED =
            SynchedEntityData.defineId(AbstractUnit.class, EntityDataSerializers.LONG);
    public static final EntityDataAccessor<Long> CLIMB_STARTED =
            SynchedEntityData.defineId(AbstractUnit.class, EntityDataSerializers.LONG);
    /** Where the climb ends, which is where the unit already stands while the clip plays. */
    public static final EntityDataAccessor<Vector3f> CLIMB_POS =
            SynchedEntityData.defineId(AbstractUnit.class, EntityDataSerializers.VECTOR3);
    public static final EntityDataAccessor<Float> CLIMB_YAW =
            SynchedEntityData.defineId(AbstractUnit.class, EntityDataSerializers.FLOAT);

    public static final int DIG_IN_TICKS = 12;
    public static final int DIG_OUT_TICKS = 11;
    public static final int CLIMB_TICKS = 31;

    private TrenchAnim() {}

    public static void define(SynchedEntityData data) {
        data.define(DIG_STARTED, -1L);
        data.define(DIG_STOPPED, -1L);
        data.define(CLIMB_STARTED, -1L);
        data.define(CLIMB_POS, new Vector3f());
        data.define(CLIMB_YAW, 0.0F);
    }

    public static boolean digging(Entity unit) {
        if (!(unit instanceof AbstractUnit) || unit.getEntityData().get(DIG_STARTED) < 0) return false;
        long stop = unit.getEntityData().get(DIG_STOPPED);
        return unit.isAlive() && (stop < 0 || unit.level().getGameTime() < stop + DIG_OUT_TICKS);
    }

    public static boolean climbing(Entity unit) {
        if (!(unit instanceof AbstractUnit)) return false;
        long start = unit.getEntityData().get(CLIMB_STARTED);
        return start >= 0 && unit.isAlive() && unit.level().getGameTime() < start + CLIMB_TICKS;
    }

    public static boolean busy(Entity unit) {
        return digging(unit) || climbing(unit);
    }

    public static void startDig(AbstractUnit unit) {
        unit.getEntityData().set(DIG_STARTED, unit.level().getGameTime());
        unit.getEntityData().set(DIG_STOPPED, -1L);
    }

    /** Starts the out clip, no earlier than the end of the in clip. */
    public static void stopDig(AbstractUnit unit) {
        SynchedEntityData d = unit.getEntityData();
        if (d.get(DIG_STARTED) < 0 || d.get(DIG_STOPPED) >= 0) return;
        d.set(DIG_STOPPED, Math.max(unit.level().getGameTime(), d.get(DIG_STARTED) + DIG_IN_TICKS));
    }

    public static void clearDig(AbstractUnit unit) {
        unit.getEntityData().set(DIG_STARTED, -1L);
        unit.getEntityData().set(DIG_STOPPED, -1L);
    }

    public static void startClimb(AbstractUnit unit, Vector3f end, float yaw) {
        unit.getEntityData().set(CLIMB_POS, end);
        unit.getEntityData().set(CLIMB_YAW, yaw);
        unit.getEntityData().set(CLIMB_STARTED, unit.level().getGameTime());
    }
}
