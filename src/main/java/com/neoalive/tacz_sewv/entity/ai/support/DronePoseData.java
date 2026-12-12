package com.neoalive.tacz_sewv.entity.ai.support;

import javax.annotation.Nullable;

import com.tacz.guns.api.item.IGun;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.syncher.EntityDataAccessor;
import net.minecraft.network.syncher.SynchedEntityData;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.ItemStack;
import net.nekoyuni.SimpleEnemyMod.entity.unit.AbstractUnit;

import com.neoalive.tacz_sewv.entity.unit.RuEngineerEntity;
import com.neoalive.tacz_sewv.entity.unit.UsEngineerEntity;

/** The display copy stays available while the actual sidearm is stashed. */
public record DronePoseData(EntityDataAccessor<Long> started, EntityDataAccessor<ItemStack> sidearm) {
    public static final int IN_TICKS = 44;
    public static final int OUT_TICKS = 32;

    public void define(SynchedEntityData data) {
        data.define(started, Long.MIN_VALUE);
        data.define(sidearm, ItemStack.EMPTY);
    }

    @Nullable
    public static DronePoseData of(LivingEntity unit) {
        if (unit instanceof RuEngineerEntity) return RuEngineerEntity.DRONE_POSE;
        if (unit instanceof UsEngineerEntity) return UsEngineerEntity.DRONE_POSE;
        return null;
    }

    public void remember(AbstractUnit unit) {
        CompoundTag stash = unit.getPersistentData();
        boolean saved = stash.getBoolean(DroneControl.STASH_PRESENT);
        ItemStack main = saved ? ItemStack.of(stash.getCompound(DroneControl.STASH_MAIN)) : unit.getMainHandItem();
        ItemStack off = saved ? ItemStack.of(stash.getCompound(DroneControl.STASH_OFF)) : unit.getOffhandItem();
        ItemStack gun = IGun.getIGunOrNull(main) != null ? main : off;
        unit.getEntityData().set(sidearm, IGun.getIGunOrNull(gun) == null ? ItemStack.EMPTY : gun.copy());
    }

    public void transition(AbstractUnit unit, boolean entering) {
        long now = unit.level().getGameTime();
        long previous = unit.getEntityData().get(started);
        int duration = entering ? IN_TICKS : OUT_TICKS;
        int other = entering ? OUT_TICKS : IN_TICKS;
        // A lock change mid gesture reverses from the current pose.
        long elapsed = previous == Long.MIN_VALUE ? other : Math.min(other, Math.max(0, now - previous));
        unit.getEntityData().set(started, now - duration + Math.round((float) elapsed * duration / other));
        if (entering) remember(unit);
    }
}
