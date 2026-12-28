package com.neoalive.tacz_sewv.procedural.reserve;

import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Set;
import java.util.function.BooleanSupplier;

import javax.annotation.Nullable;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.event.entity.EntityJoinLevelEvent;
import net.minecraftforge.event.entity.EntityLeaveLevelEvent;
import net.minecraftforge.event.server.ServerStoppedEvent;
import net.minecraftforge.eventbus.api.EventPriority;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.nekoyuni.SimpleEnemyMod.entity.unit.AbstractUnit;

import com.neoalive.tacz_sewv.config.SewvConfig;
import com.neoalive.tacz_sewv.crew.CrewFacts;
import com.neoalive.tacz_sewv.entity.ai.support.InfantrySquads;
import com.neoalive.tacz_sewv.spawn.AmbientSpawnGate;
import com.neoalive.tacz_sewv.spawn.InfantrySpawner;
import com.neoalive.tacz_sewv.spawn.TankSpawner;
import com.neoalive.tacz_sewv.spawn.TankSpawner.TankFaction;
import com.neoalive.tacz_sewv.util.LoadedClip;
import com.neoalive.tacz_sewv.util.WorldVehiclePools.Category;

/**
 * One server-wide budget of RU and US soldiers in the world at once ({@code activeUnitBudget}). What an event fields
 * past it waits as a record ({@link ReserveData}) and enters from the event's own ground, out of the players' sight,
 * as the fighting makes room. A battle lasts longer instead of being smaller.
 *
 * <p>Only what is spawned inside {@link #run} can be held, and only world events run there. PMC, garrisons, matches,
 * structures and commands always spawn; the RU and US among them still use budget.
 */
public final class Reserves {

    private static final int MIN_PLAYER_DISTANCE = 96;
    /** Room for the spawn's own scatter or snap, so the final spot still keeps the distance. */
    private static final int SQUAD_MARGIN = 6;
    private static final int VEHICLE_MARGIN = 16;
    private static final int SQUAD_SCATTER = 4;
    private static final int RELEASE_TICKS = 20;
    private static final int SPOTS = 8;

    /** Every RU and US soldier in the world. Kept by join and leave, so a budget check is a field read. */
    private static final Set<AbstractUnit> ACTIVE = Collections.newSetFromMap(new IdentityHashMap<>());
    private static int ruActive;

    @Nullable
    private static ReserveData data;
    /** The event being run, or null: nothing is held outside one. */
    @Nullable
    private static String event;
    private static int mark;
    /** Crew of a vehicle already let in. They join on foot, a moment before they mount. */
    private static int passes;
    private static boolean forced;

    private static int entered;
    private static int expired;

    private Reserves() {}

    /** Runs one world event with holding on. */
    public static boolean run(ServerLevel level, String id, BooleanSupplier execute) {
        if (forced || budget() <= 0 || level.dimension() != Level.OVERWORLD) return execute.getAsBoolean();
        data = ReserveData.get(level);
        event = id;
        mark = data.size();
        passes = 0;
        boolean ok = false;
        try {
            ok = execute.getAsBoolean();
        } finally {
            event = null;
            if (!ok) data.rollBack(mark);
        }
        return ok;
    }

    /** An operator who forces an event sees all of it at once. */
    public static void setForced(boolean on) {
        forced = on;
    }

    /** Whether this soldier waits instead of joining. Asked from the join event. */
    public static boolean holds(ServerLevel level, AbstractUnit unit) {
        if (event == null || data == null) return false;
        CrewFacts.Faction side = CrewFacts.factionOfCrew(unit);
        if (side != CrewFacts.Faction.RU && side != CrewFacts.Faction.US) return false;
        if (passes > 0) {
            passes--;
            return false;
        }
        if (ReserveData.admits(ACTIVE.size(), 1, budget())) return false;
        data.holdMan(mark, event, side == CrewFacts.Faction.RU, unit.blockPosition(), level.getGameTime());
        return true;
    }

    /** Whether this vehicle waits, crew and all. If not, its crew may join whatever the budget says. */
    public static boolean holds(ServerLevel level, TankFaction faction, String id, Category category, BlockPos at, int seats) {
        if (event == null || data == null || faction == TankFaction.PMC) return false;
        if (ReserveData.admits(ACTIVE.size(), seats, budget())) {
            passes += seats;
            return false;
        }
        data.holdVehicle(event, faction == TankFaction.RU, at, level.getGameTime(), id, category, seats);
        return true;
    }

    /** Lets the next {@code men} in regardless: the crew of a weapon that is already standing. */
    public static void pass(int men) {
        if (event != null) passes = Math.max(0, passes + men);
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void onJoin(EntityJoinLevelEvent e) {
        if (e.getLevel().isClientSide() || !(e.getEntity() instanceof AbstractUnit unit)) return;
        CrewFacts.Faction side = CrewFacts.factionOfCrew(unit);
        if (side != CrewFacts.Faction.RU && side != CrewFacts.Faction.US) return;
        if (ACTIVE.add(unit) && side == CrewFacts.Faction.RU) ruActive++;
    }

    @SubscribeEvent
    public static void onLeave(EntityLeaveLevelEvent e) {
        if (e.getEntity() instanceof AbstractUnit unit && ACTIVE.remove(unit)
                && CrewFacts.factionOfCrew(unit) == CrewFacts.Faction.RU) {
            ruActive--;
        }
    }

    @SubscribeEvent
    public static void onServerStopped(ServerStoppedEvent e) {
        ACTIVE.clear();
        ruActive = 0;
        data = null;
        event = null;
        forced = false;
    }

    @SubscribeEvent
    public static void onServerTick(TickEvent.ServerTickEvent e) {
        if (e.phase != TickEvent.Phase.END || e.getServer().getTickCount() % RELEASE_TICKS != 0) return;
        ServerLevel level = e.getServer().overworld();
        data = ReserveData.get(level);
        if (data.size() == 0) return;
        expired += data.expire(level.getGameTime());
        if (!AmbientSpawnGate.allows(level)) return;
        BlockPos[] spot = new BlockPos[1];
        ReserveData.Held h = data.next(ruActive, ACTIVE.size() - ruActive, budget(),
                held -> (spot[0] = entrySpot(level, held)) != null);
        if (h != null) enter(level, h, spot[0]);
    }

    private static void enter(ServerLevel level, ReserveData.Held h, BlockPos spot) {
        TankFaction faction = h.ru ? TankFaction.RU : TankFaction.US;
        int in = 0;
        if (h.vehicle != null) {
            if (TankSpawner.spawnFromPool(level, spot, faction, h.category, null, h.vehicle) != null) in = h.units;
        } else if (TankSpawner.spawnsEnabled(level, faction)) {
            List<AbstractUnit> men = new ArrayList<>();
            for (int i = 0; i < h.units; i++) {
                AbstractUnit unit = InfantrySpawner.spawn(level, spot, faction, null, SQUAD_SCATTER);
                if (unit != null && unit.isAddedToWorld()) men.add(unit);
            }
            InfantrySquads.stamp(men);
            in = men.size();
        }
        if (in == 0) {
            data.putBack(h);
            return;
        }
        entered += in;
        data.entered(h, in);
    }

    /** The rally point, or ground near it, that is simulated, allowed, far from every player and out of their sight. */
    @Nullable
    private static BlockPos entrySpot(ServerLevel level, ReserveData.Held h) {
        int far = MIN_PLAYER_DISTANCE + (h.vehicle == null ? SQUAD_MARGIN : VEHICLE_MARGIN);
        for (int i = 0; i < SPOTS; i++) {
            BlockPos spot = h.rally;
            if (i > 0) {
                double angle = level.random.nextDouble() * Math.PI * 2.0;
                double r = 16.0 + level.random.nextDouble() * 56.0;
                spot = spot.offset((int) (Math.cos(angle) * r), 0, (int) (Math.sin(angle) * r));
            }
            if (!level.isPositionEntityTicking(spot) || tooClose(level, spot, far)) continue;
            spot = TankSpawner.adjustHeight(level, spot);
            if (AmbientSpawnGate.allowsAt(level, spot) && !seen(level, spot)) return spot;
        }
        return null;
    }

    private static boolean tooClose(ServerLevel level, BlockPos spot, int far) {
        for (ServerPlayer p : level.players()) {
            double dx = p.getX() - spot.getX();
            double dz = p.getZ() - spot.getZ();
            if (!p.isSpectator() && dx * dx + dz * dz < (double) far * far) return true;
        }
        return false;
    }

    /** In front of a player, about 70 degrees to either side, with nothing in the way. */
    private static boolean seen(ServerLevel level, BlockPos spot) {
        Vec3 at = Vec3.atBottomCenterOf(spot).add(0.0, 2.0, 0.0);
        for (ServerPlayer p : level.players()) {
            if (p.isSpectator()) continue;
            Vec3 eye = p.getEyePosition();
            Vec3 to = at.subtract(eye);
            if (p.getLookAngle().dot(to) < 0.34 * to.length()) continue;
            if (LoadedClip.clip(level, new ClipContext(eye, at, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, null))
                    .getType() == HitResult.Type.MISS) {
                return true;
            }
        }
        return false;
    }

    private static int budget() {
        return SewvConfig.ACTIVE_UNIT_BUDGET.get();
    }

    public static String stats() {
        return String.format("reserves: active ru=%d us=%d budget=%d | waiting records=%d units=%d | entered=%d expired=%d",
                ruActive, ACTIVE.size() - ruActive, budget(), data == null ? 0 : data.size(), data == null ? 0 : data.units(),
                entered, expired);
    }
}
