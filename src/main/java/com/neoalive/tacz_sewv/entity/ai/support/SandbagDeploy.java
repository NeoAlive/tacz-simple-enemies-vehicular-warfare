package com.neoalive.tacz_sewv.entity.ai.support;

import javax.annotation.Nullable;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.Mth;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;
import net.nekoyuni.SimpleEnemyMod.entity.unit.AbstractUnit;

import com.neoalive.tacz_sewv.block.SandbagBlock;
import com.neoalive.tacz_sewv.config.SewvConfig;
import com.neoalive.tacz_sewv.entity.ai.formation.GroundSnap;
import com.neoalive.tacz_sewv.entity.ai.sensor.ThreatBearing;
import com.neoalive.tacz_sewv.entity.ai.support.mines.MinefieldPlanner;
import com.neoalive.tacz_sewv.init.ModBlocks;
import com.neoalive.tacz_sewv.util.LoadedTerrain;
import com.neoalive.tacz_sewv.zone.SpawnZones;

/**
 * A combat engineer sets a sandbag fighting position. Facing uses the same enemy parse as a
 * minefield ({@link ThreatBearing}): the bags look toward that contact. Placement is local, one
 * block ahead of the engineer. Each unit may put down {@link #MAX} bags, with a cooldown between.
 * The dig clips own the moment of placement.
 */
public final class SandbagDeploy {

    public static final int MAX = 3;
    public static final int COOLDOWN_TICKS = 300;
    private static final String TAG_COUNT = "sewv:sandbags";
    private static final String TAG_READY = "sewv:sandbag_ready";
    private static final String TAG_ORDER = "sewv:sandbag_order";
    private static final String TAG_ORDER_YAW = "sewv:sandbag_yaw";
    private static final double AHEAD = 1.5;

    private SandbagDeploy() {}

    public static int placed(AbstractUnit unit) {
        return unit.getPersistentData().getInt(TAG_COUNT);
    }

    public static boolean ready(AbstractUnit unit, long now) {
        if (placed(unit) >= MAX) return false;
        CompoundTag tag = unit.getPersistentData();
        return !tag.contains(TAG_READY) || now >= tag.getLong(TAG_READY);
    }

    /**
     * Horizontal heading toward the nearest known enemy, else {@code fallbackYaw}. Same parse as
     * Deploy Minefield: combatant index, then the contact board, never a target write.
     */
    public static float threatYaw(ServerLevel level, AbstractUnit unit, float fallbackYaw) {
        Vec3 threat = ThreatBearing.nearest(level, unit, unit.position(), SewvConfig.MINEFIELD_THREAT_RADIUS.get());
        if (threat == null) return fallbackYaw;
        return MinefieldPlanner.yaw(threat.x - unit.getX(), threat.z - unit.getZ());
    }

    public static boolean ordered(AbstractUnit unit) {
        return unit.getPersistentData().getBoolean(TAG_ORDER);
    }

    public static float orderYaw(AbstractUnit unit) {
        return unit.getPersistentData().getFloat(TAG_ORDER_YAW);
    }

    public static void order(AbstractUnit unit, float yaw) {
        CompoundTag tag = unit.getPersistentData();
        tag.putBoolean(TAG_ORDER, true);
        tag.putFloat(TAG_ORDER_YAW, yaw);
    }

    public static void clearOrder(AbstractUnit unit) {
        CompoundTag tag = unit.getPersistentData();
        tag.remove(TAG_ORDER);
        tag.remove(TAG_ORDER_YAW);
    }

    /** Place one bag facing {@code yaw}. True when the block is in the world. */
    public static boolean place(ServerLevel level, AbstractUnit unit, float yaw) {
        long now = level.getGameTime();
        if (!ready(unit, now)) return false;
        BlockPos feet = spot(level, unit, yaw);
        if (feet == null) return false;
        Direction facing = Direction.fromYRot(yaw);
        BlockState state = ModBlocks.SANDBAG.get().defaultBlockState().setValue(SandbagBlock.FACING, facing);
        if (!level.setBlock(feet, state, 3)) return false;
        CompoundTag tag = unit.getPersistentData();
        tag.putInt(TAG_COUNT, placed(unit) + 1);
        tag.putLong(TAG_READY, now + COOLDOWN_TICKS);
        unit.swing(InteractionHand.MAIN_HAND, true);
        return true;
    }

    @Nullable
    public static BlockPos spot(ServerLevel level, AbstractUnit unit, float yaw) {
        double fx = -Mth.sin(yaw * Mth.DEG_TO_RAD);
        double fz = Mth.cos(yaw * Mth.DEG_TO_RAD);
        int ax = Mth.floor(unit.getX() + fx * AHEAD);
        int az = Mth.floor(unit.getZ() + fz * AHEAD);
        BlockPos ahead = fits(level, unit, ax, az);
        if (ahead != null) return ahead;
        return fits(level, unit, unit.blockPosition().getX(), unit.blockPosition().getZ());
    }

    @Nullable
    private static BlockPos fits(ServerLevel level, AbstractUnit unit, int x, int z) {
        if (!SpawnZones.allowsChunk(level, x >> 4, z >> 4)) return null;
        if (!LoadedTerrain.loaded(level, x >> 4, z >> 4)) return null;
        int y = (int) GroundSnap.groundY(level, x + 0.5, z + 0.5, unit.getY());
        BlockPos feet = new BlockPos(x, y, z);
        if (!LoadedTerrain.loadedAt(level, feet) || Math.abs(y - unit.getY()) > 2) return null;
        if (!BailOutSupport.isStandable(level, feet)) return null;
        if (!level.getBlockState(feet).canBeReplaced()) return null;
        if (SandbagSupport.isSandbag(level, feet)) return null;
        return feet;
    }
}
