package com.neoalive.tacz_sewv.order;

import java.util.List;

import net.nekoyuni.SimpleEnemyMod.entity.ai.orders.OrderType;
import net.nekoyuni.SimpleEnemyMod.entity.unit.PmcUnitEntity;

import com.neoalive.tacz_sewv.bridge.IFormationMember;
import com.neoalive.tacz_sewv.entity.ai.support.FormationSubjects;
import com.neoalive.tacz_sewv.entity.ai.support.OrderStandDown;
import com.neoalive.tacz_sewv.entity.ai.support.TimedOrders;

/**
 * Whether a PMC may fire, kept apart from what it was told to do. Cease Fire and Free Fire set this and
 * leave the order alone, so a unit can be sent to move while holding fire, and every mod task that hands a
 * unit back by idling it (SEM's FREE_FIRE order, see {@code OrderStandDown.toIdle}) leaves fire untouched.
 * Read through {@link #held} only: never test {@code getOrder() == CEASE_FIRE} for a fire gate.
 */
public final class FireStance {

    public static final String TAG = "sewv:hold_fire";

    private FireStance() {}

    /** Holding fire: its own stance, a formation leader's from before the stance existed, or an old CEASE_FIRE order. */
    public static boolean held(PmcUnitEntity pmc) {
        return pmc.getPersistentData().getBoolean(TAG)
                || ((IFormationMember) pmc).sewv$getFormationHoldFire()
                || pmc.getOrder() == OrderType.CEASE_FIRE;
    }

    /** The stance an order sets: true for Cease Fire, false for Free Fire, null for an order that is not one. */
    public static Boolean fromOrder(OrderType order) {
        return switch (order) {
            case CEASE_FIRE -> Boolean.TRUE;
            case FREE_FIRE -> Boolean.FALSE;
            default -> null;
        };
    }

    public static void set(PmcUnitEntity pmc, boolean hold) {
        if (hold) {
            pmc.getPersistentData().putBoolean(TAG, true);
            clearTimed(pmc);
            pmc.setTarget(null);
            pmc.setAttackTargetId(-1);
            pmc.setLastHurtByMob(null);
        } else {
            pmc.getPersistentData().remove(TAG);
            ((IFormationMember) pmc).sewv$setFormationHoldFire(false);
            clearTimed(pmc);
        }
    }

    /** Any new stance ends a timed one; a timed order writes its deadline after this. */
    private static void clearTimed(PmcUnitEntity pmc) {
        TimedOrders.clear(pmc, TimedOrders.Kind.CEASE_FIRE);
        TimedOrders.clear(pmc, TimedOrders.Kind.FREE_FIRE);
    }

    /** A player's Cease or Free Fire: the whole UNIT formation the unit belongs to, else the unit. Returns who changed. */
    public static List<PmcUnitEntity> order(PmcUnitEntity pmc, boolean hold) {
        List<PmcUnitEntity> units = FormationSubjects.formationOf(pmc);
        for (PmcUnitEntity u : units) {
            com.neoalive.tacz_sewv.entity.ai.command.commander.CommanderLease.playerStance(u);
            set(u, hold);
        }
        return units;
    }

    /** An old save or a stray SEM write left the order at CEASE_FIRE: move it onto the stance. */
    public static void migrate(PmcUnitEntity pmc) {
        if (pmc.getOrder() != OrderType.CEASE_FIRE) return;
        pmc.getPersistentData().putBoolean(TAG, true);
        OrderStandDown.toIdle(pmc);
    }
}
