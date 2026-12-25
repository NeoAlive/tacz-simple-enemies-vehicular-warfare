package com.neoalive.tacz_sewv.entity.ai.command.commander;

import javax.annotation.Nullable;

import com.atsuishio.superbwarfare.entity.vehicle.base.VehicleEntity;
import net.minecraft.nbt.CompoundTag;
import net.nekoyuni.SimpleEnemyMod.entity.ai.orders.OrderType;
import net.nekoyuni.SimpleEnemyMod.entity.unit.PmcUnitEntity;

import com.neoalive.tacz_sewv.bridge.IFormationMember;
import com.neoalive.tacz_sewv.bridge.IMortarCrew;
import com.neoalive.tacz_sewv.bridge.IPmcDowned;
import com.neoalive.tacz_sewv.bridge.IVehiclePatrol;
import com.neoalive.tacz_sewv.entity.ai.command.platoon.PlatoonCohesion;
import com.neoalive.tacz_sewv.entity.ai.core.VehicleTargeting;
import com.neoalive.tacz_sewv.entity.ai.support.FormationSubjects;
import com.neoalive.tacz_sewv.entity.ai.support.OrderStandDown;
import com.neoalive.tacz_sewv.fob.FobSupport;
import com.neoalive.tacz_sewv.order.FireStance;

/**
 * Marks an order as the commander's own, with an end. It is what tells his orders from the player's: a unit without
 * a lease that stands on any order is the player's, and he leaves it alone. Every new order drops the lease
 * ({@link OrderStandDown#clearForNewOrder}), and a lease that runs out hands the unit back idle. Saved on the unit, so
 * nothing of his outlives a restart.
 */
public final class CommanderLease {

    private static final String ORDER = "sewv:cmd_order";
    private static final String UNTIL = "sewv:cmd_until";
    private static final String VETO = "sewv:cmd_veto";
    /** How long a unit is left alone after the player cancelled one of his orders. */
    private static final long VETO_TICKS = 1200;

    private CommanderLease() {}

    @Nullable
    public static CommanderOrder of(PmcUnitEntity unit) {
        CompoundTag tag = unit.getPersistentData();
        return tag.contains(ORDER) ? CommanderOrder.byKey(tag.getString(ORDER)) : null;
    }

    static void write(PmcUnitEntity unit, CommanderOrder order, int seconds) {
        CompoundTag tag = unit.getPersistentData();
        tag.putString(ORDER, order.key);
        tag.putLong(UNTIL, unit.level().getGameTime() + seconds * 20L);
    }

    /** A new order took over. A hold fire or a formation of his does not outlive it. */
    public static void clear(PmcUnitEntity unit) {
        CommanderOrder order = of(unit);
        forget(unit);
        if (order == CommanderOrder.HOLD_FIRE) FireStance.set(unit, false);
        if (order == CommanderOrder.FORM_UP) FormationSubjects.release(unit);
    }

    /** The player set this unit's fire stance: it is his from now on, the rest of the order stays. */
    public static void playerStance(PmcUnitEntity unit) {
        if (of(unit) == CommanderOrder.HOLD_FIRE) forget(unit);
    }

    /** Drops the mark and leaves everything else as it is. */
    public static void forget(PmcUnitEntity unit) {
        CompoundTag tag = unit.getPersistentData();
        tag.remove(ORDER);
        tag.remove(UNTIL);
    }

    /** The player cancelled this unit's order. If it was the commander's, he gets the message. */
    public static void veto(PmcUnitEntity unit) {
        if (!unit.getPersistentData().contains(ORDER)) return;
        clear(unit);
        unit.getPersistentData().putLong(VETO, unit.level().getGameTime() + VETO_TICKS);
    }

    /** Every goal pass of the unit's watcher. */
    public static void tick(PmcUnitEntity unit) {
        CompoundTag tag = unit.getPersistentData();
        if (tag.contains(ORDER) && unit.level().getGameTime() >= tag.getLong(UNTIL)) end(unit);
    }

    /** Hands the unit back idle. */
    public static void end(PmcUnitEntity unit) {
        clear(unit);
        if (unit instanceof IPmcDowned d && d.sewv$isDowned()) return;
        OrderStandDown.clearForNewOrder(unit, "CommanderLease");
        OrderStandDown.toIdle(unit);
    }

    /** May the commander give this member {@code order} now? */
    static boolean open(PmcUnitEntity unit, CommanderOrder order, CommanderLevel level, long now) {
        if (!unit.isAlive() || vetoed(unit, now) || (unit instanceof IPmcDowned d && d.sewv$isDowned())) return false;
        if (FobSupport.blocksOrders(unit)) return false;
        if (PlatoonCohesion.inBattlePlan(unit.getId()) && !worksInPlan(order)) return false;
        CommanderOrder has = of(unit);
        if (has != null) {
            // His own: a fight interrupts idle work, and falling back interrupts anything.
            return has != order && (order == CommanderOrder.FALL_BACK
                    || has.level == CommanderLevel.ROUTINE && level != CommanderLevel.ROUTINE);
        }
        if (level == CommanderLevel.ROUTINE) return PlatoonCohesion.isFree(unit);
        return unit.getOrder() == OrderType.FREE_FIRE && !VehicleTargeting.underStandingOrder(unit)
                && !OrderStandDown.hasStandingTask(unit) && !inFormation(unit);
    }

    /** A crew in a battle plan only takes what leaves the plan standing, or pulls everybody out. */
    private static boolean worksInPlan(CommanderOrder order) {
        return switch (order) {
            case FALL_BACK, DISMOUNT, FOCUS_FIRE, HOLD_FIRE -> true;
            default -> false;
        };
    }

    /** A crew that could take a fire mission: manning something, with nothing else asked of it. */
    static boolean openCrew(PmcUnitEntity crew, long now) {
        return crew.isAlive() && of(crew) == null && !vetoed(crew, now) && !FireStance.held(crew)
                && crew.getOrder() == OrderType.FREE_FIRE && !inFormation(crew)
                && ((IVehiclePatrol) crew).sewv$getPatrolOrigin() == null
                && ((IMortarCrew) crew).sewv$getFireMission() == null && !FobSupport.blocksOrders(crew)
                && !(crew.getVehicle() instanceof VehicleEntity hull
                        && com.neoalive.tacz_sewv.entity.ai.core.HullFacts.isPlaneHull(hull) && hull.onGround());
    }

    private static boolean vetoed(PmcUnitEntity unit, long now) {
        CompoundTag tag = unit.getPersistentData();
        return tag.contains(VETO) && now < tag.getLong(VETO);
    }

    private static boolean inFormation(PmcUnitEntity unit) {
        IFormationMember m = (IFormationMember) unit;
        return m.sewv$getFormationGroup() != 0L || m.sewv$getFormationLeads() != 0L;
    }
}
