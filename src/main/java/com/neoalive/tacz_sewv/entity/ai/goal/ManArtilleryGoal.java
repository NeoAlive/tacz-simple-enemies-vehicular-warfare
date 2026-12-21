package com.neoalive.tacz_sewv.entity.ai.goal;

import java.util.EnumSet;
import java.util.UUID;

import com.atsuishio.superbwarfare.data.gun.GunData;
import com.atsuishio.superbwarfare.data.gun.GunProp;
import com.atsuishio.superbwarfare.entity.vehicle.base.ArtilleryEntity;
import com.atsuishio.superbwarfare.entity.vehicle.base.VehicleEntity;
import com.mojang.logging.LogUtils;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.goal.Goal;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.phys.Vec3;
import net.nekoyuni.SimpleEnemyMod.entity.unit.AbstractUnit;
import org.slf4j.Logger;

import com.neoalive.tacz_sewv.compat.fcp.FcpCompat;
import com.neoalive.tacz_sewv.config.EasyMode;
import com.neoalive.tacz_sewv.config.SewvConfig;
import com.neoalive.tacz_sewv.entity.ai.support.ArtilleryEnvelope;
import com.neoalive.tacz_sewv.entity.ai.support.ArtilleryEnvelopeReport;
import com.neoalive.tacz_sewv.entity.ai.support.ArtilleryProcedure;
import com.neoalive.tacz_sewv.entity.ai.support.ArtillerySupport;
import com.neoalive.tacz_sewv.util.ChunkTicket;
import com.neoalive.tacz_sewv.util.ImpactTickets;
import com.neoalive.tacz_sewv.util.TurretAim;

/**
 * Fires an artillery-class hull on a fire-mission / radio designation. It does not free-fight:
 * without an aimpoint this goal is idle. Two procedures:
 *
 * <ul>
 *   <li>Ballistic ({@link ArtilleryProcedure#TUBE}, {@link ArtilleryProcedure#ROCKET_SALVO}): fires
 *       once the real barrel is within {@code artilleryAimToleranceDeg} of the solution. The gun is
 *       laid by {@code MixinArtilleryShootVec} + {@code MixinVehicleMissileAim}, not here. A rocket
 *       launcher ripples at its own rate of fire and displaces after the salvo.</li>
 *   <li>{@link ArtilleryProcedure#GUIDED_COORD} (HIMARS): coordinate mode only, one missile per
 *       armed shot; the hull lays and releases it itself.</li>
 * </ul>
 */
public class ManArtilleryGoal extends Goal {

    private static final Logger LOGGER = LogUtils.getLogger();
    private static final int CHUNK_REFRESH_TICKS = 60;
    private static final int SHOT_COOLDOWN_TICKS = 40;
    /** Past each shot; a 45° lob at 1000 blocks flies ~183 ticks. */
    private static final long IMPACT_HOLD_TICKS = 400L;
    /** Measured order of a HIMARS missile's cruise speed (blocks/tick), for the impact hold only. */
    private static final double HIMARS_CRUISE = 6.0;

    private final AbstractUnit unit;
    private final ChunkTicket hullChunk = new ChunkTicket(ChunkTicket.Kind.ARTILLERY);

    private long nextShotTime;
    private long nextChunkRefresh;
    /** Rounds fired in the current salvo. */
    private int salvoFired;
    private Vec3 lastAim;

    public ManArtilleryGoal(AbstractUnit unit) {
        this.unit = unit;
        this.setFlags(EnumSet.noneOf(Flag.class));
    }

    @Override
    public boolean requiresUpdateEveryTick() {
        return true;
    }

    @Override
    public boolean canUse() {
        if (this.unit.level().isClientSide()) return false;
        return ArtillerySupport.isCrewing(this.unit) && ArtillerySupport.hasFireWork(this.unit);
    }

    @Override
    public boolean canContinueToUse() {
        return canUse();
    }

    @Override
    public void stop() {
        if (this.unit.getVehicle() instanceof VehicleEntity hull) {
            this.hullChunk.release(hull);
            // A salvo cut short by the mission ending still moves the launcher.
            if (this.salvoFired > 0 && this.lastAim != null) ArtillerySupport.startScoot(hull, this.lastAim);
        }
        this.salvoFired = 0;
        this.lastAim = null;
    }

    @Override
    public void tick() {
        if (!(this.unit.getVehicle() instanceof VehicleEntity hull)) return;
        if (hull.isWreck()) return;

        maybeHoldChunk(hull);

        Vec3 aim = ArtillerySupport.aimpoint(this.unit);
        if (aim == null) return;
        this.lastAim = aim;

        ArtilleryEnvelope.Verdict verdict = ArtillerySupport.envelope(hull, this.unit, aim);
        if (verdict != null && isGunner(hull)) ArtilleryEnvelopeReport.update(hull, this.unit, verdict);

        if (ArtillerySupport.procedureOf(hull) == ArtilleryProcedure.GUIDED_COORD) {
            tickGuided(hull, aim, verdict);
        } else if (hull instanceof ArtilleryEntity art) {
            tickBallistic(art, aim, verdict);
        } else if (ArtillerySupport.m270Hull(hull)) {
            tickM270(hull, aim, verdict);
        }
    }

    private boolean isGunner(VehicleEntity hull) {
        return ArtillerySupport.gunnerOf(hull) == this.unit;
    }

    private void tickBallistic(ArtilleryEntity hull, Vec3 aim, ArtilleryEnvelope.Verdict verdict) {
        // Re-solved every tick from the live aimpoint; the mixins lay the gun off the same solve.
        // The gate is the REAL barrel, never shootVec (which is just the demand).
        LivingEntity shooter = this.unit;
        Vec3 launch = ArtillerySupport.solve(hull, shooter, aim);
        if (launch == null) {
            ArtillerySupport.debugLine(hull, this.unit, aim, null, "N:" + kindOf(verdict));
            return;
        }
        if (verdict != null && verdict.kind() == ArtilleryEnvelope.Kind.TRAVERSE) {
            ArtillerySupport.debugLine(hull, this.unit, aim, launch, "N:traverse");
            return;
        }
        double tolerance = SewvConfig.ARTILLERY_AIM_TOLERANCE_DEG.get();
        if (ArtillerySupport.angleDeg(hull.getBarrelVector(1.0F), launch) > tolerance) {
            ArtillerySupport.debugLine(hull, this.unit, aim, launch, "N:aim");
            return;
        }

        long now = this.unit.level().getGameTime();
        if (now < this.nextShotTime) {
            ArtillerySupport.debugLine(hull, this.unit, aim, launch, "N:cooldown");
            return;
        }

        try {
            if (!hull.canShoot(shooter)) {
                ArtillerySupport.debugLine(hull, this.unit, aim, launch, "N:canShoot");
                return;
            }
            String weapon = ArtillerySupport.weaponOf(hull, shooter);
            // Third argument is a target POSITION (missile guidance), not a direction.
            hull.vehicleShoot(shooter, weapon, aim);
            holdImpactChunk(aim, now, IMPACT_HOLD_TICKS);
            afterShot(hull, weapon, aim, now);
            ArtillerySupport.debugLine(hull, this.unit, aim, launch, "Y");
        } catch (Throwable ignored) {
            // Gun/ammo path unavailable — wait and retry.
            ArtillerySupport.debugLine(hull, this.unit, aim, launch, "N:error");
        }
    }

    private void tickM270(VehicleEntity hull, Vec3 aim, ArtilleryEnvelope.Verdict verdict) {
        Vec3 launch = ArtillerySupport.solveVehicle(hull, this.unit, aim);
        if (launch == null) return;
        TurretAim.lay(hull, launch);
        if (verdict != null && verdict.kind() == ArtilleryEnvelope.Kind.TRAVERSE) return;
        double tolerance = SewvConfig.ARTILLERY_AIM_TOLERANCE_DEG.get();
        if (ArtillerySupport.angleDeg(hull.getBarrelVector(1.0F), launch) > tolerance) return;
        long now = this.unit.level().getGameTime();
        if (now < this.nextShotTime) return;
        try {
            if (!hull.canShoot(this.unit)) return;
            String weapon = ArtillerySupport.weaponOf(hull, this.unit);
            hull.vehicleShoot(this.unit, weapon, aim);
            holdImpactChunk(aim, now, IMPACT_HOLD_TICKS);
            afterShot(hull, weapon, aim, now);
        } catch (Throwable ignored) {
        }
    }

    private void tickGuided(VehicleEntity hull, Vec3 aim, ArtilleryEnvelope.Verdict verdict) {
        // A TV missile needs a player pilot; fired by a mob it flies straight. Coordinate mode only.
        if (!FcpCompat.himarsCoordinateMode(hull)) {
            FcpCompat.himarsSelectCoordinateMode(hull, this.unit);
            guidedDebug(hull, aim, "N:mode");
            return;
        }
        if (verdict != null && !verdict.fires()) {
            guidedDebug(hull, aim, "N:" + kindOf(verdict));
            return;
        }
        long now = this.unit.level().getGameTime();
        if (now < this.nextShotTime || FcpCompat.himarsShotPending(hull)) {
            guidedDebug(hull, aim, "N:cooldown");
            return;
        }
        try {
            if (!hull.canShoot(this.unit)) {
                guidedDebug(hull, aim, "N:canShoot");
                return;
            }
            // The UUID overload: the only one HIMARS overrides, and the one that arms a coordinate shot.
            hull.vehicleShoot(this.unit, (UUID) null, aim);
            double dist = Math.sqrt(hull.distanceToSqr(aim));
            holdImpactChunk(aim, now, (long) (dist / HIMARS_CRUISE) + 200L);
            afterShot(hull, ArtillerySupport.weaponOf(hull, this.unit), aim, now);
            guidedDebug(hull, aim, "Y");
        } catch (Throwable ignored) {
            guidedDebug(hull, aim, "N:error");
        }
    }

    /** Cadence and the end of a salvo. A gun keeps its fixed pause; a launcher ripples. */
    private void afterShot(VehicleEntity hull, String weapon, Vec3 aim, long now) {
        ArtilleryProcedure procedure = ArtillerySupport.procedureOf(hull);
        int interval = SHOT_COOLDOWN_TICKS;
        if (procedure.salvo()) {
            GunData data = hull.getGunData(weapon);
            double rpm = data == null ? 0.0 : ((Number) data.get(GunProp.RPM)).doubleValue();
            interval = ArtilleryEnvelope.salvoIntervalTicks(rpm, SHOT_COOLDOWN_TICKS);
        }
        this.nextShotTime = now + EasyMode.crewServedTicks(this.unit, interval);
        if (!procedure.salvo()) return;

        this.salvoFired++;
        int cap = SewvConfig.ARTILLERY_SALVO_ROUNDS.get();
        boolean empty = hull.getAmmoCount(weapon) <= 0;
        if (empty || (cap > 0 && this.salvoFired >= cap)) {
            this.salvoFired = 0;
            ArtillerySupport.startScoot(hull, aim);
        }
    }

    private static String kindOf(ArtilleryEnvelope.Verdict v) {
        return v == null ? "nosolution" : v.kind().name().toLowerCase(java.util.Locale.ROOT);
    }

    private void guidedDebug(VehicleEntity hull, Vec3 aim, String fire) {
        if (!ArtillerySupport.debug) return;
        LOGGER.info("[sewv-artillery] t={} hull=#{} guided aim={},{},{} dist={} coord={} pending={} ammo={} fire={}",
                this.unit.level().getGameTime(), hull.getId(),
                Math.round(aim.x), Math.round(aim.y), Math.round(aim.z),
                Math.round(Math.sqrt(hull.distanceToSqr(aim))),
                FcpCompat.himarsCoordinateMode(hull), FcpCompat.himarsShotPending(hull),
                hull.getAmmoCount(ArtillerySupport.weaponOf(hull, this.unit)), fire);
    }

    /**
     * Keeps the far end ticking for as long as the gun fires, not just for the radio call's window:
     * a shell flying into an unloaded chunk freezes there, and after a reboot the call's own hold
     * is gone while the (persisted) mission is not.
     */
    private void holdImpactChunk(Vec3 aim, long now, long ticks) {
        if (!SewvConfig.ARTILLERY_CHUNK_LOADING.get()) return;
        if (!(this.unit.level() instanceof ServerLevel level)) return;
        ImpactTickets.hold(level, new ChunkPos(BlockPos.containing(aim)), now + ticks);
    }

    private void maybeHoldChunk(VehicleEntity hull) {
        if (!SewvConfig.ARTILLERY_CHUNK_LOADING.get()) {
            this.hullChunk.release(hull);
            return;
        }
        long now = this.unit.level().getGameTime();
        if (now < this.nextChunkRefresh) return;
        this.nextChunkRefresh = now + CHUNK_REFRESH_TICKS;
        this.hullChunk.follow(hull);
    }
}
