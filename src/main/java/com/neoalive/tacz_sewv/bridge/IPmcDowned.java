package com.neoalive.tacz_sewv.bridge;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.entity.Entity;

import com.neoalive.tacz_sewv.entity.ai.support.DownedClips;

/**
 * Downed (bleeding out, not dead) state for a PMC unit — this mod's own mechanic, and it never
 * touches PlayerReviveMod's own API. That mod's {@code IBleeding} capability is attached only to
 * {@code Player} entities ({@code AttachCapabilitiesEvent<Entity>} gates on {@code instanceof
 * Player}), so an NPC can never hold it. It is nonetheless gated on PlayerReviveMod's presence
 * ({@code PmcDownedSupport#onDeath}, {@code MixinPmcUnitEntity}'s goal-add gate) — see
 * {@code PmcDownedSupport}'s class doc for why. Only {@code PmcUnitEntity} implements this
 * ({@code MixinPmcUnitEntity}) — RU/US never go down, they simply die.
 *
 * <p>Persistent rather than a transient mixin field, same reasoning as {@link IHelicopterPilot}'s
 * flight command: a downed PMC must still be downed after a chunk reload, not silently revert to
 * normal (and re-trigger the same lethal hit as a fresh, un-cancellable death) because a transient
 * flag reset to {@code false}. The deadline is an absolute game time, not a countdown, so it
 * survives save/load meaning the same moment — same shape as {@code bridge/FireMission}'s deadline.
 *
 * <p>{@code sewv$isDowned}, {@code sewv$setDowned} and {@code sewv$downedDeadline} are the durable,
 * server side state. The clip and its two times are what the client replays, held in
 * {@code SynchedEntityData} by {@code MixinPmcUnitEntity}. The clip and its start are also in NBT, and
 * {@code DownedGoal} puts them back after a reload.
 */
public interface IPmcDowned {

    String TAG_DOWNED = "sewv_pmc_downed";
    String TAG_DOWNED_DEADLINE = "sewv_pmc_downed_deadline";
    String TAG_DOWNED_CLIP = "sewv_pmc_downed_clip";
    String TAG_DOWNED_AT = "sewv_pmc_downed_at";

    default boolean sewv$isDowned() {
        return ((Entity) this).getPersistentData().getBoolean(TAG_DOWNED);
    }

    /** {@code deadline} is an absolute game time — the moment an unrevived unit dies for real. */
    default void sewv$setDowned(boolean downed, long deadline) {
        CompoundTag tag = ((Entity) this).getPersistentData();
        tag.putBoolean(TAG_DOWNED, downed);
        tag.putLong(TAG_DOWNED_DEADLINE, deadline);
    }

    default long sewv$downedDeadline() {
        return ((Entity) this).getPersistentData().getLong(TAG_DOWNED_DEADLINE);
    }

    /**
     * What anyone looking at the unit sees: true from the fall until it is back on its feet, so it
     * outlasts {@link #sewv$isDowned()} by the get up clip.
     */
    default boolean sewv$isDownedSynced() {
        return DownedClips.active(sewv$downedClip(), sewv$risenAt(), ((Entity) this).level().getGameTime());
    }

    byte sewv$downedClip();

    long sewv$downedAt();

    /** Game time of the revive, or -1 while down. */
    long sewv$risenAt();

    void sewv$setDownedClip(byte clip, long downedAt, long risenAt);

    /** Starts a fall, and remembers it for a reload. */
    default void sewv$fall(byte clip, long at) {
        CompoundTag tag = ((Entity) this).getPersistentData();
        tag.putByte(TAG_DOWNED_CLIP, clip);
        tag.putLong(TAG_DOWNED_AT, at);
        sewv$setDownedClip(clip, at, -1L);
    }

    /** Puts a saved fall back. A save from before the clips were numbered lies on its back. */
    default void sewv$restoreFall() {
        if (sewv$downedClip() != DownedClips.NONE && sewv$risenAt() < 0) return;
        CompoundTag tag = ((Entity) this).getPersistentData();
        sewv$setDownedClip((byte) Math.max(1, tag.getByte(TAG_DOWNED_CLIP)), tag.getLong(TAG_DOWNED_AT), -1L);
    }
}
