package com.neoalive.tacz_sewv.entity.ai.support;

import java.util.HashMap;
import java.util.Map;

import javax.annotation.Nullable;

import com.atsuishio.superbwarfare.entity.vehicle.base.VehicleEntity;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraftforge.event.entity.living.LivingHurtEvent;
import net.minecraftforge.event.server.ServerStoppedEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.nekoyuni.SimpleEnemyMod.entity.unit.PmcUnitEntity;

/**
 * Who hurt a PMC, or the hull it rides, in the last ten seconds. A unit that only takes targets inside some limit
 * (a commander's reach, a patrol's area) may still shoot back at that one. It says nothing about moving: the
 * order or the leash that set the limit keeps the feet.
 */
public final class ReturnFire {

    private static final int WINDOW_TICKS = 200;

    private record Hit(int attacker, long until) {}

    private static final Map<Integer, Hit> LAST = new HashMap<>();

    private ReturnFire() {}

    public static boolean at(PmcUnitEntity unit, LivingEntity target) {
        Hit hit = LAST.get(unit.getId());
        return hit != null && hit.attacker() == target.getId() && unit.level().getGameTime() < hit.until();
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
        if (LAST.size() > 512) LAST.values().removeIf(h -> now >= h.until());
        LAST.put(unit.getId(), new Hit(attacker.getId(), now + WINDOW_TICKS));
    }

    @SubscribeEvent
    public static void onServerStopped(ServerStoppedEvent event) {
        LAST.clear();
    }
}
