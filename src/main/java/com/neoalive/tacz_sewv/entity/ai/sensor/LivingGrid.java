package com.neoalive.tacz_sewv.entity.ai.sensor;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Predicate;

import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.AABB;

import com.neoalive.tacz_sewv.config.SewvConfig;

/**
 * Every living entity of a level by class and cell, rebuilt when asked for and older than {@link #TTL_TICKS}, for
 * SEM's target scans. A unit carries four or five of them over the same box, and each used to walk every soldier in
 * reach to find the ones of its own class.
 *
 * <p>Box and predicate are applied live, so range, alive and sight checks are SEM's own. The only staleness: an
 * entity that joins is seen up to half a second late.
 */
public final class LivingGrid {

    static final long TTL_TICKS = 10;
    private static final int CELL_BITS = 5;
    /** How far something can have moved since it was sorted into its cell. */
    private static final double DRIFT = 8.0;

    private static final Map<Level, LivingGrid> GRIDS = new IdentityHashMap<>();

    private static final class Bin {
        final List<LivingEntity> all = new ArrayList<>();
        final Long2ObjectOpenHashMap<List<LivingEntity>> cells = new Long2ObjectOpenHashMap<>();
    }

    private final Map<Class<?>, Bin> bins = new HashMap<>();
    private final long at;
    private final boolean enabled;

    private LivingGrid(ServerLevel level, long now) {
        this.at = now;
        this.enabled = SewvConfig.SEM_SCAN_SHARE.get();
        if (!this.enabled) return;
        for (Entity e : level.getAllEntities()) {
            if (!(e instanceof LivingEntity living)) continue;
            Bin bin = this.bins.computeIfAbsent(e.getClass(), k -> new Bin());
            bin.all.add(living);
            bin.cells.computeIfAbsent(ChunkPos.asLong(cell(e.getX()), cell(e.getZ())), k -> new ArrayList<>(4))
                    .add(living);
        }
    }

    /** Same answer as {@code level.getEntitiesOfClass(cls, box, predicate)}. */
    public static <T extends LivingEntity> List<T> query(Level level, Class<T> cls, AABB box,
                                                         Predicate<? super T> predicate) {
        if (!(level instanceof ServerLevel server)) return level.getEntitiesOfClass(cls, box, predicate);
        long now = level.getGameTime();
        LivingGrid grid = GRIDS.get(level);
        if (grid == null || now - grid.at >= TTL_TICKS || now < grid.at) {
            grid = new LivingGrid(server, now);
            GRIDS.put(level, grid);
        }
        return grid.enabled ? grid.find(level, cls, box, predicate) : level.getEntitiesOfClass(cls, box, predicate);
    }

    private <T extends LivingEntity> List<T> find(Level level, Class<T> cls, AABB box, Predicate<? super T> predicate) {
        List<T> out = new ArrayList<>();
        int x0 = cell(box.minX - DRIFT), x1 = cell(box.maxX + DRIFT);
        int z0 = cell(box.minZ - DRIFT), z1 = cell(box.maxZ + DRIFT);
        int cells = (x1 - x0 + 1) * (z1 - z0 + 1);
        for (Map.Entry<Class<?>, Bin> row : this.bins.entrySet()) {
            if (!cls.isAssignableFrom(row.getKey())) continue;
            Bin bin = row.getValue();
            if (bin.cells.size() <= cells) {
                collect(bin.all, level, cls, box, predicate, out);
                continue;
            }
            for (int x = x0; x <= x1; x++) {
                for (int z = z0; z <= z1; z++) {
                    List<LivingEntity> bucket = bin.cells.get(ChunkPos.asLong(x, z));
                    if (bucket != null) collect(bucket, level, cls, box, predicate, out);
                }
            }
        }
        return out;
    }

    private static <T extends LivingEntity> void collect(List<LivingEntity> from, Level level, Class<T> cls, AABB box,
                                                         Predicate<? super T> predicate, List<T> out) {
        for (LivingEntity e : from) {
            if (e.isRemoved() || e.level() != level || !e.getBoundingBox().intersects(box)) continue;
            T t = cls.cast(e);
            if (predicate.test(t)) out.add(t);
        }
    }

    private static int cell(double at) {
        return Mth.floor(at) >> CELL_BITS;
    }

    public static void clearAll() {
        GRIDS.clear();
    }
}
