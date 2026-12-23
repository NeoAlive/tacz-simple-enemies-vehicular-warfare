package com.neoalive.tacz_sewv.entity.ai.support;

import javax.annotation.Nullable;

import com.atsuishio.superbwarfare.data.vehicle.subdata.EngineType;
import com.atsuishio.superbwarfare.entity.vehicle.base.VehicleEntity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.phys.Vec3;
import net.nekoyuni.SimpleEnemyMod.entity.unit.AbstractUnit;
import net.nekoyuni.SimpleEnemyMod.entity.unit.PmcUnitEntity;

import com.neoalive.tacz_sewv.entity.ai.core.HullFacts;
import com.neoalive.tacz_sewv.entity.ai.core.VehicleDriver;
import com.neoalive.tacz_sewv.entity.ai.core.VehicleTargeting;
import com.neoalive.tacz_sewv.entity.ai.core.gunnery.GunReach;
import com.neoalive.tacz_sewv.entity.ai.sensor.HullLocalScan;
import com.neoalive.tacz_sewv.order.FireStance;

/**
 * A hostile pressed against the hull where no manned gun can bear: run straight ahead or astern
 * until one can. Free Fire crews only, an order is never left. Looks at the hull's shared entity
 * list twice a second and only with no target held, so it adds no scan of its own.
 */
public final class BreakContact {

    private static final int LOOK_TICKS = 10;
    private static final int RUN_TICKS = 120;
    private static final int REST_TICKS = 40;
    private static final int STALL_TICKS = 30;
    /** Past this along the hull it is at the end rather than the side. */
    private static final double END_ON = 1.0;

    @Nullable private LivingEntity hugger;
    private int gear;
    private boolean turned;
    private long until;
    private Vec3 from = Vec3.ZERO;
    private long stallAt;
    private long nextLook = Long.MIN_VALUE;

    /** Whether the driver has to run, or already is. */
    public boolean pending(AbstractUnit driver, VehicleEntity hull) {
        long now = hull.level().getGameTime();
        if (this.hugger != null) {
            if (stillPressed(driver, hull, now)) return true;
            end(now, LOOK_TICKS);
            return false;
        }
        // A deadline left over from another world would otherwise never pass.
        if (now < this.nextLook && this.nextLook - now <= REST_TICKS) return false;
        this.nextLook = now + LOOK_TICKS;
        if (driver.getTarget() != null || !free(driver)
                || HullFacts.engineType(hull) == EngineType.FIXED) {
            return false;
        }
        for (LivingEntity e : HullLocalScan.livingInScanCylinder(hull)) {
            if (GunReach.near(hull, e) && VehicleTargeting.isValidHostileTarget(driver, e)
                    && !GunReach.crewReaches(hull, e)) {
                this.hugger = e;
                this.gear = 0;
                this.until = now + RUN_TICKS;
                return true;
            }
        }
        return false;
    }

    /** Drives this tick. False when both ends are blocked, and the crew does what it would have done. */
    public boolean run(VehicleEntity hull, VehicleDriver driver) {
        if (this.hugger == null) return false;
        long now = hull.level().getGameTime();
        if (this.gear == 0) {
            Vec3 bow = driver.facing();
            double along = this.hugger.position().subtract(hull.position()).dot(bow);
            this.turned = false;
            this.from = hull.position();
            this.stallAt = now + STALL_TICKS;
            this.gear = gear(along, !driver.headingBlocked(bow), !driver.headingBlocked(bow.scale(-1.0)));
        }
        if (this.gear != 0) {
            if (!stalled(hull, now) && driver.runStraight(this.gear > 0)) return true;
            if (!this.turned) {
                this.turned = true;
                this.gear = -this.gear;
                this.until = now + RUN_TICKS;
                this.stallAt = now + STALL_TICKS;
                if (driver.runStraight(this.gear > 0)) return true;
            }
        }
        driver.stop();
        end(now, REST_TICKS);
        return false;
    }

    public void clear() {
        this.hugger = null;
    }

    /** A low hull's sensor reads some walls as climbable, so headway is checked as well. */
    private boolean stalled(VehicleEntity hull, long now) {
        if (now < this.stallAt) return false;
        boolean stuck = hull.position().distanceToSqr(this.from) < 1.0;
        this.from = hull.position();
        this.stallAt = now + STALL_TICKS;
        return stuck;
    }

    private boolean stillPressed(AbstractUnit driver, VehicleEntity hull, long now) {
        LivingEntity e = this.hugger;
        LivingEntity target = driver.getTarget();
        return now < this.until && this.until - now <= RUN_TICKS
                && e.isAlive() && !e.isRemoved() && e.level() == hull.level()
                && (target == null || target == e)
                && free(driver)
                && !GunReach.crewReaches(hull, e);
    }

    private void end(long now, int rest) {
        this.hugger = null;
        this.nextLook = now + rest;
    }

    private static boolean free(AbstractUnit driver) {
        return !VehicleTargeting.underStandingOrder(driver) && !(driver instanceof PmcUnitEntity pmc && FireStance.held(pmc));
    }

    /** 1 ahead, -1 astern, 0 stay. Away from a hostile at one end, ahead from one at the side. */
    public static int gear(double along, boolean aheadClear, boolean asternClear) {
        boolean ahead = along <= END_ON;
        if (ahead ? aheadClear : asternClear) return ahead ? 1 : -1;
        if (ahead ? asternClear : aheadClear) return ahead ? -1 : 1;
        return 0;
    }
}
