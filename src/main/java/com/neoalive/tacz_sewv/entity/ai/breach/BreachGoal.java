package com.neoalive.tacz_sewv.entity.ai.breach;

import java.util.EnumSet;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.goal.Goal;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.Vec3;
import net.nekoyuni.SimpleEnemyMod.entity.unit.PmcUnitEntity;

import com.neoalive.tacz_sewv.entity.ai.breach.BreachOrders.Man;
import com.neoalive.tacz_sewv.entity.ai.breach.BreachOrders.Team;
import com.neoalive.tacz_sewv.entity.ai.breach.BreachRules.Phase;
import com.neoalive.tacz_sewv.entity.ai.cover.FootCover;
import com.neoalive.tacz_sewv.entity.ai.navigation.NavBudget;
import com.neoalive.tacz_sewv.entity.ai.support.GrenadeSupport;
import com.neoalive.tacz_sewv.entity.ai.support.PmcDownedSupport;
import com.neoalive.tacz_sewv.entity.ai.support.UnitHolster;
import com.neoalive.tacz_sewv.entity.ai.support.UnitStance;
import com.neoalive.tacz_sewv.entity.ai.support.WallCover;

/**
 * One man's part in a door breach ({@link BreachOrders}): walk to the stack, wait by the wall, open the
 * door or throw if it is his job, go through and take a place in the room.
 *
 * <p>Priority 1, MOVE only, so SEM's rifle goal keeps shooting. The doorway itself is walked by the move
 * control: a path through a one block gap with five men on it jams.
 */
public class BreachGoal extends Goal {

    private static final double WALK = 1.1;
    private static final double RUSH = 1.25;
    private static final long REPATH_TICKS = 20;
    /** Ticks a quiet opener waits with his hand on the latch. */
    private static final int LATCH_TICKS = 10;
    /** Off the middle of the gap by less than this fits through. */
    private static final double LINED_UP = 0.3;

    private final PmcUnitEntity unit;
    private long nextPath;
    private boolean tossing;
    private boolean thrown;

    public BreachGoal(PmcUnitEntity unit) {
        this.unit = unit;
        this.setFlags(EnumSet.of(Flag.MOVE));
    }

    @Override
    public boolean canUse() {
        return !this.unit.level().isClientSide() && BreachOrders.has(this.unit) && this.unit.isAlive()
                && !this.unit.isPassenger() && !PmcDownedSupport.isDowned(this.unit);
    }

    @Override
    public boolean requiresUpdateEveryTick() {
        return true;
    }

    @Override
    public void start() {
        this.nextPath = 0;
        this.tossing = false;
        this.thrown = false;
    }

    @Override
    public void stop() {
        if (this.tossing) UnitHolster.endGrenadeThrow(this.unit, this.thrown);
        this.tossing = false;
        this.unit.getNavigation().stop();
        UnitStance.order(this.unit, null);
        WallCover.leaveWall(this.unit);
        WallCover.of(this.unit).release(this.unit);
    }

    @Override
    public void tick() {
        Team team = BreachOrders.teamOf(this.unit);
        if (team == null) return;
        Man man = null;
        int turn = 0;
        for (Man m : team.men) {
            if (m.unit == this.unit) {
                man = m;
                break;
            }
            turn++;
        }
        if (man == null) return;
        if (BreachKick.active(this.unit)) {
            kick(team);
            return;
        }
        if (this.tossing) {
            toss(team);
            return;
        }
        long now = team.level.getGameTime();
        switch (team.phase) {
            case OPENING -> {
                if (team.opener() == man) breach(team, man, now);
                else hold(team, man, now);
            }
            case FRAG -> {
                if (team.opener() == man && team.fragDone == 0) startToss(team);
                else hold(team, man, now);
            }
            case ENTERING, CLEARING -> {
                // The kicker still has his boot in the door.
                int lead = team.method == BreachMethod.KICK ? BreachKick.TICKS - BreachKick.IMPACT : 0;
                boolean go = team.phase == Phase.CLEARING || now >= team.since + lead + (long) turn * BreachRules.ENTER_GAP;
                if (go && man.spot != null) enter(team, man.spot, now);
                else hold(team, man, now);
            }
            default -> hold(team, man, now);
        }
    }

    /** In the stack: back to the wall, or shooting at whatever shows itself. */
    private void hold(Team team, Man man, long now) {
        if (!WallCover.of(this.unit).claim(this.unit, man.slot) && team.phase == Phase.STACKING
                && this.unit.distanceToSqr(Vec3.atBottomCenterOf(man.slot)) < 4) {
            this.unit.getNavigation().stop();
            return;
        }
        if (!man.ready) {
            WallCover.leaveWall(this.unit);
            UnitStance.order(this.unit, UnitStance.Kind.STAND);
            walk(man.slot, WALK, now);
            return;
        }
        this.unit.getNavigation().stop();
        LivingEntity target = this.unit.getTarget();
        if (target != null && target.isAlive() && this.unit.getSensing().hasLineOfSight(target)) {
            WallCover.leaveWall(this.unit);
            return;
        }
        if (man.wall) WallCover.hide(this.unit, new FootCover.Spot(man.slot, team.site.in(), true, null), false);
        look(team.site.gap(team.level).add(0, 1.4, 0));
    }

    private void breach(Team team, Man man, long now) {
        if (team.method == BreachMethod.QUIET) {
            hold(team, man, now);
            if (now - team.since >= LATCH_TICKS) BreachOrders.open(team, this.unit, false);
            return;
        }
        upright();
        Vec3 front = Vec3.atBottomCenterOf(team.site.front());
        if (flat(front) > 0.35 * 0.35) {
            this.unit.getNavigation().stop();
            step(front, WALK);
            return;
        }
        this.unit.getNavigation().stop();
        face(team.site.in());
        BreachKick.start(this.unit);
    }

    private void kick(Team team) {
        stand();
        face(team.site.in());
        if (BreachKick.elapsed(this.unit) == BreachKick.IMPACT) BreachOrders.open(team, this.unit, true);
    }

    private void startToss(Team team) {
        String id = BreachOrders.frag(this.unit);
        if (id == null || team.fragAt == null) {
            BreachOrders.skipFrag(team);
            return;
        }
        Vec3 front = Vec3.atBottomCenterOf(team.site.front());
        if (flat(front) > 0.35 * 0.35) {
            upright();
            step(front, WALK);
            return;
        }
        this.tossing = true;
        this.thrown = false;
        UnitHolster.beginGrenadeThrow(this.unit, new ItemStack(GrenadeSupport.itemFor(id)));
    }

    private void toss(Team team) {
        stand();
        if (team.fragAt != null) face(Vec3.atBottomCenterOf(team.fragAt));
        long t = UnitHolster.tossElapsed(this.unit);
        if (!this.thrown && t >= UnitHolster.TOSS_RELEASE_TICK) {
            String id = BreachOrders.frag(this.unit);
            this.thrown = id != null && !GrenadeSupport.takeForThrow(this.unit, id).isEmpty()
                    && GrenadeSupport.throwGrenade(this.unit, id);
            if (this.thrown) BreachOrders.fragThrown(team, id);
        }
        // Out of the doorway as soon as it has left the hand.
        if (this.thrown || t < 0 || t >= UnitHolster.TOSS_RELEASE_TICK) {
            UnitHolster.endGrenadeThrow(this.unit, this.thrown);
            this.tossing = false;
            if (!this.thrown) BreachOrders.skipFrag(team);
        }
    }

    /** Line up on the gap, step through it, then a path to his place. */
    private void enter(Team team, BlockPos spot, long now) {
        WallCover.of(this.unit).release(this.unit);
        upright();
        Vec3 in = Vec3.atLowerCornerOf(team.site.in().getNormal());
        Vec3 pos = this.unit.position();
        double depth = team.site.depth(pos);
        if (depth < 0.9) {
            Vec3 gap = team.site.gap(team.level);
            double off = Math.abs((pos.x - gap.x) * in.z - (pos.z - gap.z) * in.x);
            this.unit.getNavigation().stop();
            step(depth < -0.4 && off > LINED_UP ? gap.add(in.scale(-0.95)) : gap.add(in.scale(1.2)), RUSH);
            return;
        }
        Vec3 at = Vec3.atBottomCenterOf(spot);
        if (this.unit.distanceToSqr(at) >= BreachOrders.SETTLE * BreachOrders.SETTLE) {
            walk(spot, RUSH, now);
            return;
        }
        this.unit.getNavigation().stop();
        look(team.site.gap(team.level).add(in.scale(5)).add(0, 1.4, 0));
    }

    private void upright() {
        WallCover.leaveWall(this.unit);
        UnitStance.order(this.unit, UnitStance.Kind.STAND);
    }

    private void walk(BlockPos to, double speed, long now) {
        if (now < this.nextPath && !this.unit.getNavigation().isDone()) return;
        this.nextPath = now + REPATH_TICKS;
        this.unit.getNavigation().moveTo(NavBudget.createPath(this.unit, to, 0), speed);
    }

    private void step(Vec3 to, double speed) {
        this.unit.getMoveControl().setWantedPosition(to.x, this.unit.getY(), to.z, speed);
    }

    private void stand() {
        this.unit.getNavigation().stop();
        this.unit.setZza(0.0F);
        this.unit.setXxa(0.0F);
        this.unit.setSpeed(0.0F);
    }

    private double flat(Vec3 at) {
        double dx = at.x - this.unit.getX();
        double dz = at.z - this.unit.getZ();
        return dx * dx + dz * dz;
    }

    private void look(Vec3 at) {
        LivingEntity target = this.unit.getTarget();
        if (target == null || !target.isAlive()) this.unit.getLookControl().setLookAt(at.x, at.y, at.z);
    }

    private void face(Direction dir) {
        turn(dir.toYRot(), 0.0F);
    }

    private void face(Vec3 at) {
        double dx = at.x - this.unit.getX();
        double dz = at.z - this.unit.getZ();
        double dy = at.y - this.unit.getEyeY();
        turn((float) (Mth.atan2(dz, dx) * Mth.RAD_TO_DEG) - 90.0F,
                (float) (-Mth.atan2(dy, Math.sqrt(dx * dx + dz * dz)) * Mth.RAD_TO_DEG));
    }

    // The throw reads yaw and pitch off the body, which the look control never sets.
    private void turn(float yaw, float pitch) {
        this.unit.setYRot(yaw);
        this.unit.yBodyRot = yaw;
        this.unit.yHeadRot = yaw;
        this.unit.setXRot(pitch);
    }
}
