package com.neoalive.tacz_sewv.entity.ai.command.platoon;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import javax.annotation.Nullable;

import com.atsuishio.superbwarfare.data.vehicle.subdata.EngineType;
import com.atsuishio.superbwarfare.entity.vehicle.base.VehicleEntity;
import com.mojang.logging.LogUtils;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.entity.EntityTypeTest;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.event.entity.EntityLeaveLevelEvent;
import net.minecraftforge.event.server.ServerStartingEvent;
import net.minecraftforge.event.server.ServerStoppingEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.nekoyuni.SimpleEnemyMod.entity.unit.PmcUnitEntity;
import org.slf4j.Logger;

import com.neoalive.tacz_sewv.config.SewvConfig;
import com.neoalive.tacz_sewv.entity.ai.command.platoon.PlatoonRules.Domain;
import com.neoalive.tacz_sewv.entity.ai.core.HullFacts;
import com.neoalive.tacz_sewv.entity.unit.PmcCommanderEntity;

/**
 * Who is in whose platoon, rebuilt every {@code utilityRefreshIntervalTicks}. Every platoon has a live
 * {@link PmcCommanderEntity}, and a commander is never a member of another's.
 *
 * <ul>
 * <li><b>Player-made</b> (a Join order): exactly the units on {@link PlatoonRoster}. Distance, orders,
 *     unloading and restarts do not end it. Exit, death, the commander's death, or driving a hull of another
 *     domain for {@link #STRAY_TICKS} does.</li>
 * <li><b>Auto</b>: the nearest free units around a commander nobody has joined to. Fragile on purpose: past
 *     the leash, or driving another domain, a unit is simply not in it next scan.</li>
 * </ul>
 *
 * <p>Size counts slots: a man on foot is one, a hull with its crew is one. For a player-made platoon it is
 * checked at Join only, so a squad that dismounts is never thrown out.
 */
public final class PlatoonRegistry {

    private static final Logger LOGGER = LogUtils.getLogger();

    /** How long a joined driver may drive a hull of another domain before it leaves the platoon. */
    private static final long STRAY_TICKS = 600;

    private static int nextScan = Integer.MIN_VALUE;
    private static int nextGroupId = 1;

    /** Per level, unit id to platoon. A commander maps to the platoon he leads. */
    private static final Map<ResourceKey<Level>, Map<Integer, Platoon>> MEMBERS = new HashMap<>();
    private static final Map<UUID, Long> STRAY_SINCE = new HashMap<>();

    private PlatoonRegistry() {}

    @SubscribeEvent
    public static void onServerStarting(ServerStartingEvent event) {
        reset();
    }

    @SubscribeEvent
    public static void onServerStopping(ServerStoppingEvent event) {
        reset();
    }

    private static void reset() {
        nextScan = Integer.MIN_VALUE;
        nextGroupId = 1;
        MEMBERS.clear();
        STRAY_SINCE.clear();
    }

    /** Unloading and changing dimension keep the roster. Only a real removal ends it. */
    @SubscribeEvent
    public static void onLeave(EntityLeaveLevelEvent event) {
        if (!(event.getLevel() instanceof ServerLevel level) || !(event.getEntity() instanceof PmcUnitEntity pmc)) return;
        Entity.RemovalReason why = pmc.getRemovalReason();
        if (why == null || !why.shouldDestroy()) return;
        PlatoonRoster.get(level.getServer()).forget(pmc.getUUID());
        STRAY_SINCE.remove(pmc.getUUID());
    }

    @SubscribeEvent
    public static void onServerTick(TickEvent.ServerTickEvent event) {
        if (event.phase != TickEvent.Phase.END) return;
        int now = event.getServer().getTickCount();
        if (now < nextScan) return;
        nextScan = now + SewvConfig.UTILITY_REFRESH_INTERVAL_TICKS.get();
        for (ServerLevel level : event.getServer().getAllLevels()) {
            try {
                refresh(level);
            } catch (Throwable t) {
                LOGGER.warn("[sewv-platoon] scan failed for {}", level.dimension().location(), t);
            }
        }
    }

    /** The platoon this loaded unit is in, or null. */
    @Nullable
    public static Platoon platoonOf(ServerLevel level, int unitId) {
        Map<Integer, Platoon> index = MEMBERS.get(level.dimension());
        return index == null ? null : index.get(unitId);
    }

    /** The domain a hull puts its driver in. */
    public static Domain domainOf(VehicleEntity hull) {
        EngineType engine = HullFacts.engineType(hull);
        if (engine == EngineType.SHIP) return Domain.SURFACE;
        return engine == EngineType.AIRCRAFT ? Domain.AIR : Domain.LAND;
    }

    @Nullable
    private static VehicleEntity hullOf(Entity unit) {
        return unit.getVehicle() instanceof VehicleEntity hull ? hull : null;
    }

    /** Rebuilds one level now. Also called after a Join or Exit, so the player sees it at once. */
    public static void refresh(ServerLevel level) {
        Map<Integer, Platoon> before = MEMBERS.getOrDefault(level.dimension(), Map.of());
        if (!SewvConfig.PLATOON_ENABLED.get()) {
            MEMBERS.remove(level.dimension());
            return;
        }
        List<PmcUnitEntity> units = new ArrayList<>();
        List<PmcCommanderEntity> commanders = new ArrayList<>();
        for (PmcUnitEntity u : level.getEntities(EntityTypeTest.forClass(PmcUnitEntity.class), PmcUnitEntity::isAlive)) {
            if (u.getOwnerUUID() == null) continue;
            units.add(u);
            if (u instanceof PmcCommanderEntity c) commanders.add(c);
        }
        if (commanders.isEmpty()) {
            MEMBERS.remove(level.dimension());
            return;
        }
        commanders.sort(Comparator.comparingInt(Entity::getId));

        PlatoonRoster roster = PlatoonRoster.get(level.getServer());
        Map<Integer, Platoon> after = new HashMap<>();
        fillPlayerMade(level, roster, commanders, units, before, after);
        fillAuto(roster, commanders, units, before, after);
        MEMBERS.put(level.dimension(), after);
    }

    private static void fillPlayerMade(ServerLevel level, PlatoonRoster roster, List<PmcCommanderEntity> commanders,
                                       List<PmcUnitEntity> units, Map<Integer, Platoon> before,
                                       Map<Integer, Platoon> after) {
        Map<UUID, List<Integer>> joined = new HashMap<>();
        Map<UUID, PmcCommanderEntity> leads = new HashMap<>();
        for (PmcCommanderEntity c : commanders) {
            if (roster.domainOf(c.getUUID()) != null) leads.put(c.getUUID(), c);
        }
        if (leads.isEmpty()) return;
        long now = level.getGameTime();
        for (PmcUnitEntity u : units) {
            UUID id = roster.leaderOf(u.getUUID());
            PmcCommanderEntity commander = id == null ? null : leads.get(id);
            if (commander == null) continue;
            if (!commander.getOwnerUUID().equals(u.getOwnerUUID()) || strayed(roster, u, id, now)) {
                roster.release(u.getUUID());
                STRAY_SINCE.remove(u.getUUID());
                continue;
            }
            joined.computeIfAbsent(id, k -> new ArrayList<>()).add(u.getId());
        }
        for (PmcCommanderEntity c : commanders) {
            Domain domain = roster.domainOf(c.getUUID());
            if (domain == null) continue;
            List<Integer> ids = joined.getOrDefault(c.getUUID(), new ArrayList<>());
            ids.add(c.getId());
            publish(c, domain, true, ids, before, after);
        }
    }

    /** Only a driver changes domain: a man on foot or a passenger never strays. */
    private static boolean strayed(PlatoonRoster roster, PmcUnitEntity u, UUID commander, long now) {
        VehicleEntity hull = hullOf(u);
        if (hull == null || hull.getFirstPassenger() != u || domainOf(hull) == roster.domainOf(commander)) {
            STRAY_SINCE.remove(u.getUUID());
            return false;
        }
        return now - STRAY_SINCE.computeIfAbsent(u.getUUID(), k -> now) >= STRAY_TICKS;
    }

    private static void fillAuto(PlatoonRoster roster, List<PmcCommanderEntity> commanders, List<PmcUnitEntity> units,
                                 Map<Integer, Platoon> before, Map<Integer, Platoon> after) {
        // Free units by slot: a hull with its crew, or one man on foot. A commander's own hull is his slot, and
        // a hull somebody was joined from is left alone.
        Map<Entity, List<PmcUnitEntity>> slots = new HashMap<>();
        Set<Entity> closed = new HashSet<>();
        for (PmcUnitEntity u : units) {
            Entity slot = hullOf(u) != null ? u.getVehicle() : u;
            if (u instanceof PmcCommanderEntity || roster.leaderOf(u.getUUID()) != null) {
                closed.add(slot);
            }
            if (u instanceof PmcCommanderEntity || roster.leaderOf(u.getUUID()) != null || roster.isLoner(u.getUUID())
                    || (u.getVehicle() != null && hullOf(u) == null)) {
                continue;
            }
            slots.computeIfAbsent(slot, k -> new ArrayList<>()).add(u);
        }

        List<PmcCommanderEntity> leading = new ArrayList<>();
        List<PlatoonRules.Leader> leaders = new ArrayList<>();
        Set<Entity> led = new HashSet<>();
        for (PmcCommanderEntity c : commanders) {
            if (after.containsKey(c.getId()) || roster.isLoner(c.getUUID())) continue;
            VehicleEntity hull = hullOf(c);
            if (hull != null && !led.add(hull)) continue; // two commanders in one hull: the first leads it
            leading.add(c);
            leaders.add(new PlatoonRules.Leader(c.getId(), c.getOwnerUUID(),
                    hull == null ? Domain.LAND : domainOf(hull), c.getX(), c.getZ()));
        }
        if (leading.isEmpty()) return;

        List<List<PmcUnitEntity>> crews = new ArrayList<>();
        List<PlatoonRules.Element> elements = new ArrayList<>();
        slots.forEach((slot, crew) -> {
            if (closed.contains(slot)) return;
            VehicleEntity hull = slot instanceof VehicleEntity v ? v : null;
            Platoon old = before.get(crew.get(0).getId());
            crews.add(crew);
            elements.add(new PlatoonRules.Element(slot.getId(), crew.get(0).getOwnerUUID(),
                    hull == null ? Domain.LAND : domainOf(hull), slot.getX(), slot.getZ(),
                    hull != null && HullFacts.isHelicopterHull(hull),
                    old == null || old.playerMade() ? -1 : old.commanderId()));
        });
        int[] dealt = PlatoonRules.deal(leaders, elements, SewvConfig.PLATOON_COHESION_RADIUS.get(),
                SewvConfig.PLATOON_MAX_SLOTS.get());

        int min = SewvConfig.PLATOON_MIN_SIZE.get();
        for (int l = 0; l < leading.size(); l++) {
            PmcCommanderEntity c = leading.get(l);
            List<Integer> ids = new ArrayList<>();
            ids.add(c.getId());
            if (hullOf(c) != null) addCrew(ids, slots.get(c.getVehicle()), c.getOwnerUUID());
            for (int e = 0; e < dealt.length; e++) {
                if (dealt[e] == l) addCrew(ids, crews.get(e), c.getOwnerUUID());
            }
            if (ids.size() >= min) publish(c, leaders.get(l).domain(), false, ids, before, after);
        }
    }

    private static void addCrew(List<Integer> ids, @Nullable List<PmcUnitEntity> crew, UUID owner) {
        if (crew == null) return;
        for (PmcUnitEntity u : crew) {
            if (owner.equals(u.getOwnerUUID())) ids.add(u.getId());
        }
    }

    private static void publish(PmcCommanderEntity c, Domain domain, boolean made, List<Integer> ids,
                                Map<Integer, Platoon> before, Map<Integer, Platoon> after) {
        Platoon p = before.get(c.getId());
        if (p == null || p.commanderId() != c.getId()) p = new Platoon(nextGroupId++, c.getId(), c.getUUID());
        p.fill(domain, made, ids.stream().mapToInt(Integer::intValue).toArray());
        for (int id : ids) after.put(id, p);
    }

    /** Outcome of one Join. */
    public enum JoinResult { OK, ALREADY_IN, NOT_OWNED, NO_PLATOON, OTHER_COMMANDER, WRONG_DOMAIN, FULL }

    /** The commander an entity stands for: himself, or the one aboard its hull. */
    @Nullable
    public static PmcCommanderEntity commanderOf(@Nullable Entity e) {
        if (e == null) return null;
        if (e instanceof PmcCommanderEntity c) return c;
        for (Entity p : e.getRootVehicle().getPassengers()) {
            if (p instanceof PmcCommanderEntity c) return c;
        }
        return null;
    }

    /** The player's PMC crew that joins or leaves together with {@code unit}, commanders excluded. */
    private static List<PmcUnitEntity> crewOf(PmcUnitEntity unit) {
        VehicleEntity hull = hullOf(unit);
        if (hull == null) return List.of(unit);
        List<PmcUnitEntity> crew = new ArrayList<>();
        for (Entity p : hull.getPassengers()) {
            if (p instanceof PmcUnitEntity pmc && !(p instanceof PmcCommanderEntity)
                    && unit.getOwnerUUID().equals(pmc.getOwnerUUID())) {
                crew.add(pmc);
            }
        }
        return crew;
    }

    /**
     * Joins a unit, with its whole hull, to a commander. This is what makes a platoon player-made: from the
     * first Join it holds only joined units, and that unit's domain is the platoon's. Call {@link #refresh} after.
     */
    public static JoinResult join(ServerLevel level, @Nullable Entity aimed, PmcUnitEntity unit) {
        PmcCommanderEntity commander = commanderOf(aimed);
        if (commander == null || !commander.isAlive() || !SewvConfig.PLATOON_ENABLED.get()) return JoinResult.NO_PLATOON;
        if (unit.getOwnerUUID() == null || !unit.getOwnerUUID().equals(commander.getOwnerUUID())) return JoinResult.NOT_OWNED;
        if (unit == commander) return JoinResult.ALREADY_IN;
        VehicleEntity hull = hullOf(unit);
        if (unit instanceof PmcCommanderEntity) return JoinResult.OTHER_COMMANDER;
        if (hull != null) {
            for (Entity p : hull.getPassengers()) {
                if (p instanceof PmcCommanderEntity && p != commander) return JoinResult.OTHER_COMMANDER;
            }
        }
        PlatoonRoster roster = PlatoonRoster.get(level.getServer());
        if (roster.leaderOf(unit.getUUID()) != null) return JoinResult.ALREADY_IN;

        UUID lead = commander.getUUID();
        Domain domain = hull == null ? Domain.LAND : domainOf(hull);
        Domain has = roster.domainOf(lead);
        if (has != null && has != domain) return JoinResult.WRONG_DOMAIN;

        // ponytail: unloaded members are not counted, their slots cannot be read. Store hull ids if it matters.
        Set<Integer> used = new HashSet<>();
        used.add(commander.getRootVehicle().getId());
        if (has != null) {
            for (PmcUnitEntity u : level.getEntities(EntityTypeTest.forClass(PmcUnitEntity.class),
                    u -> lead.equals(roster.leaderOf(u.getUUID())))) {
                used.add(u.getRootVehicle().getId());
            }
        }
        if (!used.contains(unit.getRootVehicle().getId()) && used.size() >= SewvConfig.PLATOON_MAX_SLOTS.get()) {
            return JoinResult.FULL;
        }

        enlist(roster, unit, lead, domain);
        // His own crew comes with him, or his hull would show no platoon.
        VehicleEntity ride = hullOf(commander);
        if (has == null && ride != null && domainOf(ride) == domain) enlist(roster, commander, lead, domain);
        return JoinResult.OK;
    }

    private static void enlist(PlatoonRoster roster, PmcUnitEntity unit, UUID commander, Domain domain) {
        for (PmcUnitEntity u : crewOf(unit)) {
            if (roster.leaderOf(u.getUUID()) == null) roster.join(u.getUUID(), commander, domain);
        }
    }

    /** Makes an auto platoon player-made as it stands, so it stops changing. Call {@link #refresh} after. */
    public static void adopt(ServerLevel level, Platoon platoon) {
        if (platoon.playerMade() || !(level.getEntity(platoon.commanderId()) instanceof PmcCommanderEntity c)) return;
        PlatoonRoster roster = PlatoonRoster.get(level.getServer());
        for (int id : platoon.memberIds()) {
            if (level.getEntity(id) instanceof PmcUnitEntity u && !(u instanceof PmcCommanderEntity)) {
                roster.join(u.getUUID(), c.getUUID(), platoon.domain());
            }
        }
    }

    /**
     * Exit: the unit and its hull leave and are not picked up again until joined. A commander who exits
     * disbands his platoon. False when there was nothing to leave. Call {@link #refresh} after.
     */
    public static boolean exit(ServerLevel level, PmcUnitEntity unit) {
        PlatoonRoster roster = PlatoonRoster.get(level.getServer());
        if (platoonOf(level, unit.getId()) == null && roster.leaderOf(unit.getUUID()) == null) return false;
        if (unit instanceof PmcCommanderEntity) {
            roster.exile(unit.getUUID());
        } else {
            for (PmcUnitEntity u : crewOf(unit)) roster.exile(u.getUUID());
        }
        return true;
    }
}
