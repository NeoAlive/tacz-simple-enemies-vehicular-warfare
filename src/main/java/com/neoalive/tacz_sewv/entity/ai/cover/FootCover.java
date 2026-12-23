package com.neoalive.tacz_sewv.entity.ai.cover;

import javax.annotation.Nullable;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.LeavesBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.pathfinder.BlockPathTypes;
import net.minecraft.world.level.pathfinder.Path;
import net.minecraft.world.level.pathfinder.WalkNodeEvaluator;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.VoxelShape;
import net.nekoyuni.SimpleEnemyMod.entity.unit.AbstractUnit;

import com.neoalive.tacz_sewv.entity.ai.navigation.NavBudget;
import com.neoalive.tacz_sewv.entity.ai.support.WallCover;
import com.neoalive.tacz_sewv.util.LoadedClip;
import com.neoalive.tacz_sewv.util.LoadedTerrain;

/**
 * Finds cover a man can fight from.
 *
 * <p>A spot is a cell with a solid block right in front of it, toward the threat. LOW cover is one block
 * high: kneel to hide, stand to fire. HIGH cover is two or more: stand behind it, step out to fire.
 * Every column in reach is read once and cheaply; rays and paths are only spent on the best few.
 * Reads loaded chunks only.
 */
public final class FootCover {

    /** {@code peek} is where a man behind HIGH cover steps to fire. Null on LOW cover. */
    public record Spot(BlockPos cell, Direction wall, boolean high, @Nullable Vec3 peek) {
        public Vec3 stand() {
            return Vec3.atBottomCenterOf(cell);
        }
    }

    public record Found(Spot spot, Path path) {}

    private static final double STAND_EYE = 1.62;
    private static final double FAR = 32.0;
    private static final int SHORTLIST = 10;
    private static final int PATHS = 3;
    private static final int[] STEPS = {0, 1, -1, 2, -2};
    /** Cover this far in front of the body still counts. */
    private static final double SHIELD = 2.5;
    /** A lane that ends this close to the threat is open: what stops it is the cover he is using. */
    private static final double LANE_SLACK = 3.0;

    private FootCover() {}

    /** Where the threat fires from once it stands up, so an enemy ducking does not read as no threat. */
    public static Vec3 threatEye(LivingEntity threat) {
        Vec3 eye = threat.getEyePosition();
        double standing = threat.getY() + STAND_EYE;
        return threat.isPassenger() || eye.y >= standing ? eye : new Vec3(eye.x, standing, eye.z);
    }

    /**
     * The best reachable spot, or null.
     *
     * @param low    kneeling is allowed
     * @param armour the threat rides a vehicle
     * @param lane   the spot must offer a shot, false for a man who only wants to hide
     * @param bound  only spots closer to the threat
     * @param avoid  a spot that just failed
     */
    @Nullable
    public static Found find(AbstractUnit unit, BlockPos origin, int radius, Vec3 threat, @Nullable Vec3 other,
                             boolean low, boolean armour, boolean lane, boolean bound, @Nullable BlockPos avoid) {
        Level level = unit.level();
        BlockPos[] cells = new BlockPos[SHORTLIST];
        double[] scores = new double[SHORTLIST];
        int count = 0;
        double here = flat(unit.getX(), unit.getZ(), threat);
        BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
        BlockPos.MutableBlockPos probe = new BlockPos.MutableBlockPos();
        for (int dx = -radius; dx <= radius; dx++) {
            for (int dz = -radius; dz <= radius; dz++) {
                if (dx * dx + dz * dz > radius * radius) continue;
                double cx = origin.getX() + dx + 0.5;
                double cz = origin.getZ() + dz + 0.5;
                double range = flat(cx, cz, threat);
                if (range < FootCoverRules.MIN_THREAT) continue;
                double gain = here - range;
                if (bound && gain < FootCoverRules.BOUND_GAIN) continue;
                Direction wall = Direction.getNearest(threat.x - cx, 0, threat.z - cz);
                for (int dy : STEPS) {
                    pos.set(origin.getX() + dx, origin.getY() + dy, origin.getZ() + dz);
                    int kind = kind(level, pos, wall, probe);
                    if (kind == 0 || kind == 1 && !low) continue;
                    if (pos.equals(avoid) || WallCover.reserved(unit, pos)) continue;
                    double walk = Math.sqrt(unit.distanceToSqr(cx, pos.getY(), cz));
                    Direction side = wall.getClockWise();
                    int shoulders = 0;
                    boolean crowded = false;
                    boolean open = false;
                    for (int s = -1; s <= 1; s += 2) {
                        probe.setWithOffset(pos, side.getStepX() * s, 0, side.getStepZ() * s);
                        crowded |= WallCover.reserved(unit, probe);
                        probe.move(wall);
                        if (top(level, probe, true) >= 0.75) shoulders++;
                        open |= top(level, probe.move(Direction.UP), true) == 0;
                    }
                    // The middle of a long wall hides a man but gives him nothing to step out to.
                    if (kind == 2 && lane && !open) continue;
                    boolean flanked = other != null && !shields(level, pos, kind == 2, other);
                    double score = FootCoverRules.score(walk, gain, kind == 2, armour, shoulders, crowded, flanked, bound);
                    count = insert(cells, scores, count, pos, score);
                    break;
                }
            }
        }
        int paths = 0;
        for (int i = 0; i < count; i++) {
            Spot spot = at(level, cells[i], threat, low, lane);
            if (spot == null || occupied(unit, spot.cell())) continue;
            if (paths++ == PATHS) return null;
            Path path = NavBudget.createPath(unit, spot.cell(), 0);
            double straight = Math.sqrt(unit.blockPosition().distSqr(spot.cell()));
            // An ordered spot can be further off than one search reaches, the walk repaths on its way.
            if (path == null || straight < FAR && (!path.canReach()
                    || FootCoverRules.tooLong(path.getNodeCount(), straight))) continue;
            return new Found(spot, path);
        }
        return null;
    }

    /** This one cell judged with rays, or null when it does not hide a man from the threat or offers no shot. */
    @Nullable
    public static Spot at(Level level, BlockPos cell, Vec3 threat, boolean low, boolean lane) {
        BlockPos.MutableBlockPos probe = new BlockPos.MutableBlockPos();
        Vec3 stand = Vec3.atBottomCenterOf(cell);
        Direction wall = Direction.getNearest(threat.x - stand.x, 0, threat.z - stand.z);
        int kind = kind(level, cell, wall, probe);
        if (kind == 0 || kind == 1 && !low || !shields(level, cell, kind == 2, threat)) return null;
        // The path type check reads the blocks around the cell.
        if (!LoadedTerrain.loadedAt(level, cell.offset(1, 0, 1)) || !LoadedTerrain.loadedAt(level, cell.offset(-1, 0, -1))
                || WalkNodeEvaluator.getBlockPathTypeStatic(level, cell.mutable()) != BlockPathTypes.WALKABLE) return null;
        if (kind == 1) {
            return !lane || lane(level, stand.add(0, STAND_EYE, 0), threat)
                    ? new Spot(cell.immutable(), wall, false, null) : null;
        }
        Vec3 peek = peek(level, stand, wall, threat, probe);
        return peek != null || !lane ? new Spot(cell.immutable(), wall, true, peek) : null;
    }

    /** Whether the spot still hides a man from {@code threat}. */
    public static boolean shields(Level level, Spot spot, Vec3 threat) {
        return shields(level, spot.cell(), spot.high(), threat);
    }

    /** Whether a shot from {@code eye} gets to the threat, or to the cover right in front of it. */
    public static boolean lane(Level level, Vec3 eye, Vec3 threat) {
        var hit = LoadedClip.clip(level, new ClipContext(eye, threat, ClipContext.Block.COLLIDER,
                ClipContext.Fluid.NONE, null));
        return hit.getType() == HitResult.Type.MISS || hit.getLocation().closerThan(threat, LANE_SLACK);
    }

    @Nullable
    private static Vec3 peek(Level level, Vec3 stand, Direction wall, Vec3 threat, BlockPos.MutableBlockPos probe) {
        Direction side = wall.getClockWise();
        for (double out : new double[] {0.7, 1.0}) {
            for (int s = -1; s <= 1; s += 2) {
                Vec3 at = stand.add(side.getStepX() * out * s, 0, side.getStepZ() * out * s);
                probe.set(at.x, at.y + 0.01, at.z);
                if (standable(level, probe, probe.mutable()) && lane(level, at.add(0, STAND_EYE, 0), threat)) return at;
            }
        }
        return null;
    }

    private static boolean shields(Level level, BlockPos cell, boolean high, Vec3 threat) {
        double x = cell.getX() + 0.5;
        double z = cell.getZ() + 0.5;
        double dx = threat.x - x;
        double dz = threat.z - z;
        double len = Math.max(1.0E-4, Math.sqrt(dx * dx + dz * dz));
        double sx = -dz / len * 0.22;
        double sz = dx / len * 0.22;
        for (int s = -1; s <= 1; s += 2) {
            if (!blocked(level, new Vec3(x + sx * s, cell.getY() + (high ? 1.5 : 0.75), z + sz * s), threat)) return false;
            if (high && !blocked(level, new Vec3(x + sx * s, cell.getY() + 0.8, z + sz * s), threat)) return false;
        }
        return true;
    }

    private static boolean blocked(Level level, Vec3 from, Vec3 threat) {
        Vec3 to = from.add(threat.subtract(from).normalize().scale(SHIELD));
        return LoadedClip.clip(level, new ClipContext(from, to, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE,
                null)).getType() != HitResult.Type.MISS;
    }

    /** 0 no cover, 1 low, 2 high. The wall is read first since most cells have none. */
    private static int kind(Level level, BlockPos cell, Direction wall, BlockPos.MutableBlockPos probe) {
        if (top(level, probe.setWithOffset(cell, wall), true) < 0.75) return 0;
        boolean high = top(level, probe.move(Direction.UP), true) >= 0.75;
        return standable(level, cell, probe) ? high ? 2 : 1 : 0;
    }

    private static boolean standable(Level level, BlockPos cell, BlockPos.MutableBlockPos probe) {
        double x = cell.getX();
        double y = cell.getY();
        double z = cell.getZ();
        if (top(level, probe.set(x, y, z), false) > 0.5 || top(level, probe.set(x, y + 1, z), false) > 0) return false;
        if (!LoadedClip.blockAt(level, probe.set(x, y, z)).getFluidState().isEmpty()) return false;
        double floor = top(level, probe.set(x, y - 1, z), false);
        return floor >= 0.5 && floor <= 1.0;
    }

    /** Collision top of a block, 0 for none. Leaves stop a man but not a bullet, so they are no shield. */
    private static double top(Level level, BlockPos pos, boolean shield) {
        BlockState state = LoadedClip.blockAt(level, pos);
        if (state.isAir() || shield && state.getBlock() instanceof LeavesBlock) return 0;
        VoxelShape shape = state.getCollisionShape(level, pos);
        return shape.isEmpty() ? 0 : shape.max(Direction.Axis.Y);
    }

    private static boolean occupied(AbstractUnit unit, BlockPos cell) {
        for (AbstractUnit other : unit.level().getEntitiesOfClass(AbstractUnit.class, new AABB(cell).deflate(0.1))) {
            if (other != unit && other.isAlive()) return true;
        }
        return false;
    }

    private static int insert(BlockPos[] cells, double[] scores, int count, BlockPos pos, double score) {
        if (count == SHORTLIST && score <= scores[count - 1]) return count;
        int i = count < SHORTLIST ? count++ : count - 1;
        for (; i > 0 && scores[i - 1] < score; i--) {
            scores[i] = scores[i - 1];
            cells[i] = cells[i - 1];
        }
        scores[i] = score;
        cells[i] = pos.immutable();
        return count;
    }

    private static double flat(double x, double z, Vec3 to) {
        double dx = to.x - x;
        double dz = to.z - z;
        return Math.sqrt(dx * dx + dz * dz);
    }
}
