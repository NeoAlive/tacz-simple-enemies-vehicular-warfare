package com.neoalive.tacz_sewv.entity.ai.breach;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import javax.annotation.Nullable;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.VoxelShape;

import com.neoalive.tacz_sewv.entity.ai.breach.BreachRules.Slot;
import com.neoalive.tacz_sewv.entity.ai.cover.FootCover;
import com.neoalive.tacz_sewv.util.LoadedClip;

/**
 * A door as a team sees it from outside.
 *
 * @param cells lower door blocks, two for a double door, left one first
 * @param in    from the team into the room
 */
public record DoorSite(List<BlockPos> cells, Direction in) {

    /** How far along the wall a stack may reach. */
    private static final int STACK_LENGTH = 6;
    private static final int ROOM_CELLS = 96;
    private static final int ROOM_REACH = 8;

    /** Lower half of the door at {@code aim}, or of one within two blocks of it. */
    @Nullable
    public static BlockPos find(Level level, BlockPos aim) {
        BlockPos hit = lower(level, aim);
        if (hit != null) return hit;
        double best = Double.MAX_VALUE;
        for (BlockPos p : BlockPos.betweenClosed(aim.offset(-2, -2, -2), aim.offset(2, 2, 2))) {
            double d = p.distSqr(aim);
            if (d >= best) continue;
            BlockPos door = lower(level, p);
            if (door == null) continue;
            best = d;
            hit = door;
        }
        return hit;
    }

    @Nullable
    private static BlockPos lower(Level level, BlockPos pos) {
        BlockState state = LoadedClip.blockAt(level, pos);
        if (!(state.getBlock() instanceof DoorBlock)) return null;
        BlockPos low = state.getValue(DoorBlock.HALF) == DoubleBlockHalf.LOWER ? pos : pos.below();
        return LoadedClip.blockAt(level, low).getBlock() instanceof DoorBlock ? low.immutable() : null;
    }

    /** The door whose lower half is {@code door}, for a team standing around {@code from}. */
    public static DoorSite of(Level level, BlockPos door, Vec3 from) {
        BlockState state = LoadedClip.blockAt(level, door);
        Direction in = state.getValue(DoorBlock.FACING);
        if ((from.x - door.getX() - 0.5) * in.getStepX() + (from.z - door.getZ() - 0.5) * in.getStepZ() > 0) {
            in = in.getOpposite();
        }
        Direction right = in.getClockWise();
        List<BlockPos> cells = new ArrayList<>(2);
        if (twin(level, state, door.relative(right.getOpposite()))) cells.add(door.relative(right.getOpposite()));
        cells.add(door);
        if (cells.size() == 1 && twin(level, state, door.relative(right))) cells.add(door.relative(right));
        return new DoorSite(List.copyOf(cells), in);
    }

    private static boolean twin(Level level, BlockState door, BlockPos pos) {
        BlockState other = LoadedClip.blockAt(level, pos);
        return other.getBlock() instanceof DoorBlock
                && other.getValue(DoorBlock.HALF) == DoubleBlockHalf.LOWER
                && other.getValue(DoorBlock.FACING) == door.getValue(DoorBlock.FACING)
                && other.getValue(DoorBlock.HINGE) != door.getValue(DoorBlock.HINGE);
    }

    /** Iron and the like only move for redstone. */
    public boolean handOpened(Level level) {
        for (BlockPos cell : this.cells) {
            if (LoadedClip.blockAt(level, cell).getBlock() instanceof DoorBlock door && !door.type().canOpenByHand()) {
                return false;
            }
        }
        return true;
    }

    /** Nothing shut in the way: kicked out, or standing open. */
    public boolean open(Level level) {
        for (BlockPos cell : this.cells) {
            BlockState state = LoadedClip.blockAt(level, cell);
            if (state.getBlock() instanceof DoorBlock && !state.getValue(DoorBlock.OPEN)) return false;
        }
        return true;
    }

    /** Where the man at the door stands to kick it. */
    public BlockPos front() {
        return this.cells.get(0).relative(this.in, -1);
    }

    /** Middle of the free gap, clear of an open panel. */
    public Vec3 gap(Level level) {
        Direction right = this.in.getClockWise();
        double min = -0.5;
        double max = this.cells.size() - 0.5;
        BlockPos first = this.cells.get(0);
        for (int i = 0; i < this.cells.size(); i++) {
            BlockPos cell = this.cells.get(i);
            VoxelShape shape = LoadedClip.blockAt(level, cell).getCollisionShape(level, cell);
            if (shape.isEmpty()) continue;
            AABB box = shape.bounds();
            double a = (box.minX - 0.5) * right.getStepX() + (box.minZ - 0.5) * right.getStepZ();
            double b = (box.maxX - 0.5) * right.getStepX() + (box.maxZ - 0.5) * right.getStepZ();
            double lo = i + Math.min(a, b);
            double hi = i + Math.max(a, b);
            if (hi - lo > 0.5) continue;
            if ((lo + hi) / 2 < i) min = Math.max(min, hi);
            else max = Math.min(max, lo);
        }
        double mid = (min + max) / 2;
        return Vec3.atBottomCenterOf(first).add(right.getStepX() * mid, 0, right.getStepZ() * mid);
    }

    /** Free places against the wall on one side, counted from the door. */
    public int room(Level level, boolean left) {
        int n = 0;
        while (n < STACK_LENGTH && cell(level, new Slot(left, 0, n)) != null) n++;
        return n;
    }

    /** The cell of {@code slot}, or null when nobody can stand there. */
    @Nullable
    public BlockPos cell(Level level, Slot slot) {
        Direction side = slot.left() ? this.in.getCounterClockWise() : this.in.getClockWise();
        BlockPos edge = slot.left() ? this.cells.get(0) : this.cells.get(this.cells.size() - 1);
        BlockPos wall = edge.relative(side, slot.index() + 1);
        BlockPos at = ground(level, wall.relative(this.in, -1 - slot.row()));
        if (at == null || slot.row() > 0) return at;
        return FootCover.top(level, wall.atY(at.getY()), false) >= 0.5 ? at : null;
    }

    /** Places in line behind the door, for a door with no wall beside it (the end of a corridor). */
    public List<BlockPos> file(Level level) {
        List<BlockPos> out = new ArrayList<>();
        for (int i = 2; i < 2 + STACK_LENGTH; i++) {
            BlockPos at = ground(level, this.cells.get(0).relative(this.in, -i));
            if (at == null) break;
            out.add(at);
        }
        return out;
    }

    @Nullable
    private static BlockPos ground(Level level, BlockPos pos) {
        BlockPos.MutableBlockPos probe = new BlockPos.MutableBlockPos();
        for (int dy : new int[] {0, -1, 1}) {
            BlockPos at = pos.above(dy);
            if (FootCover.standable(level, at, probe)) return at;
        }
        return null;
    }

    /** Blocks past the door line, 0 in the doorway, negative outside. */
    public double depth(Vec3 pos) {
        Vec3 door = Vec3.atBottomCenterOf(this.cells.get(0));
        return (pos.x - door.x) * this.in.getStepX() + (pos.z - door.z) * this.in.getStepZ();
    }

    /** Floor of the room behind the door, nearest first. */
    public List<BlockPos> room(Level level) {
        List<BlockPos> out = new ArrayList<>();
        Set<BlockPos> seen = new HashSet<>();
        ArrayDeque<BlockPos> open = new ArrayDeque<>();
        for (BlockPos cell : this.cells) {
            BlockPos at = ground(level, cell.relative(this.in));
            if (at != null && seen.add(at)) open.add(at);
        }
        while (!open.isEmpty() && out.size() < ROOM_CELLS) {
            BlockPos at = open.poll();
            out.add(at);
            for (Direction dir : Direction.Plane.HORIZONTAL) {
                BlockPos next = ground(level, at.relative(dir));
                if (next == null || !seen.add(next)) continue;
                BreachRules.Cell c = measure(level, next, false);
                if (c.depth() < 1 || c.depth() > ROOM_REACH || Math.abs(c.lateral()) > ROOM_REACH) continue;
                open.add(next);
            }
        }
        return out;
    }

    public BreachRules.Cell measure(Level level, BlockPos at, boolean walls) {
        Direction right = this.in.getClockWise();
        BlockPos rel = at.subtract(this.cells.get(0));
        int lateral = rel.getX() * right.getStepX() + rel.getZ() * right.getStepZ();
        // Both halves of a double door are the door line.
        if (this.cells.size() > 1 && lateral > 0) lateral--;
        int depth = rel.getX() * this.in.getStepX() + rel.getZ() * this.in.getStepZ();
        int solid = 0;
        if (walls) {
            for (Direction dir : Direction.Plane.HORIZONTAL) {
                if (FootCover.top(level, at.relative(dir), false) >= 0.5) solid++;
            }
        }
        return new BreachRules.Cell(lateral, depth, solid);
    }
}
