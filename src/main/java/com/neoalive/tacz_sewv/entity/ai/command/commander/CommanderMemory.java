package com.neoalive.tacz_sewv.entity.ai.command.commander;

import java.util.ArrayDeque;
import java.util.HashMap;
import java.util.Map;

import javax.annotation.Nullable;

import net.minecraft.world.phys.Vec3;

/** What one commander remembers between decisions. Lives on the entity and is not saved: he starts fresh. */
public final class CommanderMemory {

    static final long NEVER = Long.MIN_VALUE;
    private static final long LOSS_WINDOW = 1200;

    long attackedAt = NEVER;
    long contactAt = NEVER;
    long idleSince = NEVER;
    long orderedAt = NEVER;
    long nextDecision = NEVER;
    @Nullable Vec3 lastContact;
    /** Something happened that cannot wait for the next decision. */
    boolean alert;
    private final long[] ready = new long[CommanderOrder.VALUES.length];
    private final ArrayDeque<Long> losses = new ArrayDeque<>();
    /** Man to the hull he was ordered out of. */
    final Map<Integer, Integer> dismounted = new HashMap<>();
    /** Where each known enemy was and since when. */
    final Map<Integer, Track> tracks = new HashMap<>();

    record Track(double x, double z, long since, double dist, long seenAt) {}

    public void onAttacked(long now) {
        if (age(this.attackedAt, now) > 200) this.alert = true;
        this.attackedAt = now;
    }

    public void onLoss(long now) {
        this.losses.add(now);
        this.alert = true;
    }

    int recentLosses(long now) {
        this.losses.removeIf(t -> age(t, now) > LOSS_WINDOW);
        return this.losses.size();
    }

    boolean ready(CommanderOrder order, long now) {
        return this.ready[order.ordinal()] <= now;
    }

    void coolDown(CommanderOrder order, long until) {
        this.ready[order.ordinal()] = until;
    }

    /** Ticks since {@code at}, infinite for never and for a clock that ran backwards. */
    static double age(long at, long now) {
        return at == NEVER || at > now ? Double.POSITIVE_INFINITY : now - at;
    }
}
