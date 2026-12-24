package com.neoalive.tacz_sewv.entity.ai.support;

import java.util.HashMap;
import java.util.Map;
import java.util.WeakHashMap;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.syncher.EntityDataAccessor;
import net.minecraft.network.syncher.EntityDataSerializers;
import net.minecraft.network.syncher.SynchedEntityData;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.level.Level;
import net.nekoyuni.SimpleEnemyMod.entity.unit.AbstractUnit;

import com.neoalive.tacz_sewv.entity.ai.cover.FootCover;
import com.neoalive.tacz_sewv.util.LoadedTerrain;

/** Who holds which cover cell, and the back to the wall pose. The cover goals decide, this only carries it out. */
public final class WallCover {
    public static final int IN = 9;
    public static final int OUT = 7;
    public static final EntityDataAccessor<Long> START =
            SynchedEntityData.defineId(AbstractUnit.class, EntityDataSerializers.LONG);
    public static final EntityDataAccessor<Long> STOP =
            SynchedEntityData.defineId(AbstractUnit.class, EntityDataSerializers.LONG);
    public static final EntityDataAccessor<Direction> WALL =
            SynchedEntityData.defineId(AbstractUnit.class, EntityDataSerializers.DIRECTION);
    public static final EntityDataAccessor<BlockPos> SPOT =
            SynchedEntityData.defineId(AbstractUnit.class, EntityDataSerializers.BLOCK_POS);

    private static final Map<Level, Map<BlockPos, Integer>> CLAIMS = new WeakHashMap<>();

    private BlockPos claimed;
    /** CoverFightGoal is running, so SEM's tactical manager stays out of it. */
    public boolean fighting;
    /** Until then our search found nothing here, so SEM's own cover and evasion moves may run. */
    public long openUntil;

    public interface Holder {
        WallCover sewv$cover();
    }

    public static WallCover of(AbstractUnit unit) {
        return ((Holder) unit).sewv$cover();
    }

    public static boolean reserved(AbstractUnit unit, BlockPos spot) {
        Map<BlockPos, Integer> claims = CLAIMS.get(unit.level());
        if (claims == null) return false;
        Integer owner = claims.get(spot);
        return owner != null && owner != unit.getId()
                && unit.level().getEntity(owner) instanceof AbstractUnit other && other.isAlive() && !other.isPassenger();
    }

    public boolean claim(AbstractUnit unit, BlockPos spot) {
        if (spot.equals(claimed)) return true;
        if (reserved(unit, spot)) return false;
        release(unit);
        claimed = spot.immutable();
        CLAIMS.computeIfAbsent(unit.level(), l -> new HashMap<>()).put(claimed, unit.getId());
        return true;
    }

    public void release(AbstractUnit unit) {
        if (claimed == null) return;
        Map<BlockPos, Integer> claims = CLAIMS.get(unit.level());
        if (claims != null) claims.remove(claimed, unit.getId());
        claimed = null;
    }

    public static void define(SynchedEntityData data) {
        data.define(START, -1L);
        data.define(STOP, -1L);
        data.define(WALL, Direction.NORTH);
        data.define(SPOT, BlockPos.ZERO);
    }

    public static boolean active(AbstractUnit unit) {
        SynchedEntityData data = unit.getEntityData();
        if (data.get(START) < 0 || !unit.isAlive() || unit.isPassenger()) return false;
        long stop = data.get(STOP);
        return stop < 0 || unit.level().getGameTime() < stop + OUT;
    }

    /**
     * Gets a man on {@code spot} out of sight: down behind LOW cover, back to the wall behind HIGH. A kneeling
     * man still shows his helmet over one block, so {@code flat} puts him on his belly.
     */
    public static void hide(AbstractUnit unit, FootCover.Spot spot, boolean flat) {
        UnitStance.order(unit, spot.high() ? UnitStance.Kind.STAND : flat ? UnitStance.Kind.PRONE : UnitStance.Kind.KNEEL);
        if (!spot.high() || active(unit) || !canHug(unit) || !unit.blockPosition().equals(spot.cell())
                || !solidWall(unit.level(), spot.cell().relative(spot.wall()))) return;
        SynchedEntityData data = unit.getEntityData();
        data.set(WALL, spot.wall());
        data.set(SPOT, spot.cell());
        data.set(STOP, -1L);
        data.set(START, unit.level().getGameTime());
    }

    public static void leaveWall(AbstractUnit unit) {
        SynchedEntityData data = unit.getEntityData();
        if (data.get(START) >= 0 && data.get(STOP) < 0) data.set(STOP, unit.level().getGameTime());
    }

    public void tick(AbstractUnit unit) {
        if (unit.level().isClientSide()) return;
        if (claimed != null && (!unit.isAlive() || unit.isPassenger())) release(unit);
        SynchedEntityData data = unit.getEntityData();
        long start = data.get(START);
        if (start < 0) return;
        long now = unit.level().getGameTime();
        long stop = data.get(STOP);
        if (!canHug(unit) || stop >= 0 && now >= stop + OUT) {
            data.set(START, -1L);
            return;
        }
        if (stop >= 0) return;
        if (!unit.blockPosition().equals(data.get(SPOT))
                || !solidWall(unit.level(), data.get(SPOT).relative(data.get(WALL)))) {
            data.set(STOP, now);
            return;
        }
        if (now - start >= IN) {
            MobEffectInstance effect = unit.getEffect(MobEffects.DAMAGE_RESISTANCE);
            if (effect == null || (!effect.isInfiniteDuration() && effect.getDuration() <= 2 && effect.getAmplifier() == 0)) {
                unit.addEffect(new MobEffectInstance(MobEffects.DAMAGE_RESISTANCE, 5, 0, false, false));
            }
        }
    }

    private static boolean canHug(AbstractUnit unit) {
        return unit.isAlive() && !unit.isPassenger() && UnitStance.footed(unit) && !UnitHolster.hideHeldItems(unit)
                && !UnitHolster.isThrowingGrenade(unit) && !DroneControl.isLocked(unit)
                && RoleKit.isGun(unit.getMainHandItem());
    }

    private static boolean solidWall(Level level, BlockPos wall) {
        BlockPos upper = wall.above();
        return LoadedTerrain.loadedAt(level, wall) && level.getBlockState(wall).isCollisionShapeFullBlock(level, wall)
                && level.getBlockState(upper).isCollisionShapeFullBlock(level, upper);
    }
}
