package com.neoalive.tacz_sewv.util;

import java.util.function.Predicate;

import net.minecraft.core.BlockPos;
import net.minecraft.core.SectionPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.LevelChunkSection;

/**
 * "Is this chunk loaded?" that can never cause a load.
 *
 * <p>{@code Level.hasChunk} does not answer that on the server. {@code ServerChunkCache.hasChunk}
 * is true for any chunk holder whose ticket level reaches FULL, whether or not the chunk has
 * finished loading or generating. The {@code getHeight} or {@code getBlockState} read that follows
 * then blocks the main thread until it does: a disk load, or worldgen on fresh terrain. Aircraft
 * probing terrain ahead of their own chunk tickets hit that every tick (17% of the server thread
 * and a 5 s tick in one profile).
 *
 * <p>Here the server answers from {@code getChunkNow}, which only returns a chunk that is already
 * FULL, so a read guarded by this never waits. The client keeps {@code hasChunk}, which is a plain
 * cache lookup there. Same rule as {@link LoadedClip}.
 */
public final class LoadedTerrain {

    private LoadedTerrain() {}

    public static boolean loaded(Level level, int chunkX, int chunkZ) {
        if (level instanceof ServerLevel server) {
            return server.getChunkSource().getChunkNow(chunkX, chunkZ) != null;
        }
        return level.hasChunk(chunkX, chunkZ);
    }

    /** The chunk if it is loaded, else null; one lookup where a test plus a read costs three. */
    @javax.annotation.Nullable
    public static LevelChunk chunk(Level level, int chunkX, int chunkZ) {
        if (level instanceof ServerLevel server) return server.getChunkSource().getChunkNow(chunkX, chunkZ);
        return level.hasChunk(chunkX, chunkZ) ? level.getChunk(chunkX, chunkZ) : null;
    }

    public static boolean loadedAt(Level level, int blockX, int blockZ) {
        return loaded(level, SectionPos.blockToSectionCoord(blockX), SectionPos.blockToSectionCoord(blockZ));
    }

    /** Every chunk the block box touches. */
    public static boolean loadedBox(Level level, int minX, int minZ, int maxX, int maxZ) {
        for (int cx = SectionPos.blockToSectionCoord(minX); cx <= SectionPos.blockToSectionCoord(maxX); cx++) {
            for (int cz = SectionPos.blockToSectionCoord(minZ); cz <= SectionPos.blockToSectionCoord(maxZ); cz++) {
                if (!loaded(level, cx, cz)) return false;
            }
        }
        return true;
    }

    /** Whether a loaded section touching the box lists a matching block in its palette. False is certain, true is not. */
    public static boolean mayHold(Level level, int minX, int minY, int minZ, int maxX, int maxY, int maxZ,
            Predicate<BlockState> match) {
        int lowest = Math.max(level.getMinSection(), SectionPos.blockToSectionCoord(minY));
        int highest = Math.min(level.getMaxSection() - 1, SectionPos.blockToSectionCoord(maxY));
        for (int cx = SectionPos.blockToSectionCoord(minX); cx <= SectionPos.blockToSectionCoord(maxX); cx++) {
            for (int cz = SectionPos.blockToSectionCoord(minZ); cz <= SectionPos.blockToSectionCoord(maxZ); cz++) {
                LevelChunk chunk = chunk(level, cx, cz);
                if (chunk == null) continue;
                for (int sy = lowest; sy <= highest; sy++) {
                    LevelChunkSection section = chunk.getSection(level.getSectionIndexFromSectionY(sy));
                    if (!section.hasOnlyAir() && section.maybeHas(match)) return true;
                }
            }
        }
        return false;
    }

    public static boolean loadedAt(Level level, BlockPos pos) {
        return loadedAt(level, pos.getX(), pos.getZ());
    }
}
