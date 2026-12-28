package com.neoalive.tacz_sewv.entity.ai.navigation;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Set;

import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.level.PathNavigationRegion;
import net.minecraft.world.level.pathfinder.BinaryHeap;
import net.minecraft.world.level.pathfinder.Node;
import net.minecraft.world.level.pathfinder.NodeEvaluator;
import net.minecraft.world.level.pathfinder.Path;
import net.minecraft.world.level.pathfinder.PathFinder;
import net.minecraft.world.level.pathfinder.Target;
import org.jetbrains.annotations.Nullable;

/**
 * Vanilla's search loop with an estimate that fits hull costs. Vanilla counts 1.5 per block still to go, but slope,
 * peers, threat and turn room make ordinary ground cost a hull ten or more per block, so its search spread in every
 * direction and ran into its limits before it reached anything.
 */
public final class HullPathFinder extends PathFinder {

    /**
     * Estimated cost of a block. On identical searches over savanna 12 reached the goal 64 percent of the time
     * against 9, visited half the nodes, and its routes cost 1.5 percent more. Past 16 the routes get worse.
     */
    private static final float WEIGHT = 12.0F;
    /** Route length allowed against the search range, so a way round something still fits. */
    private static final float DETOUR = 1.5F;

    private final NodeEvaluator evaluator;
    private final int maxVisited;
    private final Node[] neighbours = new Node[32];
    private final BinaryHeap open = new BinaryHeap();

    public HullPathFinder(NodeEvaluator evaluator, int maxVisited) {
        super(evaluator, maxVisited);
        this.evaluator = evaluator;
        this.maxVisited = maxVisited;
    }

    @Override
    @Nullable
    public Path findPath(PathNavigationRegion region, Mob mob, Set<BlockPos> targets, float range, int accuracy,
                         float depth) {
        if (targets.size() != 1) return super.findPath(region, mob, targets, range, accuracy, depth);
        this.open.clear();
        this.evaluator.prepare(region, mob);
        try {
            Node start = this.evaluator.getStart();
            if (start == null) return null;
            BlockPos at = targets.iterator().next();
            Target goal = this.evaluator.getGoal(at.getX(), at.getY(), at.getZ());
            return search(start, goal, at, range, accuracy, (int) (this.maxVisited * depth));
        } finally {
            this.evaluator.done();
        }
    }

    private Path search(Node start, Target goal, BlockPos at, float range, int accuracy, int budget) {
        start.g = 0.0F;
        start.h = estimate(start, goal);
        start.f = start.h;
        this.open.insert(start);
        for (int i = 1; i < budget && !this.open.isEmpty(); i++) {
            Node node = this.open.pop();
            node.closed = true;
            if (node.distanceManhattan(goal) <= accuracy) return route(node, at, true);
            if (node.distanceTo(start) >= range) continue;
            int n = this.evaluator.getNeighbors(this.neighbours, node);
            for (int k = 0; k < n; k++) {
                Node next = this.neighbours[k];
                float step = node.distanceTo(next);
                float g = node.g + step + next.costMalus;
                next.walkedDistance = node.walkedDistance + step;
                if (next.walkedDistance >= range * DETOUR || next.inOpenSet() && g >= next.g) continue;
                next.cameFrom = node;
                next.g = g;
                next.h = estimate(next, goal);
                if (next.inOpenSet()) {
                    this.open.changeCost(next, g + next.h);
                } else {
                    next.f = g + next.h;
                    this.open.insert(next);
                }
            }
        }
        return route(goal.getBestNode(), at, false);
    }

    private float estimate(Node node, Target goal) {
        float left = node.distanceTo(goal);
        goal.updateBest(left, node);
        return left * WEIGHT;
    }

    private static Path route(Node end, BlockPos at, boolean reached) {
        List<Node> nodes = new ArrayList<>();
        for (Node n = end; n != null; n = n.cameFrom) nodes.add(n);
        Collections.reverse(nodes);
        return new Path(nodes, at, reached);
    }
}
