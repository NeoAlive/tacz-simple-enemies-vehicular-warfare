package com.neoalive.tacz_sewv.entity.ai.support;

import javax.annotation.Nullable;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.syncher.EntityDataAccessor;
import net.minecraft.network.syncher.EntityDataSerializers;
import net.minecraft.network.syncher.SynchedEntityData;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;
import net.nekoyuni.SimpleEnemyMod.entity.unit.AbstractUnit;
import net.nekoyuni.SimpleEnemyMod.entity.unit.RUunitEntity;
import net.nekoyuni.SimpleEnemyMod.entity.unit.USunitEntity;
import net.nekoyuni.SimpleEnemyMod.entity.unit.util.SoldierState;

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

    private WallCover() {}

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

    public static void tick(AbstractUnit unit) {
        if (unit.level().isClientSide()) return;
        SynchedEntityData data = unit.getEntityData();
        long start = data.get(START);
        boolean automatic = usesWallCover(unit);
        LivingEntity target = unit.getTarget();
        boolean hasThreat = target != null && target.isAlive();
        boolean holding = unit.getSoldierState() == SoldierState.HOLD_COVER;
        if (start < 0 && (automatic ? !hasThreat : !holding)) return;
        long now = unit.level().getGameTime();
        if (!unit.isAlive() || unit.isPassenger() || UnitHolster.hideHeldItems(unit)
                || UnitHolster.isThrowingGrenade(unit) || DroneControl.isLocked(unit)
                || !RoleKit.isGun(unit.getMainHandItem())) {
            if (start >= 0) data.set(START, -1L);
            return;
        }
        if (start >= 0 && data.get(STOP) >= 0) {
            if (now >= data.get(STOP) + OUT) data.set(START, -1L);
            return;
        }
        Direction preferred = start < 0 ? null : data.get(WALL);
        Direction wall = null;
        if (UnitStance.footed(unit)) {
            if (automatic && hasThreat) {
                wall = findBlockingWall(unit.level(), unit.blockPosition(), unit.getEyePosition(),
                        target.getEyePosition(), preferred);
            } else if (!automatic && holding && unit.getNavigation().isDone()
                    && unit.getDeltaMovement().horizontalDistanceSqr() <= 0.0025) {
                wall = findBlockingWall(unit.level(), unit.blockPosition(), unit.getEyePosition(), null, preferred);
            }
        }
        if (start < 0) {
            if (wall == null) return;
            data.set(WALL, wall);
            data.set(SPOT, unit.blockPosition());
            data.set(STOP, -1L);
            data.set(START, now);
            if (automatic) unit.getNavigation().stop();
        } else if (wall != data.get(WALL) || !unit.blockPosition().equals(data.get(SPOT))) {
            data.set(STOP, now);
        } else if (now - start >= IN) {
            MobEffectInstance effect = unit.getEffect(MobEffects.DAMAGE_RESISTANCE);
            if (effect == null || (!effect.isInfiniteDuration() && effect.getDuration() <= 2 && effect.getAmplifier() == 0)) {
                unit.addEffect(new MobEffectInstance(MobEffects.DAMAGE_RESISTANCE, 5, 0, false, false));
            }
        }
    }

    public static boolean usesWallCover(AbstractUnit unit) {
        return unit instanceof RUunitEntity || unit instanceof USunitEntity;
    }

    @Nullable
    public static Direction findBlockingWall(Level level, BlockPos feet, Vec3 eye, @Nullable Vec3 threat,
                                             @Nullable Direction preferred) {
        if (preferred != null && blocksThreat(level, feet, preferred, eye, threat)) return preferred;
        for (Direction side : Direction.Plane.HORIZONTAL) {
            if (side != preferred && blocksThreat(level, feet, side, eye, threat)) return side;
        }
        return null;
    }

    private static boolean blocksThreat(Level level, BlockPos feet, Direction side, Vec3 eye,
                                        @Nullable Vec3 threat) {
        BlockPos wall = feet.relative(side);
        if (threat != null && !crossesWallFace(wall, side, eye, threat)) return false;
        BlockPos upper = wall.above();
        return level.hasChunkAt(wall) && level.getBlockState(wall).isCollisionShapeFullBlock(level, wall)
                && level.getBlockState(upper).isCollisionShapeFullBlock(level, upper);
    }

    private static boolean crossesWallFace(BlockPos wall, Direction side, Vec3 eye, Vec3 threat) {
        boolean alongX = side.getAxis() == Direction.Axis.X;
        double nearFace = alongX ? wall.getX() : wall.getZ();
        if (side.getAxisDirection() == Direction.AxisDirection.NEGATIVE) nearFace++;
        double from = alongX ? eye.x : eye.z;
        double toward = (alongX ? threat.x : threat.z) - from;
        if (toward * side.getAxisDirection().getStep() <= 0) return false;
        double t = (nearFace - from) / toward;
        if (t < 0 || t >= 1) return false;
        double across = alongX ? eye.z + t * (threat.z - eye.z) : eye.x + t * (threat.x - eye.x);
        int edge = alongX ? wall.getZ() : wall.getX();
        double height = eye.y + t * (threat.y - eye.y);
        return across > edge && across < edge + 1 && height > wall.getY() && height < wall.getY() + 2;
    }
}
