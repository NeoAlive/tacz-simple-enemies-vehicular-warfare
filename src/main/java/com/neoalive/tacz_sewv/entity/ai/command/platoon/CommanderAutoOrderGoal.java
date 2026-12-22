package com.neoalive.tacz_sewv.entity.ai.command.platoon;

import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;

import com.atsuishio.superbwarfare.entity.vehicle.base.VehicleEntity;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.ai.goal.Goal;
import net.nekoyuni.SimpleEnemyMod.entity.unit.PmcUnitEntity;

import com.neoalive.tacz_sewv.entity.ai.core.HullFacts;
import com.neoalive.tacz_sewv.entity.ai.support.PatrolSupport;
import com.neoalive.tacz_sewv.entity.ai.support.TimedOrders;
import com.neoalive.tacz_sewv.entity.unit.PmcCommanderEntity;

/**
 * A commander sending his idle platoon on a short patrol or search, on a 20 to 40 s roll. Off until the player
 * switches it on from the wheel. Only takes units nothing else has a claim on ({@link PlatoonCohesion#isFree}),
 * and only while no member is in contact. The task ends itself through {@link TimedOrders}. Claims no flags.
 */
public class CommanderAutoOrderGoal extends Goal {

    private static final int MIN_ROLL_TICKS = 400;
    private static final int ROLL_JITTER_TICKS = 400;
    private static final int TASK_SECONDS = 50;
    /** The floor of the player's own patrol. Units on an area task refuse targets outside it. */
    private static final int RADIUS = 48;

    private final PmcCommanderEntity commander;
    private long nextRoll = Long.MIN_VALUE;

    public CommanderAutoOrderGoal(PmcCommanderEntity commander) {
        this.commander = commander;
        this.setFlags(EnumSet.noneOf(Flag.class));
    }

    @Override
    public boolean canUse() {
        return !this.commander.level().isClientSide() && this.commander.isAlive()
                && this.commander.autoOrdersEnabled();
    }

    @Override
    public void stop() {
        this.nextRoll = Long.MIN_VALUE;
    }

    @Override
    public void tick() {
        long now = this.commander.level().getGameTime();
        boolean due = this.nextRoll != Long.MIN_VALUE && now >= this.nextRoll;
        if (this.nextRoll == Long.MIN_VALUE || due) {
            this.nextRoll = now + MIN_ROLL_TICKS + this.commander.getRandom().nextInt(ROLL_JITTER_TICKS);
        }
        if (due && this.commander.level() instanceof ServerLevel level) {
            if (dispatch(level, this.commander.getRandom().nextBoolean()) > 0) this.commander.playDispatch();
        }
    }

    /** Sends every free member out around the commander, who stays put with his own hull. Returns how many went. */
    int dispatch(ServerLevel level, boolean search) {
        Platoon platoon = PlatoonRegistry.platoonOf(level, this.commander.getId());
        if (platoon == null || platoon.domain() == PlatoonRules.Domain.AIR) return 0;
        List<PmcUnitEntity> movers = new ArrayList<>();
        for (int id : platoon.memberIds()) {
            if (!(level.getEntity(id) instanceof PmcUnitEntity pmc)) continue;
            if (pmc.getTarget() != null || PlatoonCohesion.inBattlePlan(id)) return 0;
            if (pmc.getRootVehicle() == this.commander.getRootVehicle()) continue;
            if (moves(pmc) && PlatoonCohesion.isFree(pmc)) movers.add(pmc);
        }
        BlockPos origin = this.commander.blockPosition();
        for (int i = 0; i < movers.size(); i++) {
            PmcUnitEntity pmc = movers.get(i);
            if (search) {
                PatrolSupport.beginSearch(pmc, origin, RADIUS, i, movers.size());
            } else {
                PatrolSupport.beginPatrol(pmc, origin, RADIUS);
            }
            TimedOrders.writeAutoTask(pmc, TASK_SECONDS);
        }
        return movers.size();
    }

    /** On foot, or driving something an area task can move. A parked helicopter stays parked. */
    private static boolean moves(PmcUnitEntity pmc) {
        if (pmc.getVehicle() == null) return true;
        return pmc.getVehicle() instanceof VehicleEntity hull && hull.getFirstPassenger() == pmc
                && !HullFacts.isPlaneHull(hull) && !(HullFacts.isHelicopterHull(hull) && hull.onGround());
    }
}
