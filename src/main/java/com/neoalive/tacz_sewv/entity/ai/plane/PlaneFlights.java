package com.neoalive.tacz_sewv.entity.ai.plane;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;

import javax.annotation.Nullable;

import com.atsuishio.superbwarfare.entity.vehicle.base.VehicleEntity;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.Level;

import com.neoalive.tacz_sewv.entity.ai.formation.FormationGeometry;
import com.neoalive.tacz_sewv.entity.ai.formation.FormationSpec;
import com.neoalive.tacz_sewv.entity.ai.support.FormationShape;
import com.neoalive.tacz_sewv.wing.guidance.WingProcedureId;

/**
 * Idle RU/US flights: the one source of who flies with whom. Each running plane goal reports its
 * hull every tick; the flights are rebuilt at most once a second per level, on the first ask past
 * the deadline, and every member reads its slot from the same result (crews numbering themselves
 * from their own views ended up in each other's slots on the ground). The leader orbits, slowed
 * so the wingmen have speed in hand; wingmen hold slots laid off it. A plane that fights, lands or
 * leaves stops reporting eligible and drops out at the next rebuild.
 */
public final class PlaneFlights {

    public static final int MAX_SIZE = 4;
    static final double JOIN = 400.0, LEAVE = 600.0, SPEED_BAND = 1.25, BAND_REACH = 800.0;
    /** The leader's share of the slowest member's cruise. */
    public static final double LEADER_SPEED = 1.0;
    /**
     * A flight's orbit radius over its widest slot offset: at 4 the inside slot flies at 0.75 of the
     * leader's speed and the outside one at 1.25, both inside a jet's envelope. The airframe's own
     * orbit (one turn radius for an agile jet) asked the outside slot for twice the leader's speed
     * and the inside one for less than a stall.
     */
    public static final double ORBIT_PER_OFFSET = 4.0;
    static final double MIN_SPACING = 18.0, SPACING_PER_WIDTH = 3.0, STEP_UP = 3.0, CARPET_BACK = 0.25;
    private static final long REBUILD_TICKS = 20, STALE_TICKS = 40;

    /** A plane offered to the clustering: id, where it is, its side and airframe. */
    public record Member(int id, double x, double z, int faction, double cruise, double width, String klass) {
        /** Without an airframe class: every plane counts as the same kind. */
        public Member(int id, double x, double z, int faction, double cruise, double width) {
            this(id, x, z, faction, cruise, width, "");
        }
    }

    /** Where a member flies: its leader, its index (0 = leader) and the flight's geometry. */
    public record Slot(int leaderId, int index, int size, double spacing, double speedCap, double orbitMin, int band) {
        public boolean leads() {
            return this.index == 0;
        }
    }

    /** What a member is doing this tick: the flight reads its leader's to fly and fight as one. */
    public record Status(int targetId, @Nullable WingProcedureId active, @Nullable PlaneWeapons.Kind kind,
                         long lastBomb) {
        public static final Status NONE = new Status(-1, null, null, Long.MIN_VALUE);
    }

    private static final class Report {
        VehicleEntity hull;
        Member member;
        boolean eligible;
        long tick;
        Status status = Status.NONE;
    }

    private static final class State {
        final Map<Integer, Report> reports = new HashMap<>();
        Map<Integer, Slot> slots = Map.of();
        long nextBuild = Long.MIN_VALUE;
        long forcedUntil = Long.MIN_VALUE;
    }

    private static final Map<Level, State> LEVELS = new WeakHashMap<>();

    private PlaneFlights() {}

    /** This tick's picture of a plane: eligible means airborne, RU/US, and not fighting or landing. */
    public static void report(VehicleEntity hull, boolean eligible, int faction, double cruise, String klass,
                              Status status, long now) {
        State st = LEVELS.computeIfAbsent(hull.level(), l -> new State());
        Report r = st.reports.computeIfAbsent(hull.getId(), k -> new Report());
        r.hull = hull;
        r.eligible = eligible;
        r.tick = now;
        r.member = new Member(hull.getId(), hull.getX(), hull.getZ(), faction, cruise, hull.getBbWidth(), klass);
        r.status = status;
    }

    public static void remove(VehicleEntity hull) {
        State st = LEVELS.get(hull.level());
        if (st != null) st.reports.remove(hull.getId());
    }

    /** This plane's slot, or null when it flies alone. */
    @Nullable
    public static Slot of(VehicleEntity hull, long now) {
        State st = LEVELS.get(hull.level());
        if (st == null) return null;
        if (now >= st.nextBuild) {
            st.nextBuild = now + REBUILD_TICKS;
            st.reports.values().removeIf(r -> now - r.tick > STALE_TICKS || !r.hull.isAlive());
            List<Member> members = new ArrayList<>();
            for (Report r : st.reports.values()) if (r.eligible) members.add(r.member);
            st.slots = cluster(members, st.slots);
        }
        return st.slots.get(hull.getId());
    }

    /** A member's last reported status. */
    public static Status status(Level level, int hullId) {
        State st = LEVELS.get(level);
        Report r = st == null ? null : st.reports.get(hullId);
        return r == null ? Status.NONE : r.status;
    }

    /** The flight's target: the leader's, else the first member's (by slot) that has one; -1 for none. */
    public static int flightTarget(Level level, Slot slot) {
        State st = LEVELS.get(level);
        if (st == null) return -1;
        int lead = status(level, slot.leaderId()).targetId();
        if (lead >= 0) return lead;
        int best = -1, bestIndex = Integer.MAX_VALUE;
        for (Map.Entry<Integer, Slot> e : st.slots.entrySet()) {
            Slot other = e.getValue();
            if (other.leaderId() != slot.leaderId() || other.index() >= bestIndex) continue;
            int t = status(level, e.getKey()).targetId();
            if (t >= 0) {
                best = t;
                bestIndex = other.index();
            }
        }
        return best;
    }

    /** The leader of a slot, if it is still in the level. */
    @Nullable
    public static VehicleEntity leader(Level level, Slot slot) {
        Entity e = level.getEntity(slot.leaderId());
        return e instanceof VehicleEntity v && v.isAlive() ? v : null;
    }

    public static void clear() {
        LEVELS.clear();
    }

    /** Debug: every RU/US plane counts as idle until {@code until} (game time), and flights rebuild now. */
    public static void force(Level level, long until) {
        State st = LEVELS.computeIfAbsent(level, l -> new State());
        st.forcedUntil = until;
        st.nextBuild = Long.MIN_VALUE;
    }

    public static boolean forced(Level level, long now) {
        State st = LEVELS.get(level);
        return st != null && now < st.forcedUntil;
    }

    /** One line per flight, for the debug command. */
    public static List<String> summary(Level level) {
        State st = LEVELS.get(level);
        List<String> out = new ArrayList<>();
        if (st == null) return out;
        out.add(st.reports.size() + " planes reporting, " + st.slots.size() + " in flights");
        Map<Integer, List<Integer>> byLead = new java.util.TreeMap<>();
        st.slots.forEach((id, slot) -> byLead.computeIfAbsent(slot.leaderId(), k -> new ArrayList<>()).add(id));
        byLead.forEach((lead, ids) -> out.add("flight of " + ids.size() + ", lead " + lead + ": " + ids));
        return out;
    }

    // --- Pure -------------------------------------------------------------------------------------

    /**
     * Members to slots. Last pass's flights are kept while their leader is still eligible and each
     * member stays in reach and in the speed band; open slots fill before new flights form; a new
     * flight is led by its lowest id. Order inside a flight is leader, old members in their old
     * order, then joiners by id, so a rebuild never reshuffles anyone already flying.
     */
    public static Map<Integer, Slot> cluster(List<Member> members, Map<Integer, Slot> previous) {
        Map<Integer, Member> byId = new HashMap<>();
        for (Member m : members) byId.put(m.id(), m);
        List<Member> sorted = new ArrayList<>(members);
        sorted.sort(Comparator.comparingInt(Member::id));

        Map<Integer, List<Member>> flights = new LinkedHashMap<>();
        Map<Integer, Boolean> taken = new HashMap<>();
        // Keep last pass's flights.
        Map<Integer, List<Map.Entry<Integer, Slot>>> old = new HashMap<>();
        for (Map.Entry<Integer, Slot> e : previous.entrySet()) {
            old.computeIfAbsent(e.getValue().leaderId(), k -> new ArrayList<>()).add(e);
        }
        old.keySet().stream().sorted().forEach(leaderId -> {
            Member lead = byId.get(leaderId);
            if (lead == null) return;
            List<Member> f = new ArrayList<>();
            f.add(lead);
            old.get(leaderId).stream().sorted(Comparator.comparingInt(e -> e.getValue().index()))
                    .map(e -> byId.get(e.getKey()))
                    .filter(m -> m != null && m.id() != leaderId && fits(lead, m, LEAVE))
                    .forEach(f::add);
            if (f.size() < 2) return;
            flights.put(leaderId, f);
            for (Member m : f) taken.put(m.id(), true);
        });
        // Same airframe class first: fill open slots, then form new flights, both of one class only.
        // Whatever is left joins any flight with room, then forms mixed flights. A preference, not a
        // gate: a fighter flies with gunships only when no fighter flight is to be had.
        fill(sorted, flights, taken, true);
        form(sorted, flights, taken, true);
        fill(sorted, flights, taken, false);
        form(sorted, flights, taken, false);

        Map<Integer, Integer> bands = bands(flights, previous);
        Map<Integer, Slot> out = new HashMap<>();
        for (List<Member> f : flights.values()) {
            double width = 0.0, slowest = Double.POSITIVE_INFINITY;
            for (Member m : f) {
                width = Math.max(width, m.width());
                slowest = Math.min(slowest, m.cruise());
            }
            double spacing = Math.max(MIN_SPACING, SPACING_PER_WIDTH * width);
            for (int i = 0; i < f.size(); i++) {
                out.put(f.get(i).id(), new Slot(f.get(0).id(), i, f.size(), spacing, LEADER_SPEED * slowest,
                        ORBIT_PER_OFFSET * widestOffset(f.size(), spacing), bands.get(f.get(0).id())));
            }
        }
        return out;
    }

    /** The largest sideways offset of any wingman from the leader, for a flight of {@code size}. */
    public static double widestOffset(int size, double spacing) {
        double out = 0.0;
        for (int i = 1; i < size; i++) {
            double[] p = slotPoint(0.0, 0.0, 0.0, 0.0, 1.0, i, size, spacing);
            out = Math.max(out, Math.abs(p[0]));
        }
        return out;
    }

    /**
     * Height band per flight, keyed by leader id: no two flights whose leaders are within
     * {@link #BAND_REACH} share one. Flights that existed last pass go first and keep their band if it
     * is still free, so a newcomer never bumps a flight already on station; the rest take the lowest
     * free band, in leader id order.
     */
    private static Map<Integer, Integer> bands(Map<Integer, List<Member>> flights, Map<Integer, Slot> previous) {
        List<Integer> order = new ArrayList<>(flights.keySet());
        order.sort(Comparator.comparing((Integer id) -> previous.containsKey(id) && previous.get(id).leads() ? 0 : 1)
                .thenComparing(id -> id));
        Map<Integer, Integer> out = new HashMap<>();
        for (int lead : order) {
            Member me = flights.get(lead).get(0);
            java.util.Set<Integer> used = new java.util.HashSet<>();
            out.forEach((other, band) -> {
                if (dist(me, flights.get(other).get(0)) <= BAND_REACH) used.add(band);
            });
            Slot was = previous.get(lead);
            int band = was != null && was.leads() && !used.contains(was.band()) ? was.band() : 0;
            while (used.contains(band)) band++;
            out.put(lead, band);
        }
        return out;
    }

    private static boolean fits(Member lead, Member m, double reach) {
        if (m.faction() != lead.faction() || dist(lead, m) > reach) return false;
        double ratio = m.cruise() / Math.max(lead.cruise(), 1.0E-6);
        return ratio <= SPEED_BAND && ratio >= 1.0 / SPEED_BAND;
    }

    /** Unplaced members into open slots of flights in reach, the nearest first. */
    private static void fill(List<Member> sorted, Map<Integer, List<Member>> flights, Map<Integer, Boolean> taken,
                             boolean sameClassOnly) {
        for (Member m : sorted) {
            if (taken.containsKey(m.id())) continue;
            List<Member> best = null;
            double bestD = Double.POSITIVE_INFINITY;
            for (List<Member> f : flights.values()) {
                if (f.size() >= MAX_SIZE || !fits(f.get(0), m, JOIN)) continue;
                if (sameClassOnly && !sameClass(f.get(0), m)) continue;
                double d = dist(f.get(0), m);
                if (d < bestD) {
                    bestD = d;
                    best = f;
                }
            }
            if (best != null) {
                best.add(m);
                taken.put(m.id(), true);
            }
        }
    }

    /** New flights from unplaced members, lowest id leading, nearest first. */
    private static void form(List<Member> sorted, Map<Integer, List<Member>> flights, Map<Integer, Boolean> taken,
                             boolean sameClassOnly) {
        for (Member lead : sorted) {
            if (taken.containsKey(lead.id())) continue;
            List<Member> near = new ArrayList<>();
            for (Member m : sorted) {
                if (m.id() != lead.id() && !taken.containsKey(m.id()) && fits(lead, m, JOIN)
                        && (!sameClassOnly || sameClass(lead, m))) {
                    near.add(m);
                }
            }
            if (near.isEmpty()) continue;
            near.sort(Comparator.comparingDouble(m -> dist(lead, m)));
            List<Member> f = new ArrayList<>();
            f.add(lead);
            for (Member m : near) {
                if (f.size() >= MAX_SIZE) break;
                f.add(m);
            }
            f.subList(1, f.size()).sort(Comparator.comparingInt(Member::id));
            flights.put(lead.id(), f);
            for (Member m : f) taken.put(m.id(), true);
        }
    }

    private static boolean sameClass(Member a, Member b) {
        return a.klass().equals(b.klass());
    }

    private static double dist(Member a, Member b) {
        return Math.hypot(a.x() - b.x(), a.z() - b.z());
    }

    /**
     * World position of wingman {@code index} (1..size-1) behind a leader at (lx, ly, lz) heading
     * (hx, hz) (unit, horizontal). Two ship: echelon right. Three: a vic. Four: a finger four (the
     * kernel's wedge). Each rank steps up so no wingman shares the leader's altitude.
     */
    public static double[] slotPoint(double lx, double ly, double lz, double hx, double hz, int index, int size,
                                     double spacing) {
        return slotPoint(lx, ly, lz, hx, hz, index, size, spacing, false);
    }

    /**
     * As above; {@code carpet} lays the flight as a line abreast for a level bombing run: wingmen
     * alternate left and right of the leader, a spacing apart, a quarter spacing behind its line.
     */
    public static double[] slotPoint(double lx, double ly, double lz, double hx, double hz, int index, int size,
                                     double spacing, boolean carpet) {
        if (carpet) {
            int rank = (index + 1) / 2;
            double right = (index % 2 != 0 ? -1.0 : 1.0) * rank * spacing;
            double back = CARPET_BACK * spacing;
            return new double[] {lx - hx * back - hz * right, ly + STEP_UP * index, lz - hz * back + hx * right};
        }
        FormationShape shape = size == 2 ? FormationShape.ECHELON_RIGHT : FormationShape.WEDGE;
        FormationSpec spec = new FormationSpec(shape, spacing, 1.0, 1.0, 1, FormationSpec.Placement.TRAIL);
        double back = FormationGeometry.back(spec, index, size);
        double right = FormationGeometry.lateral(spec, index, size);
        // Right of (hx, hz) in Minecraft's frame (x east, z south) is (-hz, hx).
        return new double[] {lx - hx * back - hz * right, ly + STEP_UP * index, lz - hz * back + hx * right};
    }
}
