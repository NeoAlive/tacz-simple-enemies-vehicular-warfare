package com.neoalive.tacz_sewv.wing.ground;

import java.util.LinkedHashMap;
import java.util.Map;

/** One departure at a time, nose end first. Requests gather briefly so tick order cannot pick the winner. */
public final class TowerQueue {
    public static final long EXPIRY = 100;
    public static final long GATHER = 10;
    private record Entry(double priority, long first, long seen) {}

    private final Map<Integer, Entry> waiting = new LinkedHashMap<>();
    private int holder = -1;
    private long holderSeen;
    private long closedUntil = Long.MIN_VALUE;

    public boolean request(int id, double priority, long now) {
        expire(now);
        if (holder == id) {
            holderSeen = now;
            return true;
        }
        Entry old = waiting.get(id);
        long first = old != null ? old.first() : now;
        waiting.put(id, new Entry(priority, first, now));
        if (holder != -1 || closed(now) || now - first < GATHER || position(id) != 0) return false;
        waiting.remove(id);
        holder = id;
        holderSeen = now;
        return true;
    }

    public void release(int id) {
        release(id, Long.MIN_VALUE, 0L);
    }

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

    public int position(int id) {
        if (holder == id) return 0;
        Entry self = waiting.get(id);
        if (self == null) return -1;
        int n = holder != -1 ? 1 : 0;
        boolean before = true;
        for (Entry other : waiting.values()) {
            if (other == self) before = false;
            if (other.priority > self.priority || before && other.priority == self.priority) n++;
        }
        return n;
    }

    public boolean idle() {
        return holder == -1 && waiting.isEmpty();
    }

    public boolean closed(long now) {
        return now < closedUntil;
    }

    public void expire(long now) {
        if (holder != -1 && now - holderSeen > EXPIRY) holder = -1;
        waiting.values().removeIf(e -> now - e.seen() > EXPIRY);
    }
}
