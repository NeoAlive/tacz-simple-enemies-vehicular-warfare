package com.neoalive.tacz_sewv.entity.ai.support;

import java.util.HashMap;
import java.util.Map;

import javax.annotation.Nullable;

import com.atsuishio.superbwarfare.entity.vehicle.base.VehicleEntity;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraftforge.event.entity.living.LivingHurtEvent;
import net.minecraftforge.event.server.ServerStoppedEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.nekoyuni.SimpleEnemyMod.entity.unit.AbstractUnit;
import net.nekoyuni.SimpleEnemyMod.entity.unit.PmcUnitEntity;

import com.neoalive.tacz_sewv.entity.ai.command.platoon.Platoon;
import com.neoalive.tacz_sewv.entity.ai.command.platoon.PlatoonRegistry;

/**
 * Who hurt a PMC, or the hull it rides, lately. A unit that only takes targets inside some limit (a commander's
 * reach, a patrol's area) may still shoot back at them, and a platoon goes for whoever hurt its commander. It says
 * nothing about moving: the order or the leash that set the limit keeps the feet.
 */
public final class ReturnFire {

    private static final int WINDOW_TICKS = 200;
    /** His platoon remembers longer: it still has to find a line of fire. */
    private static final int COMMANDER_WINDOW_TICKS = 600;

    /** Unit id to attacker id to the game time of the last hit. */
    private static final Map<Integer, Map<Integer, Long>> HITS = new HashMap<>();

    private ReturnFire() {}

    public static boolean at(PmcUnitEntity unit, LivingEntity target) {
        Map<Integer, Long> hits = HITS.get(unit.getId());
        Long when = hits == null ? null : hits.get(target.getId());
        return when != null && unit.level().getGameTime() - when < WINDOW_TICKS;
    }

    /** {@code target}, or someone in its hull, hurt the commander of {@code unit}'s platoon. */
    public static boolean hurtCommander(AbstractUnit unit, LivingEntity target) {
        if (HITS.isEmpty() || !(unit instanceof PmcUnitEntity) || !(unit.level() instanceof ServerLevel level)) return false;
        Platoon platoon = PlatoonRegistry.platoonOf(level, unit.getId());
        Map<Integer, Long> hits = platoon == null ? null : HITS.get(platoon.commanderId());
        if (hits == null) return false;
        long now = level.getGameTime();
        for (Map.Entry<Integer, Long> hit : hits.entrySet()) {
            if (now - hit.getValue() >= COMMANDER_WINDOW_TICKS) continue;
            Entity attacker = level.getEntity(hit.getKey());
            if (attacker != null && attacker.getRootVehicle() == target.getRootVehicle()) return true;
        }
        return false;
    }

    /** A target the unit may take past the limit its order sets. */
    public static boolean pastLimits(PmcUnitEntity unit, LivingEntity target) {
        return at(unit, target) || hurtCommander(unit, target);
    }

    @SubscribeEvent
    public static void onHurt(LivingHurtEvent event) {
        if (event.getEntity() instanceof PmcUnitEntity unit) note(unit, event.getSource().getEntity());
    }

    /** A hull was hit: its whole crew was attacked. */
    public static void onHullHit(VehicleEntity hull, @Nullable Entity attacker) {
        for (Entity rider : hull.getPassengers()) {
            if (rider instanceof PmcUnitEntity unit) note(unit, attacker);
        }
    }

    private static void note(PmcUnitEntity unit, @Nullable Entity attacker) {
        if (unit.level().isClientSide() || !(attacker instanceof LivingEntity) || attacker == unit) return;
        com.neoalive.tacz_sewv.entity.ai.command.commander.CommanderEvents.attacked(unit);
        long now = unit.level().getGameTime();
        if (HITS.size() > 512) HITS.values().removeIf(h -> dropOld(h, now));
        Map<Integer, Long> hits = HITS.computeIfAbsent(unit.getId(), id -> new HashMap<>());
        dropOld(hits, now);
        hits.put(attacker.getId(), now);
    }

    private static boolean dropOld(Map<Integer, Long> hits, long now) {
        hits.values().removeIf(when -> now - when >= COMMANDER_WINDOW_TICKS);
        return hits.isEmpty();
    }

    @SubscribeEvent
    public static void onServerStopped(ServerStoppedEvent event) {
        HITS.clear();
    }
}
