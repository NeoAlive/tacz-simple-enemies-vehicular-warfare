package com.neoalive.tacz_sewv.command.quick;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Predicate;

import javax.annotation.Nullable;

import com.atsuishio.superbwarfare.entity.vehicle.base.VehicleEntity;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.nekoyuni.SimpleEnemyMod.entity.unit.PmcUnitEntity;

import com.neoalive.tacz_sewv.bridge.IHelicopterPilot;
import com.neoalive.tacz_sewv.compat.NeoArmsShipAccess;
import com.neoalive.tacz_sewv.crew.OrderAuth;
import com.neoalive.tacz_sewv.entity.ai.core.HullFacts;
import com.neoalive.tacz_sewv.entity.ai.support.CommanderSeating;
import com.neoalive.tacz_sewv.entity.ai.support.PmcDownedSupport;

/**
 * Surface wheel leaves for Neo Arms ships. The ship is the one the player rides, else the nearest in
 * range.
 */
public final class SurfacePipelines {

    private static final double SHIP_RANGE = 96.0;
    /** Fallback pilots: owned units seated in any hull this close to the pad. */
    private static final double CREW_RANGE = 64.0;
    private static final String CHANNEL = "Surface";

    public static final QuickCommandPipeline DECK_OPS = (issuer, ctx) -> {
        Entity ship = ship(issuer, NeoArmsShipAccess::isVessel);
        if (ship == null) {
            tell(issuer, "message.tacz_sewv.surface.no_ship", ChatFormatting.GRAY);
            return;
        }
        if (!mayCommand(issuer, ship)) return;
        Boolean on = NeoArmsShipAccess.toggleStaticMode(ship);
        if (on == null) return;
        tell(issuer, on ? "message.tacz_sewv.surface.deck_ops_on" : "message.tacz_sewv.surface.deck_ops_off",
                on ? ChatFormatting.GREEN : ChatFormatting.YELLOW);
    };

    public static final QuickCommandPipeline CHARGING = (issuer, ctx) -> {
        Entity ship = ship(issuer, NeoArmsShipAccess::isShip);
        if (ship == null) {
            tell(issuer, "message.tacz_sewv.surface.no_pad_ship", ChatFormatting.GRAY);
            return;
        }
        if (!mayCommand(issuer, ship)) return;
        boolean on = !NeoArmsShipAccess.isChargingEnabled(ship);
        NeoArmsShipAccess.setChargingEnabled(ship, on);
        tell(issuer, on ? "message.tacz_sewv.surface.charging_on" : "message.tacz_sewv.surface.charging_off",
                on ? ChatFormatting.GREEN : ChatFormatting.YELLOW);
    };

    public static final QuickCommandPipeline BOARD_HELI = SurfacePipelines::boardHeli;

    private SurfacePipelines() {}

    private static void boardHeli(ServerPlayer issuer, QuickCommandPipeline.QuickCommandContext ctx) {
        Entity ship = ship(issuer, NeoArmsShipAccess::isShip);
        if (ship == null) {
            tell(issuer, "message.tacz_sewv.surface.no_pad_ship", ChatFormatting.GRAY);
            return;
        }
        VehicleEntity heli = NeoArmsShipAccess.parkedHelicopter(ship);
        if (heli == null) {
            tell(issuer, "message.tacz_sewv.surface.no_heli", ChatFormatting.GRAY);
            return;
        }
        if (heli.getNthEntity(0) != null) {
            tell(issuer, "message.tacz_sewv.surface.heli_crewed", ChatFormatting.GRAY);
            return;
        }
        PmcUnitEntity pilot = pickPilot(issuer, ship, heli, ctx.unitIds());
        if (pilot == null) {
            tell(issuer, "message.tacz_sewv.surface.no_crew", ChatFormatting.GRAY);
            return;
        }
        if (pilot.getVehicle() == heli) {
            if (!heli.changeSeat(pilot, 0)) return;
        } else {
            pilot.stopRiding();
            CommanderSeating.install(heli);
            // Forced: the dismount just set a boarding cooldown.
            if (!pilot.startRiding(heli, true) || heli.getSeatIndex(pilot) != 0) {
                tell(issuer, "message.tacz_sewv.surface.no_crew", ChatFormatting.GRAY);
                return;
            }
        }
        // Stays on the pad until a takeoff order.
        if (pilot instanceof IHelicopterPilot p) p.sewv$setHeliCommand(IHelicopterPilot.HELI_CMD_LANDED);
        issuer.displayClientMessage(Component.translatable("message.tacz_sewv.surface.boarded",
                pilot.getDisplayName()).withStyle(ChatFormatting.GREEN), true);
    }

    /**
     * A selected unit if one is seated anywhere below, else ship passengers (not its driver), then the
     * helicopter's own passengers, then any owned unit seated nearby. Aircraft crews are never pulled.
     */
    @Nullable
    private static PmcUnitEntity pickPilot(ServerPlayer issuer, Entity ship, VehicleEntity heli, List<Integer> selected) {
        List<PmcUnitEntity> tiers = new ArrayList<>();
        for (Entity e : ship.getPassengers()) {
            if (e != ship.getFirstPassenger() && e instanceof PmcUnitEntity pmc) tiers.add(pmc);
        }
        for (Entity e : heli.getPassengers()) {
            if (e instanceof PmcUnitEntity pmc) tiers.add(pmc);
        }
        for (VehicleEntity hull : issuer.serverLevel().getEntitiesOfClass(VehicleEntity.class,
                heli.getBoundingBox().inflate(CREW_RANGE),
                v -> v != ship && v != heli && !HullFacts.isHelicopterHull(v) && !HullFacts.isPlaneHull(v))) {
            for (Entity e : hull.getPassengers()) {
                if (e instanceof PmcUnitEntity pmc) tiers.add(pmc);
            }
        }
        tiers.removeIf(pmc -> !pmc.isAlive() || PmcDownedSupport.isDowned(pmc)
                || !OrderAuth.owns(issuer, pmc, CHANNEL));
        for (PmcUnitEntity pmc : tiers) {
            if (selected.contains(pmc.getId())) return pmc;
        }
        return tiers.isEmpty() ? null : tiers.get(0);
    }

    /** Refuses a ship driven by another player or by a unit the issuer does not own. */
    private static boolean mayCommand(ServerPlayer issuer, Entity ship) {
        Entity driver = ship.getFirstPassenger();
        boolean ok = driver == null || driver == issuer
                || (driver instanceof PmcUnitEntity pmc && OrderAuth.owns(issuer, pmc, CHANNEL));
        if (!ok) tell(issuer, "message.tacz_sewv.surface.not_yours", ChatFormatting.RED);
        return ok;
    }

    @Nullable
    private static Entity ship(ServerPlayer issuer, Predicate<Entity> kind) {
        Entity ridden = issuer.getVehicle();
        if (kind.test(ridden)) return ridden;
        Entity best = null;
        double bestSq = SHIP_RANGE * SHIP_RANGE;
        for (Entity e : issuer.serverLevel().getEntities((Entity) null,
                issuer.getBoundingBox().inflate(SHIP_RANGE), kind)) {
            double d = e.distanceToSqr(issuer);
            if (d < bestSq) {
                bestSq = d;
                best = e;
            }
        }
        return best;
    }

    private static void tell(ServerPlayer player, String key, ChatFormatting color) {
        player.displayClientMessage(Component.translatable(key).withStyle(color), true);
    }
}
