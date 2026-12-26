package com.neoalive.tacz_sewv.spawn;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.function.IntUnaryOperator;

import javax.annotation.Nullable;

/**
 * Deals every entry once per cycle in shuffled order, and never opens a new cycle with the entry
 * that closed the last one. A uniform independent pick is fair but streaky: with eight entries it
 * repeats one time in eight and takes about 22 draws to show them all. Pure.
 *
 * <p>{@code rng.applyAsInt(bound)} answers in {@code [0, bound)}.
 */
public final class ShuffleBag<T> {

    private final List<T> bag = new ArrayList<>();
    private final Set<T> source = new HashSet<>();
    private final Set<T> retried = new HashSet<>();
    @Nullable
    private T last;
    @Nullable
    private T prevLast;

    /** The next entry out of {@code entries}, or null when it is empty. */
    @Nullable
    public T next(Collection<T> entries, IntUnaryOperator rng) {
        if (entries.isEmpty()) return null;
        Set<T> now = new HashSet<>(entries);
        if (!now.equals(this.source)) reconcile(now, rng);
        if (this.bag.isEmpty()) refill(rng);
        // A put back or re-added entry can leave the last dealt one at the front.
        if (this.bag.size() > 1 && this.bag.get(0).equals(this.last)) {
            T t = this.bag.get(0);
            this.bag.set(0, this.bag.get(1));
            this.bag.set(1, t);
        }
        T out = this.bag.remove(0);
        this.prevLast = this.last;
        this.last = out;
        return out;
    }

    /**
     * Returns an entry whose spawn failed to the end of this cycle, so it is still dealt after the
     * others rather than lost, and does not count as shown. Once per cycle, so an entry that always
     * fails cannot keep the cycle open.
     */
    public void putBack(T entry) {
        if (!this.source.contains(entry) || !this.retried.add(entry)) return;
        if (entry.equals(this.last)) this.last = this.prevLast;
        if (!this.bag.contains(entry)) this.bag.add(entry);
    }

    /** Entries left in the current cycle, front first. */
    public List<T> remaining() {
        return List.copyOf(this.bag);
    }

    /**
     * The entry set changed: keep what this cycle still owes, drop what left, and slot new entries
     * in at random places so an edit neither restarts the cycle nor repeats the last entry.
     */
    private void reconcile(Set<T> now, IntUnaryOperator rng) {
        this.bag.retainAll(now);
        for (T e : now) {
            if (this.source.contains(e)) continue;
            this.bag.add(rng.applyAsInt(this.bag.size() + 1), e);
        }
        this.source.clear();
        this.source.addAll(now);
    }

    private void refill(IntUnaryOperator rng) {
        this.retried.clear();
        this.bag.addAll(this.source);
        int lastAt = this.last == null || this.bag.size() < 2 ? -1 : this.bag.indexOf(this.last);
        if (lastAt < 0) {
            shuffle(this.bag, rng);
            return;
        }
        // Uniform first pick among the entries that are not last, then Fisher Yates the rest.
        int pick = rng.applyAsInt(this.bag.size() - 1);
        if (pick >= lastAt) pick++;
        T first = this.bag.remove(pick);
        shuffle(this.bag, rng);
        this.bag.add(0, first);
    }

    private static <T> void shuffle(List<T> list, IntUnaryOperator rng) {
        for (int i = list.size() - 1; i > 0; i--) {
            int j = rng.applyAsInt(i + 1);
            T t = list.get(i);
            list.set(i, list.get(j));
            list.set(j, t);
        }
    }
}
