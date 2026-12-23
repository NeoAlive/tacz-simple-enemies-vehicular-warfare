package com.neoalive.tacz_sewv.entity.ai.support;

import java.util.HashMap;
import java.util.Map;
import java.util.WeakHashMap;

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

import com.neoalive.tacz_sewv.util.LoadedTerrain;

public final class WallCover {
    public static final int IN = WallCoverRules.IN;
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
    private boolean seeking;
    private long lastBlocked;
    private long retryAt;
    private Vec3 lastThreatEye;
    private long threatSeenAt;
    private int contactRoll;
    private int quietRoll = -1;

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
        seeking = false;
    }

    public boolean seek(AbstractUnit unit, BlockPos spot) {
        if (!claim(unit, spot)) return false;
        seeking = true;
        return true;
    }

    public void finishSeek(AbstractUnit unit) {
        if (!seeking) return;
        seeking = false;
        if (unit.getSoldierState() != SoldierState.HOLD_COVER && !active(unit)) release(unit);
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

    public static boolean committed(AbstractUnit unit) {
        return usesWallCover(unit) && active(unit) && unit.getEntityData().get(STOP) < 0
                && unit.level().getGameTime() - unit.getEntityData().get(START) < WallCoverRules.HOLD
                && unit.getSoldierState() != SoldierState.TACTICAL_MOV;
    }

    public void rememberThreat(AbstractUnit unit, LivingEntity target) {
        if (!usesWallCover(unit) || unit.isPassenger() || !target.isAlive() || target.level() != unit.level()) return;
        long now = unit.level().getGameTime();
        if (!hasRecentTarget(now)) {
            contactRoll = unit.getRandom().nextInt(100);
            quietRoll = -1;
        }
        lastThreatEye = target.getEyePosition();
        threatSeenAt = now;
    }

    private boolean hasRecentTarget(long now) {
        return lastThreatEye != null && WallCoverRules.remembersThreat(now - threatSeenAt);
    }

    public static boolean allowsAutomatic(AbstractUnit unit) {
        if (!usesWallCover(unit) || unit.isPassenger()) return false;
        WallCover cover = of(unit);
        long now = unit.level().getGameTime();
        LivingEntity target = unit.getTarget();
        if (!cover.hasRecentTarget(now) && target != null) cover.rememberThreat(unit, target);
        if (cover.hasRecentTarget(now)) return WallCoverRules.allowsCover(cover.contactRoll, true);
        if (cover.quietRoll < 0) cover.quietRoll = unit.getRandom().nextInt(100);
        return WallCoverRules.allowsCover(cover.quietRoll, false);
    }

    private Vec3 recentThreat(AbstractUnit unit, long now) {
        if (hasRecentTarget(now)) return lastThreatEye;
        LivingEntity attacker = unit.getLastHurtByMob();
        if (attacker != null && attacker.isAlive() && attacker.level() == unit.level()
                && WallCoverRules.remembersThreat(unit.tickCount - unit.getLastHurtByMobTimestamp())) {
            return attacker.getEyePosition();
        }
        return null;
    }

    public void tick(AbstractUnit unit) {
        if (unit.level().isClientSide()) return;
        SynchedEntityData data = unit.getEntityData();
        long start = data.get(START);
        boolean automatic = usesWallCover(unit);
        LivingEntity target = unit.getTarget();
        boolean hasThreat = target != null && target.isAlive();
        boolean holding = unit.getSoldierState() == SoldierState.HOLD_COVER;
        if (claimed != null && (!unit.isAlive() || unit.isPassenger()
                || (start < 0 && !seeking && !(holding && claimed.equals(unit.getCoverBlock()))
                && !CoverHoldOrders.has(unit)))) release(unit);
        long now = unit.level().getGameTime();
        if (automatic && hasThreat) rememberThreat(unit, target);
        if (start < 0 && !automatic && !holding) return;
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
        BlockPos feet = unit.blockPosition();
        boolean footed = UnitStance.footed(unit);
        if (start < 0) {
            if (!footed || (claimed != null && !claimed.equals(feet))) return;
            if (automatic && now < retryAt && !seeking) return;
            if (!automatic && (!unit.getNavigation().isDone()
                    || unit.getDeltaMovement().horizontalDistanceSqr() > 0.0025)) return;
            Vec3 threat = automatic ? recentThreat(unit, now) : null;
            if (automatic && threat == null && !(holding && feet.equals(unit.getCoverBlock()))) return;
            if (automatic && !allowsAutomatic(unit)) return;
            Direction wall = findCoverWall(unit.level(), feet, unit.getEyePosition(), threat);
            if (wall == null) {
                if (automatic) retryAt = now + 5;
                return;
            }
            if (!claim(unit, feet)) return;
            data.set(WALL, wall);
            data.set(SPOT, feet);
            data.set(STOP, -1L);
            data.set(START, now);
            lastBlocked = now;
            if (automatic) unit.getNavigation().stop();
            return;
        }

        Direction wall = data.get(WALL);
        if (!footed || !feet.equals(data.get(SPOT)) || !solidWall(unit.level(), feet.relative(wall))
                || (!automatic && (!holding || !unit.getNavigation().isDone()))) {
            data.set(STOP, now);
            return;
        }
        if (automatic) {
            boolean blocked = hasThreat && crossesWallFace(feet.relative(wall), wall, unit.getEyePosition(),
                    target.getEyePosition(), 0);
            if (blocked) lastBlocked = now;
            if (committed(unit)) {
                unit.getNavigation().stop();
            } else if (!blocked && !WallCoverRules.linger(now - start, now - lastBlocked)) {
                retryAt = now + 40;
                data.set(STOP, now);
                return;
            }
            if (!blocked) return;
        }
        if (now - start >= IN) {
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
    public static Direction findCoverWall(Level level, BlockPos feet, Vec3 eye, @Nullable Vec3 threat) {
        Direction best = null;
        double bestAlignment = 0;
        for (Direction side : Direction.Plane.HORIZONTAL) {
            BlockPos wall = feet.relative(side);
            if (threat == null) {
                if (solidWall(level, wall)) return side;
                continue;
            }
            double dx = threat.x - eye.x;
            double dz = threat.z - eye.z;
            double toward = dx * side.getStepX() + dz * side.getStepZ();
            if (!WallCoverRules.facesThreat(toward, dx * dx + dz * dz) || !solidWall(level, wall)) continue;
            if (crossesWallFace(wall, side, eye, threat, 0.2)) return side;
            if (toward > bestAlignment) {
                best = side;
                bestAlignment = toward;
            }
        }
        return best;
    }

    public static boolean besideWall(Level level, BlockPos feet) {
        for (Direction side : Direction.Plane.HORIZONTAL) {
            if (solidWall(level, feet.relative(side))) return true;
        }
        return false;
    }

    private static boolean solidWall(Level level, BlockPos wall) {
        BlockPos upper = wall.above();
        return LoadedTerrain.loadedAt(level, wall) && level.getBlockState(wall).isCollisionShapeFullBlock(level, wall)
                && level.getBlockState(upper).isCollisionShapeFullBlock(level, upper);
    }

    private static boolean crossesWallFace(BlockPos wall, Direction side, Vec3 eye, Vec3 threat, double margin) {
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
        return WallCoverRules.intersects(across - edge, height - wall.getY(), margin);
    }
}
