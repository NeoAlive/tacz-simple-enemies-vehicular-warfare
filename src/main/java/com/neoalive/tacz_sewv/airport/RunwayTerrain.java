package com.neoalive.tacz_sewv.airport;

import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.Map;
import java.util.WeakHashMap;

import net.minecraft.world.level.Level;

import com.neoalive.tacz_sewv.entity.ai.support.AirframeSupport;
import com.neoalive.tacz_sewv.wing.ground.Runway;

/** Sample only the requested legs, sharing loaded columns for one second. */
public final class RunwayTerrain {
    private static final Map<Level, Map<Runway, RunwayTerrain>> CACHE = new WeakHashMap<>();
    private static final int STEP = 4;
    private final Map<Integer, Integer> heights = new HashMap<>();
    private final long sampled;
    private final Runway rw;

    private RunwayTerrain(long now, Runway rw) {
        this.sampled = now;
        this.rw = rw;
    }

    public static RunwayTerrain read(Level level, Runway rw) {
        var map = CACHE.computeIfAbsent(level, k -> new IdentityHashMap<>());
        map.values().removeIf(t -> level.getGameTime() - t.sampled >= 20);
        return map.computeIfAbsent(rw, k -> new RunwayTerrain(level.getGameTime(), rw));
    }

    private int sample(Level level, int along) {
        int top = Integer.MIN_VALUE;
        for (int side = -1; side <= 1; side++) {
            double across = rw.laneAcross() + side * Math.min(5, 0.8 * rw.laneHalf());
            int y = AirframeSupport.surfaceAtLoaded(level, (int) Math.floor(rw.x(along, across)),
                    (int) Math.floor(rw.z(along, across)));
            top = Math.max(top, y);
        }
        return top;
    }

    public int top(Level level, double start, double end) {
        int result = Integer.MIN_VALUE;
        int first = (int) Math.floor(start / STEP);
        int last = (int) Math.ceil(end / STEP);
        for (int i = first; i <= last; i++) {
            result = Math.max(result, heights.computeIfAbsent(i, k -> sample(level, k * STEP)));
        }
        return result;
    }

    public double clearFinal(Level level, double aim, double slope, double wanted) {
        for (double d = STEP; d <= wanted; d += STEP) {
            int y = top(level, aim - d, aim - d + STEP);
            if (y > rw.y() + 2 && y + 3 > rw.y() + d * slope) return Math.max(0, d - 12);
        }
        return wanted;
    }
}
