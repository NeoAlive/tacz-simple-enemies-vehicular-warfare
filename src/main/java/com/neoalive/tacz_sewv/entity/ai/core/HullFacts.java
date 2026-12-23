package com.neoalive.tacz_sewv.entity.ai.core;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.WeakHashMap;
import java.util.concurrent.ConcurrentHashMap;

import javax.annotation.Nullable;

import com.atsuishio.superbwarfare.data.vehicle.subdata.EngineInfo;
import com.atsuishio.superbwarfare.data.vehicle.subdata.EngineType;
import com.atsuishio.superbwarfare.data.vehicle.subdata.SeatInfo;
import com.atsuishio.superbwarfare.entity.vehicle.base.ArtilleryEntity;
import com.atsuishio.superbwarfare.entity.vehicle.base.VehicleEntity;
import net.minecraft.Util;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.level.Level;
import net.minecraftforge.registries.ForgeRegistries;

import com.neoalive.tacz_sewv.compat.AshAmmoCompat;
import com.neoalive.tacz_sewv.compat.NpcVehicleOverrides;
import com.neoalive.tacz_sewv.compat.fcp.FcpMortarCompat;
import com.neoalive.tacz_sewv.config.SewvConfig;
import com.neoalive.tacz_sewv.entity.ai.maneuver.WheelTurnModel;
import com.neoalive.tacz_sewv.entity.ai.support.CarrierRules;
import com.neoalive.tacz_sewv.util.GlobalPools;
import com.neoalive.tacz_sewv.util.VehicleRoleCatalog;
import com.neoalive.tacz_sewv.util.VehicleRoleResolver;
import com.neoalive.tacz_sewv.util.VehicleTags;
import com.neoalive.tacz_sewv.util.WorldVehicleClasses;
import com.neoalive.tacz_sewv.util.WorldVehiclePools;

/**
 * Drivetrain facts about the hull a crew is riding, cached for its lifetime.
 *
 * <p>Both are read from {@code data().compute()}, which is far too expensive to call from
 * an AI tick, and neither can change mid-drive — so they are resolved once per hull and
 * held. {@link #attach} is keyed on entity identity, so calling it every tick costs a
 * reference comparison and re-boarding the same hull reuses the answers.
 *
 * <p>Reads are defensive: unreadable hull data must never crash the AI tick, and each
 * fact falls back to the answer whose behaviour is the safe one.
 */
public final class HullFacts {

    private static final List<String> IFV_NAME_CLUES = List.of(
            "bradley", "bmp", "bmd", "cv90", "cv_90", "puma", "marder",
            "lav", "aavp", "btr", "stryker", "zbd", "ajax");
    private static final List<String> MISSILE_SYSTEM_NAME_CLUES = List.of("sapsan", "grim2");
    private static final List<String> ANTI_AIR_NAME_CLUES = List.of("gepard", "pantsir", "pa_pantsir");
    private static final List<String> ARTILLERY_NAME_CLUES = List.of(
            "plz_05", "mk_42", "mle_1934", "bl_132", "tos", "himars");
    /** Substrings that look like IFV clues but are softskin technicals. */
    private static final List<String> IFV_DENY = List.of("hilux_bmp", "toyota_hilux_bmp");
    /** Substrings that put an armed or special-purpose truck variant outside the carrier class. */
    private static final List<String> CARRIER_DENY = List.of(
            "grad", "fuel", "zu23", "_hmg", "_tow", "_rocket", "_kornet", "_spg9", "_mortar", "_bmp");

    /** Troop carrier class. GROUND comes from id cues, the air kinds from seat data. */
    public enum CarrierKind { NONE, GROUND, ROTOR, PLANE }

    /** Identity only: an SBW {@code VehicleEntity}, or a profiled hull (see {@link #attachProfile}). */
    private Object hullKey;
    private boolean helicopter;
    private boolean plane;
    private boolean tracked;
    private boolean wheeled;
    private boolean ship;
    private boolean groundMobile;
    private boolean ifv;
    private boolean missileSystem;
    private boolean antiAir;
    private boolean artillery;
    private boolean tank;
    private boolean technical;
    private boolean mortar;
    private boolean special;
    private VehicleRoleCatalog.Role role = VehicleRoleCatalog.Role.CARRIER;
    private VehicleRoleCatalog.Handler handler = VehicleRoleCatalog.Handler.NONE;
    private CarrierKind carrier = CarrierKind.NONE;
    /** SBW {@code SteeringSpeed} for a wheeled hull; NaN = unreadable (the maneuver planner refuses). */
    private double steeringSpeed = Double.NaN;
    /** SBW {@code SteeringSpeed} for any ground hull, wheeled or tracked; the pivot model reads it. */
    private double turnSteeringSpeed = Double.NaN;
    /** SBW {@code MaxForwardSpeedRate} / {@code MaxBackwardSpeedRate}, as magnitudes; NaN = unreadable. */
    private double forwardRate = Double.NaN;
    private double backwardRate = Double.NaN;
    private HullPace.Rec pace;
    private Set<Integer> crewSeats = Set.of(0);
    private Set<Integer> climbSeats = Set.of();

    // Keyed on entity identity, not per-instance: callers with no attached HullFacts (the ballistic
    // translation redirect, which fires on a bullet hit rather than a crew AI tick) still want the
    // cache. EngineType cannot change during a hull's lifetime (see computeShip below), so unlike
    // VehicleWeapons' per-tick GunMapCache this never needs invalidating - only server-thread callers
    // ever reach it (ballistic translation gates client-side out first), so a plain WeakHashMap is safe.
    private static final Map<VehicleEntity, EngineType> ENGINE_TYPE_CACHE = new WeakHashMap<>();
    private static final Map<VehicleEntity, CarrierKind> CARRIER_CACHE = new WeakHashMap<>();

    public void attach(VehicleEntity v) {
        if (this.hullKey == v) return;
        this.hullKey = v;
        this.helicopter = computeHelicopter(v);
        this.plane = computePlane(v);
        this.tracked = computeTracked(v);
        this.wheeled = computeWheeled(v);
        this.steeringSpeed = this.wheeled ? computeSteeringSpeed(v) : Double.NaN;
        boolean ground = this.wheeled || this.tracked;
        this.turnSteeringSpeed = ground ? computeSteeringSpeed(v) : Double.NaN;
        this.forwardRate = ground ? engineRate(v, "MaxForwardSpeedRate", SBW_DEFAULT_FORWARD_RATE) : Double.NaN;
        this.backwardRate = ground ? engineRate(v, "MaxBackwardSpeedRate", SBW_DEFAULT_BACKWARD_RATE) : Double.NaN;
        this.pace = ground ? HullPace.of(v.getType()) : null;
        this.ship = computeShip(v);
        this.groundMobile = computeGroundMobile(v);
        applyResolved(v, ground);
        this.crewSeats = this.ifv || this.carrier == CarrierKind.GROUND ? computeCrewSeats(v) : Set.of(0);
        this.climbSeats = SewvConfig.TANK_RIDER_DISMOUNT_ENABLED.get() ? computeClimbSeats(v) : Set.of();
    }

    /**
     * Facts for a hull that is not an SBW one (compat/lv). Only the locomotion class is known;
     * every role a hull's SBW data would reveal (IFV, artillery, AA, missile system) reads false,
     * the crew is the driver alone, and steering speed is NaN so the maneuver planner refuses and
     * the legacy back-and-fill turns a wheeled hull.
     */
    public void attachProfile(Entity hull, HullProfile p) {
        if (this.hullKey == hull) return;
        this.hullKey = hull;
        this.helicopter = false;
        this.plane = false;
        this.tracked = p.tracked();
        this.wheeled = p.wheeled();
        this.steeringSpeed = p.steeringSpeed();
        this.turnSteeringSpeed = Double.NaN;
        this.forwardRate = Double.NaN;
        this.backwardRate = Double.NaN;
        this.pace = null;
        this.ship = p.ship();
        this.groundMobile = p.tracked() || p.wheeled();
        this.ifv = false;
        this.missileSystem = false;
        this.antiAir = false;
        this.artillery = false;
        this.tank = false;
        this.technical = false;
        this.mortar = false;
        this.special = false;
        this.role = VehicleRoleCatalog.Role.CARRIER;
        this.handler = VehicleRoleCatalog.Handler.NONE;
        this.carrier = CarrierKind.NONE;
        this.crewSeats = Set.of(0);
        this.climbSeats = Set.of();
    }

    /**
     * Rotary-wing hulls, flown by {@link DriveHelicopterGoal} (hover/vertical climb). Read off the
     * engine TYPE, not {@code getEngineInfo() instanceof EngineInfo.Helicopter}: SBW's fixed-wing
     * {@code EngineInfo.Aircraft} <b>subclasses</b> {@code Helicopter}, so the instanceof test also
     * matched planes and handed them to the hover autopilot. {@code EngineType.HELICOPTER} and
     * {@code EngineType.AIRCRAFT} are distinct enum values, so this cleanly excludes planes — which
     * fly through {@link DrivePlaneGoal} instead.
     */
    public boolean isHelicopter() {
        return this.helicopter;
    }

    /** Fixed-wing aircraft ({@link EngineType#AIRCRAFT}): forward-airspeed lift, no hover — flown by
     * {@link DrivePlaneGoal}. Mutually exclusive with {@link #isHelicopter()}. */
    public boolean isPlane() {
        return this.plane;
    }

    /** Tracked hulls pivot in place; wheeled ones must roll through a turn. */
    public boolean isTracked() {
        return this.tracked;
    }

    /**
     * {@link EngineType#WHEEL} — cannot turn in place; must roll through turns and back-and-fill
     * when the bearing is behind the beam. See {@link VehicleDriver}.
     */
    public boolean isWheeled() {
        return this.wheeled;
    }

    /**
     * SBW {@code SteeringSpeed} of a wheeled hull, the one per-hull input to its turn radius (SBW
     * has no wheelbase or steer angle; see {@code WheelTurnModel}). NaN when not wheeled or
     * unreadable. An absent field is SBW's own default, which is what SBW really drives it at.
     */
    public double steeringSpeed() {
        return this.steeringSpeed;
    }

    /** SBW {@code SteeringSpeed} of any ground hull; NaN off the ground or unreadable. */
    public double turnSteeringSpeed() {
        return this.turnSteeringSpeed;
    }

    /** Data top-speed rate ahead, a magnitude; NaN for LV hulls, non-ground hulls or unreadable data. */
    public double forwardRate() {
        return this.forwardRate;
    }

    /** Data top-speed rate astern, a magnitude (SBW's own default is negative); NaN as {@link #forwardRate}. */
    public double backwardRate() {
        return this.backwardRate;
    }

    /** Measured pace for this hull's type; null for LV and non-ground hulls. */
    public HullPace.Rec pace() {
        return this.pace;
    }

    /** Wheel or track hulls only — excludes {@code FIXED} emplacements (they don't drive),
     * ships, helicopters and planes. Gates {@link TreeFellingSupport}. */
    public boolean isGroundMobile() {
        return this.groundMobile;
    }

    /**
     * Ships ({@link EngineInfo.Ship}) drive through {@link DriveVehicleGoal} the same as any
     * ground hull — same input flags, same combat doctrine, same terrain sensor (already
     * amphibious-aware, see {@code GroundTerrainSensor.computeAmphibious}) — the only thing this
     * fact changes is which {@code PathFinder}/node evaluator pair {@code recomputePath} picks,
     * since a hull that floats needs {@code ShipVehicleNodeEvaluator}'s water-surface search
     * instead of {@code GroundVehicleNodeEvaluator}'s land one (which blocks only water deeper
     * than a one-block ford).
     * {@code isTracked()} is already correctly {@code false} for a ship (no {@code TrackRotSpeed}
     * in its data), so the existing wheeled "roll through the turn" steering branch already
     * matches a ship's own physics (turn rate scales with speed — it can't pivot at a standstill)
     * with no changes needed there either.
     */
    public boolean isShip() {
        return this.ship;
    }

    /**
     * Carries a dismount squad rather than just a crew, so it puts its infantry on the ground when
     * the shooting starts — see {@link com.neoalive.tacz_sewv.entity.ai.support.DismountSequence}.
     */
    public boolean isIfv() {
        return this.ifv;
    }

    public boolean isTank() {
        return this.tank;
    }

    public boolean isTechnical() {
        return this.technical;
    }

    public boolean isMortar() {
        return this.mortar;
    }

    public boolean isSpecial() {
        return this.special;
    }

    public VehicleRoleCatalog.Role role() {
        return this.role;
    }

    public VehicleRoleCatalog.Handler handler() {
        return this.handler;
    }

    /**
     * Coordinate ballistic launcher (ASH Sapsan): no SBW gun loop — stop, arm pod, fire at a mark.
     * See {@link ManMissileSystemGoal}.
     */
    public boolean isMissileSystem() {
        return this.missileSystem;
    }

    /** Prefers airborne targets (HELICOPTER / AIRCRAFT riders). See {@link CrewTargetPriorityGoal}. */
    public boolean isAntiAir() {
        return this.antiAir;
    }

    /**
     * Self-propelled / bindable artillery (PLZ-05, coastal guns). Waits for fire missions rather
     * than free-fighting at close range. See {@link ArtillerySupport}.
     */
    public boolean isArtillery() {
        return this.artillery;
    }

    /**
     * Troop carrier. A GROUND carrier drops its squad on any contact and recalls it afterwards
     * ({@link com.neoalive.tacz_sewv.entity.ai.support.CarrierRecall}); a ROTOR or PLANE carrier
     * parachutes it onto armour ({@link com.neoalive.tacz_sewv.entity.ai.support.AirDropSequence}).
     */
    public CarrierKind carrierKind() {
        return this.carrier;
    }

    public boolean isCarrier() {
        return this.carrier != CarrierKind.NONE;
    }

    /** Cached per hull for callers with no attached facts. Server thread only. */
    public static CarrierKind carrierKindOf(VehicleEntity v) {
        if (v == null) return CarrierKind.NONE;
        CarrierKind cached = CARRIER_CACHE.get(v);
        if (cached != null) return cached;
        HullFacts f = new HullFacts();
        f.attach(v);
        CARRIER_CACHE.put(v, f.carrier);
        return f.carrier;
    }

    public static boolean isArtilleryHull(VehicleEntity v) {
        VehicleRoleCatalog.Role role = resolve(v).role();
        return role == VehicleRoleCatalog.Role.ARTILLERY || role == VehicleRoleCatalog.Role.MORTAR;
    }

    /**
     * The seats that stay buttoned up on an IFV: the <b>driver</b> and the <b>turret</b>. Everyone
     * else is a dismount.
     *
     * <p>Deliberately not "every seat that has a weapon", which is the obvious rule and does not
     * survive the actual data: SuperbWarfare's own {@code bmp_2} arms all six of its rear seats
     * with firing-port MGs, so that rule would empty nothing at all from one of the commonest RU
     * hulls, while {@code t_90a} — a tank — has a weaponless seat that rule would empty.
     * Counting weapons finds the turret wherever the pack put it, which matters because that is
     * not a convention either: SBW and MCSP hulls put the turret in seat 0, while FCP's BMPs put a
     * <em>weaponless driver</em> there and the turret in seat 1. Seat 0 is always the driver
     * regardless — SuperbWarfare's driver is simply the first passenger.
     */
    public Set<Integer> crewSeats() {
        return this.crewSeats;
    }

    /**
     * Seats posed as a tank-rider handhold (SuperbWarfare's {@code Pose == "Climb"}) rather than a
     * real crew station — {@code DriveVehicleGoal}'s dismount-utilization feature empties these out
     * in combat and {@code SeekAbandonedVehicleGoal} lets an idle unit refill them once quiet.
     *
     * <p>Deliberately NOT "seats with no weapon", the same trap {@link #crewSeats} already avoids
     * for IFVs: {@code m_1a_2}/{@code ztz_99a} both carry a SECOND weaponless seat (a loader/extra
     * crewman) alongside their two actual {@code Climb} seats, and a "no weapon" rule would empty
     * that seat too — exactly the "commander walks off the tank" bug this is written to not have.
     * {@code Pose} is a real, SBW-rendered animation state (see {@code HumanoidModelMixin}, which
     * special-cases {@code "Climb"}/{@code "Pilot"}/{@code "Tow"}/{@code "Stand"} for how a
     * passenger is drawn), not a loose convention — any addon hull wanting a rider visibly clinging
     * to the exterior has to use the same value to get that rendering, so this holds up on
     * MCSP/FCP/ashvehicles hulls the same way it does on SuperbWarfare's own.
     */
    public Set<Integer> climbSeats() {
        return this.climbSeats;
    }

    private static Set<Integer> computeClimbSeats(VehicleEntity v) {
        try {
            int seats = Math.max(1, v.getMaxPassengers());
            Set<Integer> result = new HashSet<>();
            for (int seat = 0; seat < seats; seat++) {
                SeatInfo info = v.getSeat(seat);
                if (info != null && "Climb".equals(info.pose)) result.add(seat);
            }
            return result;
        } catch (Exception ignored) {
            return Set.of(); // unreadable seats: nothing to dismount rather than guessing
        }
    }

    /** What a seat index IS, per the hull's own seat data — callers layer policy on top. */
    public enum SeatKind {
        /** Seat 0 — SuperbWarfare's driver is simply the first passenger, data or no data. */
        DRIVER,
        /** A seat with one or more weapons bound to it (a gunner / firing-port station). */
        WEAPONED,
        /** A {@code Pose == "Climb"} tank-rider handhold. */
        CLIMB,
        /** Readable, unarmed, not Climb — a passenger compartment seat. */
        PLAIN,
        /** Unreadable hull data or a seat index past the data's end. */
        UNKNOWN
    }

    /**
     * Direct (uncached) seat classification for one-off reads — the per-hull cached path is
     * {@link #crewSeats}/{@link #climbSeats}. {@code CommanderSeating} and
     * {@code CrewSeatPromotion} layer their opposite Climb policies over this shared kernel.
     */
    public static SeatKind seatKind(VehicleEntity v, int seat) {
        if (seat == 0) return SeatKind.DRIVER;
        try {
            SeatInfo info = v.getSeat(seat);
            if (info == null) return SeatKind.UNKNOWN;
            if ("Climb".equals(info.pose)) return SeatKind.CLIMB;
            List<String> weapons = info.weapons();
            return weapons != null && !weapons.isEmpty() ? SeatKind.WEAPONED : SeatKind.PLAIN;
        } catch (Exception ignored) {
            return SeatKind.UNKNOWN;
        }
    }

    /**
     * True when {@code v} has at least one unoccupied seat and EVERY unoccupied seat is a
     * {@link #climbSeats} seat — the signal {@code SeekAbandonedVehicleGoal} uses to let a
     * still-crewed tank-rider hull count as worth boarding without reintroducing the IFV recall
     * ({@code DismountSequence}'s troop-compartment seats are never {@code Climb}-posed,
     * so they never match this and stay excluded exactly as before). A vacant DRIVER/gunner/commander
     * seat does not qualify — this is refilling a hitchhiker slot, not reinforcing a partial crew.
     *
     * <p>Static, not part of the per-instance cache above: this evaluates arbitrary CANDIDATE hulls
     * during a scavenging scan, not the one hull a drive goal is attached to for its whole tick.
     */
    public static boolean hasFreeClimbSeat(VehicleEntity v) {
        if (!SewvConfig.TANK_RIDER_DISMOUNT_ENABLED.get()) return false;
        try {
            int seats = Math.max(1, v.getMaxPassengers());
            Set<Integer> occupied = new HashSet<>();
            for (Entity passenger : v.getPassengers()) {
                int seat = v.getSeatIndex(passenger);
                if (seat >= 0) occupied.add(seat);
            }
            boolean foundFreeClimb = false;
            for (int seat = 0; seat < seats; seat++) {
                if (occupied.contains(seat)) continue;
                SeatInfo info = v.getSeat(seat);
                if (info == null || !"Climb".equals(info.pose)) return false; // a non-climb seat is free
                foundFreeClimb = true;
            }
            return foundFreeClimb;
        } catch (Exception ignored) {
            return false; // unreadable: don't treat as board-worthy
        }
    }

    private static Set<Integer> computeCrewSeats(VehicleEntity v) {
        try {
            return crewSeatsOf(seatsOf(v));
        } catch (Exception ignored) {
            return Set.of(0); // unreadable seats: keep everyone aboard rather than empty the hull
        }
    }

    /** Seat data of a live hull, in seat order; an entry may be null where the data has none. */
    private static List<SeatInfo> seatsOf(VehicleEntity v) {
        int seats = Math.max(1, v.getMaxPassengers());
        List<SeatInfo> out = new ArrayList<>(seats);
        for (int seat = 0; seat < seats; seat++) out.add(v.getSeat(seat));
        return out;
    }

    private static Set<Integer> crewSeatsOf(List<SeatInfo> seats) {
        int turret = 0;
        int most = -1;
        for (int seat = 0; seat < seats.size(); seat++) {
            SeatInfo info = seats.get(seat);
            List<String> weapons = info == null ? null : info.weapons();
            int count = weapons == null ? 0 : weapons.size();
            if (count > most) {
                most = count;
                turret = seat;
            }
        }
        // Set.of rejects duplicates, and on most hulls the driver IS the turret.
        return turret == 0 ? Set.of(0) : Set.of(0, turret);
    }

    /**
     * Matched on the registry id rather than read from the hull data, because <b>nothing in the
     * vehicle data says "IFV"</b>. Seat counts don't separate them (a T-90A has a spare seat too)
     * and neither do weapons (SuperbWarfare's BMP-2 arms all six of its rear seats with
     * firing-port MGs). The id is the only signal that actually tracks the vehicle class, which
     * is why the clue list is config — an addon's hull is caught without this mod knowing it.
     */
    /**
     * The same IFV test, for callers with no crew to attach a {@link HullFacts} to (the map
     * markers, which classify a hull they only ever look at). Cheap — a registry-id string match,
     * no vehicle-data compute.
     */
    public static boolean isIfvHull(VehicleEntity v) {
        return resolve(v).role() == VehicleRoleCatalog.Role.IFV;
    }

    public static boolean isMissileSystemHull(VehicleEntity v) {
        return resolve(v).role() == VehicleRoleCatalog.Role.MISSILE_SYSTEM;
    }

    public static boolean isAntiAirHull(VehicleEntity v) {
        return resolve(v).role() == VehicleRoleCatalog.Role.ANTI_AIR;
    }

    public static boolean isTankHull(VehicleEntity v) {
        return resolve(v).role() == VehicleRoleCatalog.Role.TANK;
    }

    /**
     * Design crew-seat count for AI aim scaling — driver (+ turret on IFVs), never the
     * infantry squad hanging in rear seats. At least 1.
     */
    public static int crewSeatCount(VehicleEntity v) {
        HullFacts facts = new HullFacts();
        facts.attach(v);
        return Math.max(1, facts.crewSeats().size());
    }

    private void applyResolved(VehicleEntity v, boolean ground) {
        VehicleRoleCatalog.Entry entry = resolve(v);
        this.role = entry.role();
        this.handler = entry.handler();
        this.special = entry.special();
        this.tank = this.role == VehicleRoleCatalog.Role.TANK;
        this.technical = this.role == VehicleRoleCatalog.Role.TECHNICAL;
        this.mortar = this.role == VehicleRoleCatalog.Role.MORTAR;
        this.missileSystem = this.role == VehicleRoleCatalog.Role.MISSILE_SYSTEM;
        this.antiAir = this.role == VehicleRoleCatalog.Role.ANTI_AIR;
        this.artillery = this.role == VehicleRoleCatalog.Role.ARTILLERY;
        this.ifv = this.role == VehicleRoleCatalog.Role.IFV && SewvConfig.IFV_DISMOUNTS_ENABLED.get();
        this.carrier = carrierKindFor(v, ground, this.role);
    }

    private CarrierKind carrierKindFor(VehicleEntity v, boolean ground, VehicleRoleCatalog.Role role) {
        try {
            if (this.helicopter || this.plane) {
                if (!SewvConfig.AIR_CARRIER_DROP_ENABLED.get()) return CarrierKind.NONE;
                List<SeatInfo> seats = seatsOf(v);
                int[] counts = new int[seats.size()];
                for (int seat = 0; seat < seats.size(); seat++) {
                    SeatInfo info = seats.get(seat);
                    if (info == null) return CarrierKind.NONE;
                    List<String> weapons = info.weapons();
                    counts[seat] = weapons == null ? 0 : weapons.size();
                }
                if (!CarrierRules.airCarrier(true, counts)) return CarrierKind.NONE;
                return this.helicopter ? CarrierKind.ROTOR : CarrierKind.PLANE;
            }
            if (!ground || role != VehicleRoleCatalog.Role.CARRIER) return CarrierKind.NONE;
            if (!SewvConfig.GROUND_CARRIER_DISMOUNT_ENABLED.get()) return CarrierKind.NONE;
            return CarrierKind.GROUND;
        } catch (Exception ignored) {
            return CarrierKind.NONE;
        }
    }

    /** Role tags read off static vehicle data, by the same rules {@link #attach} applies to a live hull. */
    public record Roles(
            boolean ifv,
            boolean missileSystem,
            boolean antiAir,
            boolean artillery,
            CarrierKind carrier,
            boolean tank,
            boolean technical,
            boolean mortar,
            boolean special,
            VehicleRoleCatalog.Role role,
            VehicleRoleCatalog.Handler handler) {}

    /**
     * {@link Roles} for a vehicle type with no hull to attach to (the pool editor's index). {@code seats}
     * is the type's default seat data; {@code level} supplies the world's cue lists, null for the built-ins.
     */
    public static Roles rolesOf(String id, @Nullable EngineType engine, List<SeatInfo> seats, @Nullable Level level) {
        VehicleRoleCatalog.Entry entry = resolve(id, engine, seats, level, false, FcpMortarCompat.isMortarHull(id),
                AshAmmoCompat.isMissileSystemHull(id));
        EngineType t = NpcVehicleOverrides.applyEngineHint(id, engine);
        boolean heli = t == EngineType.HELICOPTER;
        boolean plane = t == EngineType.AIRCRAFT;
        CarrierKind carrier = CarrierKind.NONE;
        try {
            List<SeatInfo> padded = seats.isEmpty() ? java.util.Collections.singletonList(null) : seats;
            if (heli || plane) {
                int[] counts = new int[padded.size()];
                for (int seat = 0; seat < padded.size(); seat++) {
                    SeatInfo info = padded.get(seat);
                    List<String> weapons = info == null ? null : info.weapons();
                    counts[seat] = weapons == null ? 0 : weapons.size();
                }
                if (CarrierRules.airCarrier(true, counts)) {
                    carrier = heli ? CarrierKind.ROTOR : CarrierKind.PLANE;
                }
            } else if (entry.role() == VehicleRoleCatalog.Role.CARRIER) {
                carrier = CarrierKind.GROUND;
            }
        } catch (Exception ignored) {
            carrier = CarrierKind.NONE;
        }
        VehicleRoleCatalog.Role role = entry.role();
        return new Roles(
                role == VehicleRoleCatalog.Role.IFV,
                role == VehicleRoleCatalog.Role.MISSILE_SYSTEM,
                role == VehicleRoleCatalog.Role.ANTI_AIR,
                role == VehicleRoleCatalog.Role.ARTILLERY || role == VehicleRoleCatalog.Role.MORTAR,
                carrier,
                role == VehicleRoleCatalog.Role.TANK,
                role == VehicleRoleCatalog.Role.TECHNICAL,
                role == VehicleRoleCatalog.Role.MORTAR,
                entry.special(),
                role,
                entry.handler());
    }

    private record TimedRole(VehicleRoleCatalog.Entry entry, long until) {}

    /** Pool edits, a reload or another world show up within this time. */
    private static final long ROLE_TTL_MS = 2000L;
    private static final Map<EntityType<?>, TimedRole> SERVER_ROLES = new ConcurrentHashMap<>();
    private static final Map<EntityType<?>, TimedRole> CLIENT_ROLES = new ConcurrentHashMap<>();

    /** The role only depends on the vehicle type, and the fire gate asks per seat per tick. */
    public static VehicleRoleCatalog.Entry resolve(VehicleEntity v) {
        Map<EntityType<?>, TimedRole> cache = v.level().isClientSide ? CLIENT_ROLES : SERVER_ROLES;
        long now = Util.getMillis();
        TimedRole known = cache.get(v.getType());
        if (known != null && now < known.until()) return known.entry();
        VehicleRoleCatalog.Entry entry = computeRole(v);
        cache.put(v.getType(), new TimedRole(entry, now + ROLE_TTL_MS));
        return entry;
    }

    private static VehicleRoleCatalog.Entry computeRole(VehicleEntity v) {
        String id = idOf(v);
        EngineType engine = null;
        try {
            engine = v.computed().getEngineType();
        } catch (Throwable ignored) {
        }
        List<SeatInfo> seats;
        try {
            seats = seatsOf(v);
        } catch (Exception ignored) {
            seats = List.of();
        }
        VehicleRoleCatalog.Entry entry = resolve(id, engine, seats, v.level(), v instanceof ArtilleryEntity,
                FcpMortarCompat.isMortarHull(v), AshAmmoCompat.isMissileSystemHull(id));
        if (v.level() instanceof ServerLevel server) {
            WorldVehiclePools global = GlobalPools.get().vehicles();
            WorldVehiclePools roles = global.locksRoles(id) ? global : WorldVehiclePools.get(server);
            entry = entryFromMask(roles.applyRoleOverride(id, maskOf(entry)), entry);
        }
        return entry;
    }

    private static VehicleRoleCatalog.Entry resolve(
            String id,
            @Nullable EngineType engine,
            List<SeatInfo> seats,
            @Nullable Level level,
            boolean artilleryEntity,
            boolean vehicleMortar,
            boolean missileSystem) {
        EngineType t = NpcVehicleOverrides.applyEngineHint(id, engine);
        VehicleTags.Drive drive = driveOf(t);
        int cargo = cargoSeats(seats);
        boolean armed = false;
        for (SeatInfo s : seats) {
            List<String> w = s == null ? null : s.weapons();
            if (w != null && !w.isEmpty()) {
                armed = true;
                break;
            }
        }
        VehicleRoleResolver.Facts facts = new VehicleRoleResolver.Facts(
                id, drive, seats.size(), cargo, armed, artilleryEntity, vehicleMortar, missileSystem);
        return VehicleRoleResolver.resolve(facts, cuesOf(level));
    }

    private static VehicleRoleResolver.Cues cuesOf(@Nullable Level level) {
        return new VehicleRoleResolver.Cues(
                cuesFor(level, WorldVehicleClasses.CueKind.TANK, WorldVehicleClasses.builtInCues(WorldVehicleClasses.CueKind.TANK)),
                cuesFor(level, WorldVehicleClasses.CueKind.IFV, IFV_NAME_CLUES),
                cuesFor(level, WorldVehicleClasses.CueKind.CARRIER, WorldVehicleClasses.DEFAULT_CARRIER),
                cuesFor(level, WorldVehicleClasses.CueKind.TECHNICAL, WorldVehicleClasses.builtInCues(WorldVehicleClasses.CueKind.TECHNICAL)),
                cuesFor(level, WorldVehicleClasses.CueKind.ANTI_AIR, ANTI_AIR_NAME_CLUES),
                cuesFor(level, WorldVehicleClasses.CueKind.ARTILLERY, ARTILLERY_NAME_CLUES),
                cuesFor(level, WorldVehicleClasses.CueKind.MORTAR, WorldVehicleClasses.builtInCues(WorldVehicleClasses.CueKind.MORTAR)),
                cuesFor(level, WorldVehicleClasses.CueKind.MISSILE_SYSTEM, MISSILE_SYSTEM_NAME_CLUES));
    }

    @Nullable
    private static VehicleTags.Drive driveOf(@Nullable EngineType e) {
        if (e == null || e == EngineType.EMPTY) return null;
        return switch (e) {
            case WHEEL -> VehicleTags.Drive.WHEEL;
            case TRACK -> VehicleTags.Drive.TRACK;
            case SHIP -> VehicleTags.Drive.SHIP;
            case HELICOPTER -> VehicleTags.Drive.ROTOR;
            case AIRCRAFT -> VehicleTags.Drive.PLANE;
            case FIXED -> VehicleTags.Drive.FIXED;
            default -> VehicleTags.Drive.OTHER;
        };
    }

    private static int cargoSeats(List<SeatInfo> seats) {
        if (seats == null || seats.isEmpty()) return 0;
        Set<Integer> crew = crewSeatsOf(seats);
        int cargo = 0;
        for (int i = 0; i < seats.size(); i++) {
            SeatInfo info = seats.get(i);
            if (crew.contains(i)) continue;
            if (info != null && "Climb".equals(info.pose)) continue;
            cargo++;
        }
        return cargo;
    }

    private static int maskOf(VehicleRoleCatalog.Entry entry) {
        int mask = 0;
        mask |= switch (entry.role()) {
            case TANK -> VehicleTags.Tag.TANK.bit();
            case IFV -> VehicleTags.Tag.IFV.bit();
            case CARRIER -> VehicleTags.Tag.CARRIER.bit();
            case TECHNICAL -> VehicleTags.Tag.TECHNICAL.bit();
            case ANTI_AIR -> VehicleTags.Tag.ANTI_AIR.bit();
            case ARTILLERY -> VehicleTags.Tag.ARTILLERY.bit();
            case MORTAR -> VehicleTags.Tag.MORTAR.bit();
            case MISSILE_SYSTEM -> VehicleTags.Tag.MISSILE_SYSTEM.bit();
        };
        if (entry.special()) mask |= VehicleTags.Tag.SPECIAL.bit();
        return mask;
    }

    private static VehicleRoleCatalog.Entry entryFromMask(int mask, VehicleRoleCatalog.Entry fallback) {
        VehicleRoleCatalog.Role role = fallback.role();
        if (VehicleTags.has(mask, VehicleTags.Tag.MISSILE_SYSTEM)) role = VehicleRoleCatalog.Role.MISSILE_SYSTEM;
        else if (VehicleTags.has(mask, VehicleTags.Tag.MORTAR)) role = VehicleRoleCatalog.Role.MORTAR;
        else if (VehicleTags.has(mask, VehicleTags.Tag.ARTILLERY)) role = VehicleRoleCatalog.Role.ARTILLERY;
        else if (VehicleTags.has(mask, VehicleTags.Tag.ANTI_AIR)) role = VehicleRoleCatalog.Role.ANTI_AIR;
        else if (VehicleTags.has(mask, VehicleTags.Tag.IFV)) role = VehicleRoleCatalog.Role.IFV;
        else if (VehicleTags.has(mask, VehicleTags.Tag.TECHNICAL)) role = VehicleRoleCatalog.Role.TECHNICAL;
        else if (VehicleTags.has(mask, VehicleTags.Tag.CARRIER)) role = VehicleRoleCatalog.Role.CARRIER;
        else if (VehicleTags.has(mask, VehicleTags.Tag.TANK)) role = VehicleRoleCatalog.Role.TANK;
        return new VehicleRoleCatalog.Entry(role, fallback.handler());
    }

    private static boolean carrierIdMatches(String rawId, @Nullable Level level) {
        String id = rawId.toLowerCase(Locale.ROOT);
        for (String deny : CARRIER_DENY) {
            if (id.contains(deny)) return false;
        }
        for (String clue : cuesFor(level, WorldVehicleClasses.CueKind.CARRIER, WorldVehicleClasses.DEFAULT_CARRIER)) {
            if (!clue.isBlank() && id.contains(clue.toLowerCase(Locale.ROOT))) return true;
        }
        return false;
    }

    private static String idOf(VehicleEntity v) {
        try {
            return ForgeRegistries.ENTITY_TYPES.getKey(v.getType()).toString();
        } catch (Exception ignored) {
            return "";
        }
    }

    private static List<? extends String> cuesFor(@Nullable Level level, WorldVehicleClasses.CueKind kind,
                                                  List<String> fallback) {
        if (level == null) return fallback;
        try {
            return WorldVehicleClasses.get(level).effectiveCues(kind);
        } catch (Throwable ignored) {
            return fallback;
        }
    }

    private static boolean idMatchesClues(String rawId, List<? extends String> clues) {
        try {
            String id = rawId.toLowerCase(Locale.ROOT);
            for (String clue : clues) {
                if (clue.isBlank()) continue;
                String c = clue.toLowerCase(Locale.ROOT);
                if (!id.contains(c)) continue;
                if (isIfvClue(c) && isDeniedIfv(id)) continue;
                return true;
            }
        } catch (Exception ignored) {}
        return false;
    }

    private static boolean isIfvClue(String clue) {
        for (String c : IFV_NAME_CLUES) {
            if (c.equalsIgnoreCase(clue)) return true;
        }
        return false;
    }

    private static boolean isDeniedIfv(String id) {
        for (String deny : IFV_DENY) {
            if (!deny.isBlank() && id.contains(deny.toLowerCase(Locale.ROOT))) return true;
        }
        return false;
    }

    private static boolean computeHelicopter(VehicleEntity v) {
        try {
            EngineType t = NpcVehicleOverrides.applyEngineHint(
                    ForgeRegistries.ENTITY_TYPES.getKey(v.getType()).toString(),
                    v.computed().getEngineType());
            return t == EngineType.HELICOPTER;
        } catch (Throwable ignored) {
            return false;
        }
    }

    private static boolean computePlane(VehicleEntity v) {
        try {
            EngineType t = NpcVehicleOverrides.applyEngineHint(
                    ForgeRegistries.ENTITY_TYPES.getKey(v.getType()).toString(),
                    v.computed().getEngineType());
            return t == EngineType.AIRCRAFT;
        } catch (Throwable ignored) {
            return false;
        }
    }

    // computed() (static datapack data), NOT getEngineInfo() — that field is populated lazily on
    // the hull's first travel(), so a crew whose goal evaluates on the spawn tick would read null
    // and, because attach() caches per hull identity, keep that wrong answer for the hull's life.
    /**
     * The same ship test for callers with no crew to attach a {@link HullFacts} to — the radio,
     * which needs to know whether the hull under a speaker is a boat to pick the right voice pool.
     */
    public static boolean isShipHull(VehicleEntity v) {
        return computeShip(v);
    }

    /** The fixed-wing test for callers with no crew to attach a {@link HullFacts} to (the fire-mission
     * crew filter, which asks whether a PMC is flying a plane). */
    public static boolean isPlaneHull(VehicleEntity v) {
        return computePlane(v);
    }

    /** Rotary-wing test for callers with no attached {@link HullFacts} (AA target preference). */
    public static boolean isHelicopterHull(VehicleEntity v) {
        return computeHelicopter(v);
    }

    /** Wheel/track ground hull (not FIXED / ship / air) for callers with no attached facts. */
    public static boolean isGroundMobileHull(VehicleEntity v) {
        return computeGroundMobile(v);
    }

    /**
     * Cached raw {@code EngineType} for callers with no attached {@link HullFacts} and no interest
     * in the derived helicopter/plane/ship/groundMobile booleans above - currently just the
     * ballistic translation redirect, which needs the hull CLASS (WHEEL/TRACK/SHIP/...) to key an
     * optional per-category datapack override, not any one of those booleans.
     *
     * <p>Reads {@code computed()} (static datapack data), same as every other engine-type read in
     * this class - never {@code getEngineInfo()}, which is null until the hull's first
     * {@code travel()}.
     */
    public static EngineType engineType(VehicleEntity v) {
        synchronized (ENGINE_TYPE_CACHE) {
            return ENGINE_TYPE_CACHE.computeIfAbsent(v, HullFacts::computeEngineType);
        }
    }

    private static EngineType computeEngineType(VehicleEntity v) {
        try {
            return v.computed().getEngineType();
        } catch (Throwable ignored) {
            return EngineType.EMPTY;
        }
    }

    private static boolean computeShip(VehicleEntity v) {
        try {
            return v.computed().getEngineType() == EngineType.SHIP;
        } catch (Throwable ignored) {
            return false;
        }
    }

    private static boolean computeGroundMobile(VehicleEntity v) {
        try {
            // Same applyEngineHint path as plane/heli — raw datapack WHEEL on an override-AIRCRAFT
            // hull must not read as towable ground (that was linking planes into SBW tow chains).
            EngineType t = NpcVehicleOverrides.applyEngineHint(
                    ForgeRegistries.ENTITY_TYPES.getKey(v.getType()).toString(),
                    v.computed().getEngineType());
            return t == EngineType.WHEEL || t == EngineType.TRACK;
        } catch (Throwable ignored) {
            return false;
        }
    }

    private static boolean computeWheeled(VehicleEntity v) {
        try {
            return v.computed().getEngineType() == EngineType.WHEEL;
        } catch (Throwable ignored) {
            return false;
        }
    }

    /** Same engine-info read as {@link #computeTracked}; no engine-type read. Absent field: SBW's
     * default. Throws, or not a positive finite number: NaN, and the planner falls back to legacy. */
    private static double computeSteeringSpeed(VehicleEntity v) {
        try {
            var data = v.data().compute();
            if (data == null) return Double.NaN;
            var value = data.getEngineInfo().get("SteeringSpeed");
            if (value == null) return WheelTurnModel.SBW_DEFAULT_STEERING_SPEED;
            double s = value.getAsDouble();
            return s > 0.0 && !Double.isInfinite(s) ? s : Double.NaN;
        } catch (Throwable ignored) {
            return Double.NaN;
        }
    }

    // EngineInfo.Wheel no-arg defaults. The backward default is stored negative; only its size counts.
    private static final double SBW_DEFAULT_FORWARD_RATE = 0.2;
    private static final double SBW_DEFAULT_BACKWARD_RATE = 0.1;

    /** A speed rate off the engine data as a magnitude. Absent: SBW's default. Unreadable or zero: NaN. */
    private static double engineRate(VehicleEntity v, String key, double fallback) {
        try {
            var data = v.data().compute();
            if (data == null) return Double.NaN;
            var value = data.getEngineInfo().get(key);
            if (value == null) return fallback;
            double r = Math.abs(value.getAsDouble());
            return r > 0.0 && !Double.isInfinite(r) ? r : Double.NaN;
        } catch (Throwable ignored) {
            return Double.NaN;
        }
    }

    private static boolean computeTracked(VehicleEntity v) {
        try {
            var data = v.data().compute();
            if (data != null) {
                var trackRotSpeed = data.getEngineInfo().get("TrackRotSpeed");
                return trackRotSpeed != null && trackRotSpeed.getAsInt() > 0;
            }
        } catch (Exception ignored) {}
        return false;
    }
}
