package com.neoalive.tacz_sewv.entity.ai.navigation;

import java.util.ArrayList;
import java.util.List;

import javax.annotation.Nullable;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.level.PathNavigationRegion;
import net.minecraft.world.level.pathfinder.BlockPathTypes;
import net.minecraft.world.level.pathfinder.Node;
import net.minecraft.world.level.pathfinder.Path;
import net.minecraft.world.level.pathfinder.WalkNodeEvaluator;

import com.neoalive.tacz_sewv.block.TrenchNetworks;
import com.neoalive.tacz_sewv.config.SewvConfig;

/**
 * Cheaper answers to an infantry path request than a full search ({@code MixinInfantryPaths}): a straight walk
 * where the ground allows it, and a target nobody can stand on moved to the nearest spot somebody can, since a
 * blocked target makes the search visit its whole budget. Both classify cells with vanilla's own evaluator, so
 * hulls, hazards and block rules count as they do in a search. Server thread only.
 */
public final class InfantryPaths {

    /** Rings searched round a blocked target. A hull is up to about 4 blocks to its edge. */
    private static final int SNAP_RINGS = 5;
    private static final int NEXT_NODES = 8;
    private static final double MAX_STEP = 1.125;
    private static final WalkNodeEvaluator CELLS = new WalkNodeEvaluator();

    private InfantryPaths() {}

    public static boolean enabled() {
        try {
            return SewvConfig.INFANTRY_PATH_SHORTCUTS.get();
        } catch (Throwable unbaked) {
            return false;
        }
    }

    /** Where to walk instead of {@code target}, and the finished route when it is a straight one. */
    public record Answer(BlockPos goal, boolean reaches, @Nullable Path straight) {}

    /** Null when nobody can stand anywhere near the target: search as usual. */
    @Nullable
    public static Answer answer(Mob mob, BlockPos target, int accuracy) {
        BlockPos start = BlockPos.containing(mob.getX(), Mth.floor(mob.getY() + 0.5), mob.getZ());
        BlockPos lo = new BlockPos(Math.min(start.getX(), target.getX()) - 6, Math.min(start.getY(), target.getY()) - 8,
                Math.min(start.getZ(), target.getZ()) - 6);
        BlockPos hi = new BlockPos(Math.max(start.getX(), target.getX()) + 6, Math.max(start.getY(), target.getY()) + 8,
                Math.max(start.getZ(), target.getZ()) + 6);
        PathNavigationRegion region = new PathNavigationRegion(mob.level(), lo, hi);
        CELLS.prepare(region, mob);
        try {
            BlockPos goal = standable(region, mob, target) ? target : near(region, mob, start, target);
            if (goal == null) return null;
            boolean reaches = goal.distManhattan(target) <= accuracy;
            return new Answer(goal, reaches, straight(region, mob, start, goal, target, reaches));
        } finally {
            CELLS.done();
        }
    }

    /** The next few cells of a route can still be walked: a block change beside it needs no new search. */
    public static boolean stillWalkable(Mob mob, Path path) {
        int from = path.getNextNodeIndex();
        int to = Math.min(path.getNodeCount(), from + NEXT_NODES);
        BlockPos a = path.getNodePos(from);
        PathNavigationRegion region = new PathNavigationRegion(mob.level(),
                a.offset(-NEXT_NODES - 1, -NEXT_NODES - 1, -NEXT_NODES - 1),
                a.offset(NEXT_NODES + 1, NEXT_NODES + 1, NEXT_NODES + 1));
        CELLS.prepare(region, mob);
        try {
            for (int i = from; i < to; i++) {
                if (!standable(region, mob, path.getNodePos(i))) return false;
            }
            return true;
        } finally {
            CELLS.done();
        }
    }

    /** No trench inside the searched area, so the open ground cost would only make the search flood. */
    public static boolean noTrenchNear(Mob mob, BlockPos target) {
        return mob.level() instanceof ServerLevel level && !TrenchNetworks.get(level).anyNear(
                Math.min(mob.getBlockX(), target.getX()) - 16, Math.min(mob.getBlockZ(), target.getZ()) - 16,
                Math.max(mob.getBlockX(), target.getX()) + 16, Math.max(mob.getBlockZ(), target.getZ()) + 16);
    }

    private static boolean standable(PathNavigationRegion region, Mob mob, BlockPos at) {
        BlockPathTypes type = CELLS.getBlockPathType(region, at.getX(), at.getY(), at.getZ(), mob);
        return type != BlockPathTypes.OPEN && mob.getPathfindingMalus(type) >= 0.0F;
    }

    /** The nearest ring with a standable cell, and the cell on it closest to the walker. */
    @Nullable
    private static BlockPos near(PathNavigationRegion region, Mob mob, BlockPos start, BlockPos target) {
        BlockPos.MutableBlockPos at = new BlockPos.MutableBlockPos();
        for (int r = 0; r <= SNAP_RINGS; r++) {
            BlockPos best = null;
            double bestSq = Double.MAX_VALUE;
            for (int dx = -r; dx <= r; dx++) {
                for (int dz = -r; dz <= r; dz++) {
                    if (Math.max(Math.abs(dx), Math.abs(dz)) != r) continue;
                    double dSq = start.distToLowCornerSqr(target.getX() + dx, start.getY(), target.getZ() + dz);
                    if (dSq >= bestSq) continue;
                    for (int dy : new int[] {0, -1, 1, -2}) {
                        at.set(target.getX() + dx, target.getY() + dy, target.getZ() + dz);
                        if (!standable(region, mob, at)) continue;
                        best = at.immutable();
                        bestSq = dSq;
                        break;
                    }
                }
            }
            if (best != null) return best;
        }
        return null;
    }

    @Nullable
    private static Path straight(PathNavigationRegion region, Mob mob, BlockPos start, BlockPos goal, BlockPos target,
                                 boolean reaches) {
        if (!mob.onGround() || !plain(region, mob, start.getX(), start.getY(), start.getZ())
                || !plain(region, mob, goal.getX(), goal.getY(), goal.getZ())) {
            return null;
        }
        int[][] cells = InfantryPathRules.walk(start.getX(), start.getY(), start.getZ(), goal.getX(), goal.getY(),
                goal.getZ(), (x, y, z, nx, nz) -> step(region, mob, x, y, z, nx, nz));
        if (cells == null) return null;
        List<Node> nodes = new ArrayList<>(cells.length);
        for (int[] c : cells) {
            Node node = new Node(c[0], c[1], c[2]);
            node.type = BlockPathTypes.WALKABLE;
            nodes.add(node);
        }
        return new Path(nodes, target, reaches);
    }

    private static boolean plain(PathNavigationRegion region, Mob mob, int x, int y, int z) {
        return CELLS.getBlockPathType(region, x, y, z, mob) == BlockPathTypes.WALKABLE;
    }

    private static int step(PathNavigationRegion region, Mob mob, int x, int y, int z, int nx, int nz) {
        if (plain(region, mob, nx, y, nz)) return y;
        if (plain(region, mob, nx, y - 1, nz)
                && CELLS.getBlockPathType(region, nx, y, nz, mob) == BlockPathTypes.OPEN) {
            return y - 1;
        }
        // A step up needs head room where the unit stands and a floor it can jump to.
        if (plain(region, mob, nx, y + 1, nz)
                && mob.getPathfindingMalus(CELLS.getBlockPathType(region, x, y + 1, z, mob)) >= 0.0F
                && WalkNodeEvaluator.getFloorLevel(region, new BlockPos(nx, y + 1, nz))
                        - WalkNodeEvaluator.getFloorLevel(region, new BlockPos(x, y, z)) <= MAX_STEP) {
            return y + 1;
        }
        return Integer.MIN_VALUE;
    }
}
