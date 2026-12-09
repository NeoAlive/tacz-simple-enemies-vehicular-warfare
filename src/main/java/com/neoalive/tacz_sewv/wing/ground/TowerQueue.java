package com.neoalive.tacz_sewv.wing.ground;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * One strip's traffic: exactly one aircraft holds the lane (a landing from final until it has
 * stopped, or a departure from lineup until it is airborne), and the rest wait in order, arrivals
 * ahead of departures, otherwise first come. Every holder and waiter checks in each time it asks;
 * one that stops asking (dead, unloaded, gone elsewhere) expires, so nothing has to clean up after it.
 */
public final class TowerQueue {

    public enum Kind { ARRIVAL, DEPARTURE }

    /** A waiter or holder that has not asked for this long is dropped, ticks. */
    public static final long EXPIRY = 100;

    private record Entry(Kind kind, long since, long seen) {}

    private final Map<Integer, Entry> waiting = new LinkedHashMap<>();
    private int holder = -1;
    private long holderSeen;
    /** Nobody gets the lane before this game time: the spacing after a departure. */
    private long closedUntil = Long.MIN_VALUE;

    /** Ask for the lane; true when this aircraft holds it. */
    public boolean request(int id, Kind kind, long now) {
        expire(now);
        if (holder == id) {
            holderSeen = now;
            return true;
        }
        Entry e = waiting.get(id);
        waiting.put(id, new Entry(kind, e == null ? now : e.since(), now));
        if (holder != -1 || now < closedUntil) return false;
        if (first() != id) return false;
        waiting.remove(id);
        holder = id;
        holderSeen = now;
        return true;
    }

    /** Give the lane up (a departure airborne, an arrival stopped and clear). */
    public void release(int id) {
        release(id, Long.MIN_VALUE, 0L);
    }

    /** As above, and keep the lane closed for {@code gap} ticks: the next aircraft waits its spacing. */
    public void release(int id, long now, long gap) {
        if (holder == id) {
            holder = -1;
            if (gap > 0) closedUntil = Math.max(closedUntil, now + gap);
        }
        waiting.remove(id);
    }

    public int holder() {
        return holder;
    }

    /** Aircraft ahead of {@code id}, holder included; -1 when it is not waiting. */
    public int position(int id) {
        if (holder == id) return 0;
        if (!waiting.containsKey(id)) return -1;
        int n = holder != -1 ? 1 : 0;
        for (int other : order()) {
            if (other == id) return n;
            n++;
        }
        return n;
    }

    public boolean idle() {
        return holder == -1 && waiting.isEmpty();
    }

    /** Closed for spacing at {@code now}. */
    public boolean closed(long now) {
        return now < closedUntil;
    }

    /** Drop whoever stopped asking. */
    public void expire(long now) {
        if (holder != -1 && now - holderSeen > EXPIRY) holder = -1;
        waiting.values().removeIf(e -> now - e.seen() > EXPIRY);
    }

    private int first() {
        List<Integer> o = order();
        return o.isEmpty() ? -1 : o.get(0);
    }

    private List<Integer> order() {
        List<Integer> out = new ArrayList<>(waiting.size());
        for (Kind k : Kind.values()) {
            waiting.entrySet().stream()
                    .filter(e -> e.getValue().kind() == k)
                    .sorted((a, b) -> Long.compare(a.getValue().since(), b.getValue().since()))
                    .forEach(e -> out.add(e.getKey()));
        }
        return out;
    }
}
