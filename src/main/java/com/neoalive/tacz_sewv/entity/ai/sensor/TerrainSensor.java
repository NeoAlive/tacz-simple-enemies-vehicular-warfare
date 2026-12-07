package com.neoalive.tacz_sewv.entity.ai.sensor;

import java.util.List;

import com.atsuishio.superbwarfare.entity.vehicle.base.VehicleEntity;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.nekoyuni.SimpleEnemyMod.entity.unit.AbstractUnit;
import org.joml.Vector3f;

import com.neoalive.tacz_sewv.entity.ai.core.HullInput;
import com.neoalive.tacz_sewv.entity.ai.core.HullProfile;
import com.neoalive.tacz_sewv.entity.ai.core.SbwHullInput;
import com.neoalive.tacz_sewv.entity.ai.core.VehicleTargeting;

/**
 * "Can this hull travel that way?" — the shared shape of the ground
 * ({@link GroundTerrainSensor}) and airborne ({@link AirTerrainSensor}) obstacle sensors.
 *
 * <p>What both do the same way, and what lives here:
 *
 * <ul>
 * <li><b>The whisker fan / context map.</b> Probe the bearing we actually want; if it is
 *     blocked, fan out to alternating flanks (air) or fill interest/danger maps (ground)
 *     and take a clear heading. A fully blocked forward cone answers null, which each goal
 *     handles in the way its medium allows — a ground hull turns in place at the edge, an
 *     aircraft climbs over.</li>
 * <li><b>The entity obstacle cache.</b> Other hulls are entities, so no block probe can see
 *     them; they have to be queried and their boxes pre-inflated by our own half-width, so a
 *     centerline point probe stands in for sweeping the full hull width along the bearing.
 *     The fan probes up to seven headings a tick and every one consults the list, so it is
 *     built at most once per tick — and rebuilt within a tick only if a longer probe than
 *     the one it was built for comes along, rather than silently missing traffic near the
 *     far end of the fan.</li>
 * </ul>
 *
 * <p>What each medium answers for itself is {@link #headingClear} (what counts as a hazard)
 * and {@link #buildObstacles} (which hulls count, and how much room they need).
 */
public abstract class TerrainSensor {

    /** Preferred bearing first, then alternating flanks at growing deflection. */
    protected static final double[] WHISKER_OFFSETS_DEG = {0.0, 25.0, -25.0, 50.0, -50.0, 75.0, -75.0};
    private static final double HARD_TURN_DEG = 25.0;

    protected final AbstractUnit unit;
    protected Entity vehicle;
    /** Facing comes from here, so a non-SBW hull answers it its own way. */
    protected HullInput input;
    /** Non-null only for a hull attached through a {@link HullProfile} (not an SBW hull). */
    protected HullProfile profile;

    private long obstacleCacheTime = Long.MIN_VALUE;
    private double obstacleCacheReach = -1.0;
    private List<AABB> obstacleCache = List.of();

    protected TerrainSensor(AbstractUnit unit) {
        this.unit = unit;
    }

    /** Keyed on identity, so calling it every tick costs one comparison. */
    public final void attach(VehicleEntity v) {
        if (this.vehicle == v) return;
        this.vehicle = v;
        this.input = new SbwHullInput(v);
        this.profile = null;
        onAttach(v);
        dropCache();
    }

    /** A hull that is not an SBW one; its size and mobility come from {@code p}. */
    public final void attach(Entity hull, HullInput in, HullProfile p) {
        if (this.vehicle == hull) return;
        this.vehicle = hull;
        this.input = in;
        this.profile = p;
        onAttachProfile(hull, p);
        dropCache();
    }

    public final void clear() {
        this.vehicle = null;
        this.input = null;
        this.profile = null;
        dropCache();
    }

    /** Absolute game time — for caches that key off the same tick the whisker runs on. */
    public final long gameTime() {
        return this.unit.level().getGameTime();
    }

    /** Hook for per-hull facts a subclass resolves once rather than per probe. */
    protected void onAttach(VehicleEntity v) {}

    /** {@link #onAttach} for a profiled (non-SBW) hull. */
    protected void onAttachProfile(Entity hull, HullProfile p) {}

    /**
     * The nearest clear bearing to {@code desired}, or null when the whole forward cone is
     * blocked. A zero-length request (already on the point) is passed straight back.
     */
    public Vec3 chooseClearBearing(Vec3 desired, double probeDistance) {
        return chooseClearBearing(desired, probeDistance, false);
    }

    public Vec3 chooseClearBearing(Vec3 desired, double probeDistance, boolean stuck) {
        if (desired.lengthSqr() < 1.0E-8) return desired;
        boolean wide = stuck || isHardTurn(desired);
        int start = 0;
        int end = wide ? WHISKER_OFFSETS_DEG.length : 1;
        for (int i = start; i < end; i++) {
            double offDeg = WHISKER_OFFSETS_DEG[i];
            Vec3 candidate = VehicleTargeting.rotateY(desired, Math.toRadians(offDeg));
            if (headingClear(candidate, probeDistance)) return candidate;
        }
        if (!wide) {
            for (int i = 1; i < WHISKER_OFFSETS_DEG.length; i++) {
                double offDeg = WHISKER_OFFSETS_DEG[i];
                Vec3 candidate = VehicleTargeting.rotateY(desired, Math.toRadians(offDeg));
                if (headingClear(candidate, probeDistance)) return candidate;
            }
        }
        return null;
    }

    private boolean isHardTurn(Vec3 desired) {
        Vector3f forward = this.input.forwardDirection().normalize();
        return Math.abs(Math.toDegrees(VehicleTargeting.signedAngleTo(forward, desired))) >= HARD_TURN_DEG;
    }

    /** True when travelling {@code distance} blocks along {@code dir} crosses nothing to avoid. */
    public abstract boolean headingClear(Vec3 dir, double distance);

    /** Every hull to steer around, each box already inflated by the room we need beside it. */
    protected abstract List<AABB> buildObstacles(double reach);

    protected final List<AABB> obstacles(double reach) {
        long now = this.unit.level().getGameTime();
        if (now != this.obstacleCacheTime || reach > this.obstacleCacheReach) {
            this.obstacleCacheTime = now;
            this.obstacleCacheReach = reach;
            this.obstacleCache = buildObstacles(reach);
        }
        return this.obstacleCache;
    }

    /** Own ground plan for peer clearance: the collision box, or a round one for a profiled hull. */
    protected final com.neoalive.tacz_sewv.entity.ai.navigation.VehicleOrca.Footprint selfFootprint() {
        return this.profile != null
                ? com.neoalive.tacz_sewv.entity.ai.navigation.VehicleOrca.Footprint.round(halfWidth())
                : com.neoalive.tacz_sewv.entity.ai.navigation.VehiclePeerSpacing.footprintOf(this.vehicle);
    }

    /** The hull this sensor is attached to. */
    public final Entity hull() {
        return this.vehicle;
    }

    protected final double halfWidth() {
        return (this.profile != null ? this.profile.width() : this.vehicle.getBbWidth()) / 2.0;
    }

    private void dropCache() {
        this.obstacleCacheTime = Long.MIN_VALUE;
        this.obstacleCacheReach = -1.0;
        this.obstacleCache = List.of();
    }
}
