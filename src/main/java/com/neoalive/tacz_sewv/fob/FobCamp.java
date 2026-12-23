package com.neoalive.tacz_sewv.fob;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Predicate;

import javax.annotation.Nullable;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.SectionPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.BlockTags;
import net.minecraft.util.Mth;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.SlabType;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.LevelChunkSection;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.nekoyuni.SimpleEnemyMod.entity.unit.PmcUnitEntity;

import com.neoalive.tacz_sewv.entity.ai.support.IdleAnim;
import com.neoalive.tacz_sewv.entity.unit.PmcCommanderEntity;
import com.neoalive.tacz_sewv.util.LoadedClip;
import com.neoalive.tacz_sewv.util.LoadedTerrain;

/**
 * What a FOB offers its garrison to do: campfires, slabs and open spots to stand together, and who has
 * which. Transient. A seat lapses on its own shortly after its unit stops touching it.
 */
public final class FobCamp {
    private static final int SCAN_TICKS = 200, SEAT_TTL = 40;
    /** Gather spots move this often, so the same few places are not used for ever. */
    private static final long GROUP_MOVE_TICKS = 6000L;
    private static final double OBJECT_CHANCE = 0.8;
    /** A base built out of slabs has hundreds, so one search looks at a few of them. */
    private static final int MAX_TRIES = 24;

    /** One man's place. {@code blocks} are what it needs, {@code around} is what a group shares. */
    public record Seat(byte clip, Vec3 at, float yaw, BlockPos walkTo, Set<BlockPos> blocks, Vec3 around) {}

    private record Held(Seat seat, long until) {}

    private final Set<BlockPos> fires = new HashSet<>(), slabs = new HashSet<>();
    private final Map<UUID, Held> held = new HashMap<>();
    private long nextScan = Long.MIN_VALUE;

    public void touch(UUID unit, Seat seat, long now) {
        this.held.put(unit, new Held(seat, now + SEAT_TTL));
    }

    public void release(UUID unit) {
        this.held.remove(unit);
    }

    /** False once a block the seat needs is gone. */
    public static boolean valid(ServerLevel level, Seat seat) {
        for (BlockPos p : seat.blocks()) {
            if (!prop(LoadedClip.blockAt(level, p))) return false;
        }
        return true;
    }

    /**
     * A free place for this unit, or null. The caller checks that it can be walked to. With {@code objects} off
     * it is always a place in a group.
     */
    @Nullable
    public Seat pick(ServerLevel level, FobInstance fob, PmcUnitEntity unit, boolean objects, Predicate<BlockPos> avoided) {
        long now = level.getGameTime();
        this.held.values().removeIf(h -> h.until() < now);
        // A reloaded world can start behind the last scan.
        if (now >= this.nextScan || this.nextScan - now > SCAN_TICKS) {
            this.nextScan = now + SCAN_TICKS;
            scan(level, fob);
        }
        RandomSource rnd = unit.getRandom();
        if (objects && !(unit instanceof PmcCommanderEntity) && IdleAnim.eligible(unit) && rnd.nextDouble() < OBJECT_CHANCE) {
            Set<BlockPos> freeSlabs = new HashSet<>(this.slabs);
            for (Held h : this.held.values()) freeSlabs.removeAll(h.seat().blocks());
            List<BlockPos> props = new ArrayList<>(this.fires);
            for (BlockPos p : freeSlabs) {
                if (!avoided.test(p) && FobCampRules.usable(p, this.slabs)) props.add(p);
            }
            props = shuffled(props, rnd);
            for (BlockPos p : props.subList(0, Math.min(MAX_TRIES, props.size()))) {
                Seat seat = this.fires.contains(p) ? atFire(level, unit, p, avoided) : atSlab(level, p, freeSlabs, rnd, avoided);
                if (seat != null) return seat;
            }
        }
        return inGroup(level, fob, rnd, avoided);
    }

    @Nullable
    private Seat atFire(ServerLevel level, PmcUnitEntity unit, BlockPos fire, Predicate<BlockPos> avoided) {
        RandomSource rnd = unit.getRandom();
        Vec3 centre = Vec3.atBottomCenterOf(fire);
        int first = rnd.nextInt(FobCampRules.FIRE_SPOTS);
        for (int i = 0; i < FobCampRules.FIRE_SPOTS; i++) {
            double[] o = FobCampRules.ring(first + i, FobCampRules.FIRE_SPOTS, FobCampRules.FIRE_RADIUS);
            Vec3 at = centre.add(o[0], 0, o[1]);
            BlockPos cell = BlockPos.containing(at);
            if (avoided.test(cell) || taken(at) || !standable(level, at)) continue;
            // Nothing between him and the fire. The ray passes over the logs.
            if (LoadedClip.clip(level, new ClipContext(at.add(0, 0.6, 0), centre.add(0, 0.6, 0),
                    ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, unit)).getType() != HitResult.Type.MISS) {
                continue;
            }
            byte clip = rnd.nextFloat() < (level.isNight() ? 0.6F : 0.2F) ? IdleAnim.CAMP_SLEEP
                    : rnd.nextBoolean() ? IdleAnim.CAMP_SMOKE : IdleAnim.CAMP_SIT;
            return new Seat(clip, at, FobCampRules.yaw(-o[0], -o[1]), cell, Set.of(fire), centre);
        }
        return null;
    }

    @Nullable
    private Seat atSlab(ServerLevel level, BlockPos slab, Set<BlockPos> free, RandomSource rnd, Predicate<BlockPos> avoided) {
        Vec3 top = Vec3.atBottomCenterOf(slab).add(0, 0.5, 0);
        Direction mate = FobCampRules.partner(slab, this.slabs);
        if (mate != null && free.contains(slab.relative(mate))) {
            BlockPos cell = slab.above();
            Vec3 at = top.add(mate.getStepX() * 0.5, 0, mate.getStepZ() * 0.5);
            AABB body = new AABB(top, top.relative(mate, 1)).inflate(0.3, 0, 0.3).expandTowards(0, 1.8, 0);
            if (avoided.test(cell) || taken(at) || !empty(level, body)) return null;
            return new Seat(IdleAnim.SLAB_SLEEP, at, (rnd.nextBoolean() ? mate : mate.getOpposite()).toYRot(), cell,
                    Set.of(slab, slab.relative(mate)), at);
        }
        for (Direction d : shuffled(Direction.Plane.HORIZONTAL.stream().toList(), rnd)) {
            BlockPos cell = slab.relative(d);
            Vec3 at = Vec3.atBottomCenterOf(cell);
            if (avoided.test(cell) || taken(at) || !standable(level, at)) continue;
            // Sitting, his legs reach into the next cell.
            boolean sit = rnd.nextBoolean() && empty(level, new AABB(at, at.relative(d, 1)).inflate(0.2, 0, 0.2).expandTowards(0, 0.5, 0));
            return new Seat(sit ? IdleAnim.SLAB_SIT : IdleAnim.SLAB_LEG, at, (sit ? d : d.getOpposite()).toYRot(), cell,
                    Set.of(slab), top);
        }
        return null;
    }

    /** A place in a small standing group. Fills a started group before opening another. */
    @Nullable
    private Seat inGroup(ServerLevel level, FobInstance fob, RandomSource rnd, Predicate<BlockPos> avoided) {
        long epoch = level.getGameTime() / GROUP_MOVE_TICKS + fob.commandPos.hashCode();
        List<Vec3> centres = new ArrayList<>();
        for (Held h : this.held.values()) {
            if (h.seat().clip() == IdleAnim.NONE && !centres.contains(h.seat().around())) centres.add(h.seat().around());
        }
        int groups = FobCampRules.groups(fob.assignedLiving.size());
        double half = FobSupport.masterSize() / 2.0;
        for (int i = 0, first = rnd.nextInt(groups); i < groups; i++) {
            int k = (first + i) % groups;
            double a = k * 2.39996 + epoch * 0.7;
            double r = half * (0.25 + 0.5 * Math.sqrt((k + 0.5) / groups));
            int x = Mth.floor(fob.commandPos.getX() + Math.cos(a) * r), z = Mth.floor(fob.commandPos.getZ() + Math.sin(a) * r);
            if (!LoadedTerrain.loadedAt(level, x, z)) continue;
            Vec3 c = new Vec3(x + 0.5, level.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, x, z), z + 0.5);
            if (!centres.contains(c)) centres.add(c);
        }
        for (Vec3 c : centres) {
            for (int k = 0; k < FobCampRules.GROUP_SPOTS; k++) {
                double[] o = FobCampRules.ring(k, FobCampRules.GROUP_SPOTS, FobCampRules.GROUP_RADIUS);
                for (int dy = 0; dy >= -1; dy--) {
                    Vec3 at = c.add(o[0], dy, o[1]);
                    BlockPos cell = BlockPos.containing(at);
                    if (avoided.test(cell) || taken(at) || !standable(level, at)) continue;
                    return new Seat(IdleAnim.NONE, at, FobCampRules.yaw(-o[0], -o[1]), cell, Set.of(), c);
                }
            }
        }
        return null;
    }

    private boolean taken(Vec3 at) {
        for (Held h : this.held.values()) if (h.seat().at().distanceToSqr(at) < 0.8 * 0.8) return true;
        return false;
    }

    /** Room for a man, dry, with something under his feet. Grass and other passable blocks do not count. */
    private static boolean standable(ServerLevel level, Vec3 at) {
        AABB feet = new AABB(at, at).inflate(0.3, 0, 0.3);
        return empty(level, feet.expandTowards(0, 1.8, 0)) && !level.noCollision(feet.expandTowards(0, -0.1, 0).move(0, -0.01, 0));
    }

    private static boolean empty(ServerLevel level, AABB box) {
        AABB b = box.deflate(0.001);
        return LoadedTerrain.loadedBox(level, Mth.floor(b.minX) - 1, Mth.floor(b.minZ) - 1, Mth.floor(b.maxX) + 1, Mth.floor(b.maxZ) + 1)
                && level.noCollision(b) && !level.containsAnyLiquid(b);
    }

    private static <T> List<T> shuffled(List<T> in, RandomSource rnd) {
        List<T> out = new ArrayList<>(in);
        for (int i = out.size(); i > 1; i--) Collections.swap(out, i - 1, rnd.nextInt(i));
        return out;
    }

    private static boolean prop(BlockState state) {
        return fire(state) || slab(state);
    }

    /** Any campfire that burns. */
    private static boolean fire(BlockState state) {
        return state.is(BlockTags.CAMPFIRES) && state.hasProperty(BlockStateProperties.LIT) && state.getValue(BlockStateProperties.LIT);
    }

    /** Any slab in the lower half of its block. */
    private static boolean slab(BlockState state) {
        return state.is(BlockTags.SLABS) && state.hasProperty(BlockStateProperties.SLAB_TYPE)
                && state.getValue(BlockStateProperties.SLAB_TYPE) == SlabType.BOTTOM;
    }

    /** Palette test first, so a section without either block costs a few comparisons. */
    private void scan(ServerLevel level, FobInstance fob) {
        this.fires.clear();
        this.slabs.clear();
        if (fob.cachedMasterAabb == null) FobSupport.refreshCachedAabbs(fob, level);
        AABB box = fob.cachedMasterAabb;
        int minX = Mth.floor(box.minX), maxX = Mth.ceil(box.maxX) - 1, minZ = Mth.floor(box.minZ), maxZ = Mth.ceil(box.maxZ) - 1;
        for (int cx = minX >> 4; cx <= maxX >> 4; cx++) {
            for (int cz = minZ >> 4; cz <= maxZ >> 4; cz++) {
                LevelChunk chunk = LoadedTerrain.chunk(level, cx, cz);
                if (chunk == null) continue;
                LevelChunkSection[] sections = chunk.getSections();
                for (int i = 0; i < sections.length; i++) {
                    LevelChunkSection s = sections[i];
                    if (s.hasOnlyAir() || !s.maybeHas(FobCamp::prop)) continue;
                    int y0 = SectionPos.sectionToBlockCoord(chunk.getSectionYFromSectionIndex(i));
                    for (int n = 0; n < 4096; n++) {
                        int x = (cx << 4) + (n & 15), z = (cz << 4) + (n >> 4 & 15);
                        if (x < minX || x > maxX || z < minZ || z > maxZ) continue;
                        BlockState state = s.getBlockState(n & 15, n >> 8, n >> 4 & 15);
                        if (prop(state)) {
                            (slab(state) ? this.slabs : this.fires).add(new BlockPos(x, y0 + (n >> 8), z));
                        }
                    }
                }
            }
        }
    }
}
