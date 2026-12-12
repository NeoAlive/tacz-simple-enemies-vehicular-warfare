package com.neoalive.tacz_sewv.wing.ground;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/** Inbound aircraft may still be far outside the parking area. */
public final class StandReservations {
    private record Claim(long strip, int index, long seen) {}

    private final Map<UUID, Claim> claims = new HashMap<>();

    public void expire(long now) {
        claims.values().removeIf(c -> now - c.seen > TowerQueue.EXPIRY);
    }

    public int held(UUID id, long strip) {
        Claim c = claims.get(id);
        return c != null && c.strip == strip ? c.index : -1;
    }

    public boolean available(UUID id, long strip, int index) {
        for (var entry : claims.entrySet()) {
            Claim c = entry.getValue();
            if (c.strip == strip && c.index == index && !entry.getKey().equals(id)) return false;
        }
        return true;
    }

    public boolean reserve(UUID id, long strip, int index, long now) {
        if (!available(id, strip, index)) return false;
        claims.put(id, new Claim(strip, index, now));
        return true;
    }

    public void release(UUID id) {
        claims.remove(id);
    }
}
