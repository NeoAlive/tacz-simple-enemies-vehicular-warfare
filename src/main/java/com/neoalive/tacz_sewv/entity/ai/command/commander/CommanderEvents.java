package com.neoalive.tacz_sewv.entity.ai.command.commander;

import javax.annotation.Nullable;

import net.minecraft.server.level.ServerLevel;
import net.minecraftforge.event.entity.living.LivingDeathEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.nekoyuni.SimpleEnemyMod.entity.unit.PmcUnitEntity;

import com.neoalive.tacz_sewv.entity.ai.command.platoon.Platoon;
import com.neoalive.tacz_sewv.entity.ai.command.platoon.PlatoonRegistry;
import com.neoalive.tacz_sewv.entity.unit.PmcCommanderEntity;

/** Tells a commander what just happened to one of his men. One map lookup when there is no commander. */
public final class CommanderEvents {

    private CommanderEvents() {}

    @Nullable
    private static PmcCommanderEntity commanderOf(PmcUnitEntity unit) {
        if (!(unit.level() instanceof ServerLevel level)) return null;
        Platoon platoon = PlatoonRegistry.platoonOf(level, unit.getId());
        return platoon != null && level.getEntity(platoon.commanderId()) instanceof PmcCommanderEntity c ? c : null;
    }

    /** Hurt, himself or through the hull he rides. */
    public static void attacked(PmcUnitEntity unit) {
        PmcCommanderEntity c = commanderOf(unit);
        if (c == null) return;
        c.memory.onAttacked(unit.level().getGameTime());
        // Nobody keeps holding fire while the platoon is being shot at.
        if (CommanderLease.of(unit) == CommanderOrder.HOLD_FIRE) endHoldFire((ServerLevel) unit.level(), c);
    }

    private static void endHoldFire(ServerLevel level, PmcCommanderEntity c) {
        Platoon platoon = PlatoonRegistry.platoonOf(level, c.getId());
        if (platoon == null) return;
        for (int id : platoon.memberIds()) {
            if (level.getEntity(id) instanceof PmcUnitEntity m && CommanderLease.of(m) == CommanderOrder.HOLD_FIRE) {
                CommanderLease.end(m);
            }
        }
    }

    /** Sets what he may do, and takes back what he may no longer do. */
    public static void setLevel(PmcCommanderEntity c, CommanderLevel allowed) {
        c.setCommanderLevel(allowed);
        if (!(c.level() instanceof ServerLevel level)) return;
        Platoon platoon = PlatoonRegistry.platoonOf(level, c.getId());
        if (platoon == null) return;
        for (int id : platoon.memberIds()) {
            if (!(level.getEntity(id) instanceof PmcUnitEntity m)) continue;
            CommanderOrder order = CommanderLease.of(m);
            if (order != null && !allowed.allows(CommanderOrderTable.active().spec(order).level())) CommanderLease.end(m);
        }
    }

    public static void contact(PmcUnitEntity unit) {
        PmcCommanderEntity c = commanderOf(unit);
        if (c != null && CommanderMemory.age(c.memory.contactAt, unit.level().getGameTime()) > 600) c.memory.alert = true;
    }

    @SubscribeEvent
    public static void onDeath(LivingDeathEvent event) {
        if (!(event.getEntity() instanceof PmcUnitEntity unit)) return;
        PmcCommanderEntity c = commanderOf(unit);
        if (c != null && c != unit) c.memory.onLoss(unit.level().getGameTime());
    }
}
