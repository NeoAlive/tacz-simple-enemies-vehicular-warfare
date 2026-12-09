package com.neoalive.tacz_sewv.entity.ai.sensor;

import net.minecraft.tags.BlockTags;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.Nullable;

import com.neoalive.tacz_sewv.util.LoadedClip;

/**
 * Three-way block sight for contacts: clear engage, foliage-only (uncertain — something is
 * there but identity is not), or hard-blocked.
 *
 * <p>Vanilla {@code hasLineOfSight} is binary and treats leaves as solid. Foliage-only is the
 * {@code DISTANT_CONTACT} case: feed {@link AwarenessCues}, never {@code setTarget}.
 */
public final class ContactSight {

    public enum Kind {
        /** No block between eyes — may still be hull-occluded by {@code hasLineOfSight}. */
        CLEAR,
        /** Only {@link BlockTags#LEAVES} on the ray — presence without a lock. */
        UNCERTAIN,
        /** At least one non-leaf collider on the ray. */
        BLOCKED
    }

    private static final int MAX_SKIPS = 24;
    private static final double NUDGE = 0.05;

    private ContactSight() {}

    /** Vanilla's {@code hasLineOfSight} answers false past 128 blocks eye to eye, whatever is between. */
    private static final double VANILLA_SIGHT_SQ = 127.0 * 127.0;

    /**
     * Line of sight without vanilla's range cutoff. Inside it, the cached sensing (which also counts
     * hulls in the way); past it, this block ray. An aircraft 200 blocks above its targets saw
     * nothing at all through vanilla: every crew sight gate is behind this.
     */
    public static boolean sees(Mob from, LivingEntity to) {
        if (from.getEyePosition().distanceToSqr(to.getEyePosition()) <= VANILLA_SIGHT_SQ) {
            return from.getSensing().hasLineOfSight(to);
        }
        if (from.level().isClientSide()) return between(from, to) == Kind.CLEAR;
        // A crew asks this every tick for the target it holds; the long ray is reused briefly.
        long now = from.level().getGameTime();
        long[] memo = FAR_MEMO.get(from);
        if (memo != null && memo[0] == to.getId() && now - memo[1] < FAR_MEMO_TICKS && now >= memo[1]) return memo[2] != 0;
        boolean clear = between(from, to) == Kind.CLEAR;
        if (memo == null) FAR_MEMO.put(from, memo = new long[3]);
        memo[0] = to.getId();
        memo[1] = now;
        memo[2] = clear ? 1 : 0;
        return clear;
    }

    /** How long a long-range answer is reused, game ticks. Server thread only. */
    private static final long FAR_MEMO_TICKS = 4;
    private static final java.util.Map<Mob, long[]> FAR_MEMO = new java.util.WeakHashMap<>();

    public static Kind between(LivingEntity from, LivingEntity to) {
        return between(from.level(), from.getEyePosition(), to.getEyePosition(), from);
    }

    public static Kind between(Level level, Vec3 from, Vec3 to, @Nullable Entity context) {
        Vec3 cursor = from;
        Vec3 span = to.subtract(from);
        double len = span.length();
        if (len < 1.0E-4) return Kind.CLEAR;
        Vec3 step = span.scale(1.0 / len);
        boolean foliage = false;

        for (int i = 0; i < MAX_SKIPS; i++) {
            // Never loads a chunk: a wide-scan sight line can span hundreds of blocks.
            HitResult hit = LoadedClip.clip(level, new ClipContext(
                    cursor, to, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, context));
            if (hit.getType() == HitResult.Type.MISS) {
                return foliage ? Kind.UNCERTAIN : Kind.CLEAR;
            }
            if (!(hit instanceof BlockHitResult blockHit)) return Kind.BLOCKED;
            BlockState state = level.getBlockState(blockHit.getBlockPos());
            if (!state.is(BlockTags.LEAVES)) return Kind.BLOCKED;
            foliage = true;
            cursor = blockHit.getLocation().add(step.scale(NUDGE));
            if (cursor.distanceToSqr(to) < NUDGE * NUDGE) return Kind.UNCERTAIN;
        }
        return Kind.BLOCKED;
    }
}
