package com.neoalive.tacz_sewv.entity.ai.navigation;

import java.util.Set;

import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.PathNavigationRegion;
import net.minecraft.world.level.pathfinder.BlockPathTypes;
import net.minecraft.world.level.pathfinder.Node;
import net.minecraft.world.level.pathfinder.NodeEvaluator;
import net.minecraft.world.level.pathfinder.Path;
import net.minecraft.world.level.pathfinder.Target;

/** {@link HullPathFinder} on a flat grid where every cell costs ten, with and without a wall to go round. */
public final class HullPathFinderSelfCheck {

    /** Ground from -40 to 40, blocked on x = 10 for |z| up to {@code wall}. */
    private static final class Grid extends NodeEvaluator {
        private final int wall;
        private int visited;

        Grid(int wall) {
            this.wall = wall;
        }

        @Override
        public void prepare(PathNavigationRegion region, Mob mob) {
            this.nodes.clear();
            this.visited = 0;
        }

        @Override
        public void done() {}

        @Override
        public Node getStart() {
            return getNode(0, 0, 0);
        }

        @Override
        public Target getGoal(double x, double y, double z) {
            return getTargetFromNode(getNode((int) x, (int) y, (int) z));
        }

        @Override
        public int getNeighbors(Node[] out, Node node) {
            this.visited++;
            int n = 0;
            for (int dx = -1; dx <= 1; dx++) {
                for (int dz = -1; dz <= 1; dz++) {
                    int x = node.x + dx, z = node.z + dz;
                    if (dx == 0 && dz == 0 || Math.abs(x) > 40 || Math.abs(z) > 40) continue;
                    if (x == 10 && Math.abs(z) <= this.wall) continue;
                    Node next = getNode(x, 0, z);
                    next.costMalus = 10.0F;
                    if (!next.closed) out[n++] = next;
                }
            }
            return n;
        }

        @Override
        public BlockPathTypes getBlockPathType(BlockGetter level, int x, int y, int z, Mob mob) {
            return BlockPathTypes.WALKABLE;
        }

        @Override
        public BlockPathTypes getBlockPathType(BlockGetter level, int x, int y, int z) {
            return BlockPathTypes.WALKABLE;
        }
    }

    private static Path find(Grid grid, int budget, int x) {
        return new HullPathFinder(grid, budget).findPath(null, null, Set.of(new BlockPos(x, 0, 0)), 32.0F, 1, 1.0F);
    }

    public static void main(String[] args) {
        Grid open = new Grid(-1);
        Path straight = find(open, 512, 24);
        assert straight.canReach() && straight.getNodeCount() == 24 : straight.getNodeCount();
        assert open.visited < 60 : "flooded: " + open.visited;

        Path round = find(new Grid(8), 512, 24);
        assert round.canReach() : "no way round the wall";
        for (int i = 0; i < round.getNodeCount(); i++) {
            Node n = round.getNode(i);
            assert n.x != 10 || Math.abs(n.z) > 8 : "through the wall";
        }

        Path shut = find(new Grid(40), 512, 24);
        assert !shut.canReach() && shut.getEndNode().x == 9 : "a blocked route ends at the nearest cell";
        System.out.println("HullPathFinder self-check passed");
    }
}
