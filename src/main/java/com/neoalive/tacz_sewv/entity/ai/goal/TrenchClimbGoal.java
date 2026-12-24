package com.neoalive.tacz_sewv.entity.ai.goal;

import java.util.EnumSet;

import javax.annotation.Nullable;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.entity.ai.goal.Goal;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.pathfinder.Path;
import net.minecraft.world.phys.shapes.VoxelShape;
import net.nekoyuni.SimpleEnemyMod.entity.unit.AbstractUnit;
import org.joml.Vector3f;

import com.neoalive.tacz_sewv.block.TrenchNetworks;
import com.neoalive.tacz_sewv.bridge.IEntrenched;
import com.neoalive.tacz_sewv.entity.ai.support.TrenchAnim;

/**
 * Gets a unit out of a two block trench. The pathfinder cannot step up a trench wall, so a unit whose
 * route ends in the trench while its target is outside is moved to the top of the nearest wall toward it and plays
 * {@code trench_climb}, which starts in the pit and ends where the unit now stands.
 */
public class TrenchClimbGoal extends Goal {

    private static final int CHECK_INTERVAL = 10;
    /** Rise from a trench floor (6 px) to the ground two blocks up is 1.625; allow some slack. */
    private static final double MIN_RISE = 1.2, MAX_RISE = 2.1;

    private final AbstractUnit unit;
    private int cooldown;
    @Nullable
    private Vector3f exit;
    private float yaw;

    public TrenchClimbGoal(AbstractUnit unit) {
        this.unit = unit;
        this.setFlags(EnumSet.of(Flag.MOVE, Flag.LOOK, Flag.JUMP));
    }

    @Override
    public boolean canUse() {
        if (this.cooldown > 0) {
            this.cooldown--;
            return false;
        }
        if (this.unit.level().isClientSide() || !this.unit.isAlive() || this.unit.isPassenger()
                || !this.unit.onGround() || this.unit.isInWater() || TrenchAnim.busy(this.unit)) {
            return false;
        }
        if (this.unit instanceof IEntrenched e && e.sewv$isEntrenched()) return false;
        BlockPos feet = this.unit.blockPosition();
        if (!TrenchNetworks.isTrackedCell(this.unit.level().getBlockState(feet))) return false;

        BlockPos target = this.unit.getNavigation().getTargetPos();
        Path path = this.unit.getNavigation().getPath();
        if (target == null || path == null) return false;
        // Only a check that got this far costs the wait. A unit in the air or between paths asks again at once.
        this.cooldown = CHECK_INTERVAL;
        if (path.canReach() || path.getEndNode() == null) return false;
        // The route ends in the trench and the target is outside it, so climb here. Walking to the end of the
        // route first made a squad queue for one cell.
        BlockPos end = path.getEndNode().asBlockPos();
        boolean leaving = TrenchNetworks.isTrackedCell(this.unit.level().getBlockState(end))
                && !inTrench(this.unit.level(), target);
        if (!leaving && end.distSqr(feet) > 2.25) return false;
        double here = target.distToCenterSqr(this.unit.position());
        if (here < 4.0) return false;

        Direction best = null;
        double bestDist = here;
        Vector3f bestExit = null;
        for (Direction dir : Direction.Plane.HORIZONTAL) {
            Vector3f top = exitTop(this.unit.level(), feet.relative(dir));
            if (top == null) continue;
            double rise = top.y - this.unit.getY();
            if (rise < MIN_RISE || rise > MAX_RISE) continue;
            double d = target.distToCenterSqr(top.x, top.y, top.z);
            if (d < bestDist - 0.25) {
                bestDist = d;
                best = dir;
                bestExit = top;
            }
        }
        if (best == null) return false;
        this.exit = bestExit;
        this.yaw = best.toYRot();
        return true;
    }

    /** The navigation may round a goal in a trench up to the cell above its floor or its rim. */
    private static boolean inTrench(Level level, BlockPos pos) {
        for (int i = 0; i <= 2; i++) {
            if (TrenchNetworks.isTrackedCell(level.getBlockState(pos.below(i)))) return true;
        }
        return false;
    }

    /** Standing point on the ground one block over and two up, or null if that is not open ground. */
    @Nullable
    private static Vector3f exitTop(Level level, BlockPos column) {
        BlockPos ground = column.above();
        BlockState state = level.getBlockState(ground);
        if (TrenchNetworks.isTrackedCell(state) || !level.getFluidState(ground.above()).isEmpty()) return null;
        VoxelShape shape = state.getCollisionShape(level, ground);
        if (shape.isEmpty() || shape.max(Direction.Axis.Y) < 0.5) return null;
        for (int i = 1; i <= 2; i++) {
            BlockPos air = ground.above(i);
            if (!level.getBlockState(air).getCollisionShape(level, air).isEmpty()) return null;
        }
        return new Vector3f(column.getX() + 0.5F, (float) (ground.getY() + shape.max(Direction.Axis.Y)),
                column.getZ() + 0.5F);
    }

    @Override
    public void start() {
        Vector3f end = this.exit;
        if (end == null) return;
        this.unit.getNavigation().stop();
        this.unit.setDeltaMovement(0, 0, 0);
        this.unit.teleportTo(end.x, end.y, end.z);
        this.face();
        TrenchAnim.startClimb(this.unit, end, this.yaw);
    }

    @Override
    public boolean canContinueToUse() {
        return TrenchAnim.climbing(this.unit);
    }

    @Override
    public boolean requiresUpdateEveryTick() {
        return true;
    }

    @Override
    public void tick() {
        this.unit.getNavigation().stop();
        this.unit.setDeltaMovement(0, Math.min(0, this.unit.getDeltaMovement().y), 0);
        this.face();
    }

    @Override
    public void stop() {
        this.exit = null;
    }

    private void face() {
        this.unit.setYRot(this.yaw);
        this.unit.yBodyRot = this.yaw;
        this.unit.yHeadRot = this.yaw;
    }
}
