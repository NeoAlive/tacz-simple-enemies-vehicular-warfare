package com.neoalive.tacz_sewv.entity.ai.core;

import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;

import com.atsuishio.superbwarfare.data.gun.Ammo;
import com.atsuishio.superbwarfare.data.gun.AmmoConsumer;
import com.atsuishio.superbwarfare.data.gun.GunData;
import com.atsuishio.superbwarfare.data.gun.GunProp;
import com.atsuishio.superbwarfare.data.gun.ProjectileInfo;
import com.atsuishio.superbwarfare.data.vehicle.subdata.SeatInfo;
import com.atsuishio.superbwarfare.entity.vehicle.base.VehicleEntity;
import com.mojang.logging.LogUtils;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.phys.Vec3;
import net.nekoyuni.SimpleEnemyMod.entity.unit.AbstractUnit;
import net.nekoyuni.SimpleEnemyMod.entity.unit.RUunitEntity;
import net.nekoyuni.SimpleEnemyMod.entity.unit.USunitEntity;
import org.slf4j.Logger;

import com.neoalive.tacz_sewv.crew.CrewRadio;

/**
 * Weapon doctrine for AI crews. Ground crews ({@link DriveVehicleGoal}) classify
 * the target and pick the slot for it — special/cannon against armor, range-split
 * MG/cannon against infantry. Flight crews ({@link DriveHelicopterGoal}) cycle a
 * random valid slot on a timer instead.
 *
 * <p>The doctrine reasons in terms of weapon <em>roles</em> (CANNON / MG / SPECIAL),
 * not physical slot indices. Each physical slot in a seat is classified at
 * selection time from its {@link GunData} — shell type, ammo class, projectile id
 * and weapon key — so a vehicle that lists its weapons in a non-standard order (a
 * modded hull with {@code ["MachineGun","Cannon"]}, say) is still driven correctly.
 * The {@code WEAPON_*} constants below are role ids that double as indices into the
 * role→slot map; they are NOT assumptions about a slot's position. A slot that
 * can't be classified falls back to the CANNON role (a usable direct-fire primary).
 *
 * <p>The switch cooldown stays in each goal (per-crew state). Gun-data reads go through
 * {@link #gunData} — a per-thread, per-vehicle, per-tick snapshot of SBW's
 * {@code getGunDataMap()} — so one selection cycle (and every other seat on the same hull
 * that tick) does not rebuild SBW's gun map on every classifier probe. That map rebuild
 * mutates a static non-thread-safe HashMap inside {@code GunData.from}; we cannot fix that,
 * but we stop amplifying it.
 */
public final class VehicleWeapons {

    private static final Logger LOGGER = LogUtils.getLogger();

    /**
     * One {@code getGunDataMap()} per vehicle per game tick per thread. Client and server
     * each have their own ThreadLocal, so singleplayer's two tickers never share this cache
     * (they still race inside SBW's static map — that is theirs).
     */
    private static final ThreadLocal<GunMapCache> GUN_MAP = ThreadLocal.withInitial(GunMapCache::new);

    private static final class GunMapCache {
        private int vehicleId = Integer.MIN_VALUE;
        private long gameTime = Long.MIN_VALUE;
        private Map<String, GunData> map;

        Map<String, GunData> mapFor(VehicleEntity vehicle) {
            int id = vehicle.getId();
            long time = vehicle.level().getGameTime();
            if (map == null || id != vehicleId || time != gameTime) {
                vehicleId = id;
                gameTime = time;
                map = vehicle.getGunDataMap();
            }
            return map;
        }

        /** After {@code modifyGunData} the synched map moved — next read must rebuild. */
        void invalidate() {
            map = null;
        }
    }

    /** Package/test hook: drop the current thread's gun-map snapshot. */
    public static void invalidateGunMapCache() {
        GUN_MAP.get().invalidate();
    }

    // Role ids. These also index the role→slot map returned by resolveRoleSlots().
    public static final int WEAPON_CANNON = 0;
    public static final int WEAPON_MG = 1;
    public static final int WEAPON_SPECIAL = 2; // TOW / heavy anti-vehicle ordnance
    private static final int WEAPON_COUNT = 3;
    // Also selectWeaponForTarget's "nothing selected" return, so it is part of the
    // public surface, not just an internal classification miss.
    public static final int UNCLASSIFIED = -1;

    // Among roles tied at maxScore, prefer SPECIAL > CANNON > MG (old if-chain order).
    // Do not break ties by ascending role-index — CANNON=0 would steal every dead heat.
    private static final int[] TIE_PRIORITY = { WEAPON_SPECIAL, WEAPON_CANNON, WEAPON_MG };

    private static final double WEIGHT_SPECIAL_HINT = 2.0;
    private static final double WEIGHT_SHELL_TYPE = 1.0;
    private static final double WEIGHT_CANNON_FAMILY = 2.0;
    private static final double WEIGHT_MG_AMMO_CLASS = 1.5;
    private static final double WEIGHT_MG_NAME = 1.0;
    private static final double WEIGHT_MG_DEFAULT_PROJECTILE = 0.5;
    private static final double NEAR_TIE_GAP = 0.5;

    // Word-boundary "mg" — raw contains("mg") false-positives inside unrelated tokens.
    private static final Pattern MG_WORD = Pattern.compile("\\bmg\\b");

    // One classification signal: substring needle, role it votes for, confidence weight.
    private record RoleHint(int role, double weight, String needle) {}

    // SPECIAL covers guided / launched ordnance (anti-armor preference + wider fire
    // assist). Generic terms cover SW + most addon munitions; proper-nouns catch FCP
    // guns whose projectile id carries no generic keyword (malyutka / sidewinder /
    // hellfire). Matched against name | projectile | ammoId unconditionally.
    private static final RoleHint[] SPECIAL_HINTS = {
            hint(WEAPON_SPECIAL, WEIGHT_SPECIAL_HINT, "missile"),
            hint(WEAPON_SPECIAL, WEIGHT_SPECIAL_HINT, "rocket"),
            hint(WEAPON_SPECIAL, WEIGHT_SPECIAL_HINT, "torpedo"),
            hint(WEAPON_SPECIAL, WEIGHT_SPECIAL_HINT, "bomb"),
            hint(WEAPON_SPECIAL, WEIGHT_SPECIAL_HINT, "agm"),
            hint(WEAPON_SPECIAL, WEIGHT_SPECIAL_HINT, "kh_"),
            hint(WEAPON_SPECIAL, WEIGHT_SPECIAL_HINT, "guide"),
            hint(WEAPON_SPECIAL, WEIGHT_SPECIAL_HINT, "mortar"),
            hint(WEAPON_SPECIAL, WEIGHT_SPECIAL_HINT, "seek"),
            hint(WEAPON_SPECIAL, WEIGHT_SPECIAL_HINT, "swarm"),
            hint(WEAPON_SPECIAL, WEIGHT_SPECIAL_HINT, "launcher"),
            hint(WEAPON_SPECIAL, WEIGHT_SPECIAL_HINT, "fim"),
            hint(WEAPON_SPECIAL, WEIGHT_SPECIAL_HINT, "tow"),
            hint(WEAPON_SPECIAL, WEIGHT_SPECIAL_HINT, "malyutka"),
            hint(WEAPON_SPECIAL, WEIGHT_SPECIAL_HINT, "sidewinder"),
            hint(WEAPON_SPECIAL, WEIGHT_SPECIAL_HINT, "hellfire"),
    };

    private static RoleHint hint(int role, double weight, String needle) {
        return new RoleHint(role, weight, needle);
    }

    // FACTION_UNIT = SEM's RU/US faction infantry. (An actual PmcUnitEntity target
    // deliberately falls through to MONSTER — identical doctrine either way.)
    public enum TargetCategory { VEHICLE, MONSTER, FACTION_UNIT }

    // Ammo doctrine thresholds, read against MAX health (the hull/mob's baseline, not its
    // current damage state — doctrine picks a shell for what the thing IS, not how hurt it is).
    private static final float ARMORED_HEALTH = 400.0F; // hull at/above this is a hard target

    // Cannon ammo preference lists, in order, matched as a SUFFIX of the AmmoConsumer's ammo
    // item id (superbwarfare:large_shell_ap / small_shell_he / large_shell_gs — the naming is
    // consistent across every stock hull, and the per-ammo Override blocks are NOT: the
    // grapeshot entry sets no ShellType at all, and the small-shell hulls set none anywhere).
    // Later entries are fallbacks for hulls that carry no such round — the howitzers
    // (mk_42/plz_05/bl_132/mle_1934) stock AP/HE/CM/WP and have no grapeshot to load.
    private static final String[] AMMO_ANTI_ARMOR = {"_ap", "_he"};
    private static final String[] AMMO_ANTI_LIGHT = {"_he", "_ap"};
    private static final String[] AMMO_ANTI_INFANTRY = {"_gs", "_he", "_ap"};

    // One selection candidate: a role to try, and (for a multi-shell weapon) the shell preference
    // to load if it's picked. null preferences means "single-ammo weapon — whatever it has".
    private record WeaponCandidate(int role, @javax.annotation.Nullable String[] ammoPreferences) {}

    // Doctrine as an ordered fallback table, not a single pick: the first candidate whose role
    // exists on the seat AND still has usable ammo wins; a role that has gone dry is skipped in
    // favor of the next one rather than leaving the crew locked onto a dead slot. Preserves today's
    // behaviour whenever the first candidate has ammo (which is the common case).
    private static final List<WeaponCandidate> VS_ARMORED = List.of(
            new WeaponCandidate(WEAPON_CANNON, AMMO_ANTI_ARMOR), new WeaponCandidate(WEAPON_MG, null));
    private static final List<WeaponCandidate> VS_LIGHT_VEHICLE = List.of(
            new WeaponCandidate(WEAPON_CANNON, AMMO_ANTI_LIGHT), new WeaponCandidate(WEAPON_MG, null));
    private static final List<WeaponCandidate> VS_SOFT_MOB = List.of(
            new WeaponCandidate(WEAPON_MG, null), new WeaponCandidate(WEAPON_CANNON, AMMO_ANTI_INFANTRY));
    private static final List<WeaponCandidate> VS_INFANTRY = List.of(
            new WeaponCandidate(WEAPON_CANNON, AMMO_ANTI_INFANTRY), new WeaponCandidate(WEAPON_MG, null));

    private VehicleWeapons() {}

    /**
     * Cached {@code vehicle.getGunData(seat, weapon)} for this thread's current game tick.
     * First touch of a hull in a tick pays one {@code getGunDataMap()}; later probes are map lookups.
     */
    @javax.annotation.Nullable
    public static GunData gunData(VehicleEntity vehicle, int seatIndex, int weaponIndex) {
        if (vehicle == null || seatIndex < 0 || weaponIndex < 0) return null;
        try {
            SeatInfo seat = vehicle.getSeat(seatIndex);
            if (seat == null) return null;
            List<String> names = seat.weapons();
            if (weaponIndex >= names.size()) return null;
            String name = names.get(weaponIndex);
            if (name == null || name.isEmpty()) return null;
            return GUN_MAP.get().mapFor(vehicle).get(name);
        } catch (Exception e) {
            return null;
        }
    }

    /** Selected weapon on {@code seatIndex}, same tick cache as {@link #gunData(VehicleEntity, int, int)}. */
    @javax.annotation.Nullable
    public static GunData gunData(VehicleEntity vehicle, int seatIndex) {
        if (vehicle == null || seatIndex < 0) return null;
        try {
            int weapon = vehicle.getSelectedWeapon(seatIndex);
            return gunData(vehicle, seatIndex, weapon);
        } catch (Exception e) {
            return null;
        }
    }

    /**
     * True when {@code mob} is crewing an SBW vehicle in a role that fires a VEHICLE
     * weapon — the driver (seat 0, who works the hull's main armament) or any gunner
     * whose seat has weapons assigned. A pure passenger seat (no weapons) returns
     * false, so those units are excluded and keep their own behaviour.
     *
     * <p>Used to suppress a crew member's hand-held gun goal: without this a mounted
     * unit with a rifle in hand and a target in range fires the rifle instead of (or
     * alongside) the vehicle's guns.
     */
    public static boolean controlsVehicleWeapon(Mob mob) {
        if (!(mob.getVehicle() instanceof VehicleEntity vehicle)) return false;
        if (vehicle.getFirstPassenger() == mob) return true; // driver — always busy driving
        SeatInfo seat = vehicle.getSeat(mob);
        return seat != null && seat.weapons() != null && !seat.weapons().isEmpty(); // gunner; passenger → false
    }

    public static TargetCategory classifyTarget(LivingEntity target) {
        // A VehicleEntity isn't a LivingEntity, so it can never be the target itself
        // the AI targets the crew riding inside; armor makes the MG useless against them.
        if (target.getVehicle() instanceof VehicleEntity) return TargetCategory.VEHICLE;
        // A Tripod Invasion walker is armour in everything but class: IFV dismount, AT, rings.
        if (com.neoalive.tacz_sewv.compat.TripodCompat.isTripod(target)) return TargetCategory.VEHICLE;
        // Riding an armoured Limitless Vehicles hull reads the same: false when LV is absent.
        if (com.neoalive.tacz_sewv.compat.lv.LvCompat.isArmouredHull(target.getVehicle())) return TargetCategory.VEHICLE;
        if (target instanceof RUunitEntity || target instanceof USunitEntity) return TargetCategory.FACTION_UNIT;
        return TargetCategory.MONSTER; // vanilla hostiles + fallback default
    }

    // Ground-crew weapon choice. The fire command (gunnery/SeatWeaponPicker) decides when it can:
    // the weapon meant for the target class, with the loaded round kept while it suits. The VS_*
    // tables below are its fallback (armoured LV riders, hulls nothing scores) and the whole answer
    // when scoredWeaponSelection is off.
    //
    // Every pick is bounded by the weapons the seat actually has (setWeaponIndex() doesn't
    // bounds-check) and to slots that are real guns (see isRealWeapon).
    //
    // Returns the ROLE the selected slot fills, or UNCLASSIFIED when nothing was selected. Callers
    // cannot re-derive it from getWeaponIndex(), which is a PHYSICAL slot.
    public static final class WeaponSelection {
        public final int role;
        @javax.annotation.Nullable
        public final String switchedAmmoId;

        WeaponSelection(int role, @javax.annotation.Nullable String switchedAmmoId) {
            this.role = role;
            this.switchedAmmoId = switchedAmmoId;
        }
    }

    public static int selectWeaponForTarget(VehicleEntity vehicle, int seatIndex, LivingEntity target) {
        return selectWeaponForTarget(vehicle, seatIndex, target, null).role;
    }

    public static WeaponSelection selectWeaponForTarget(VehicleEntity vehicle, int seatIndex,
            LivingEntity target, @javax.annotation.Nullable AbstractUnit shooter) {
        if (seatIndex < 0) return new WeaponSelection(UNCLASSIFIED, null);
        // HIMARS: ammo types are guidance modes; ManArtilleryGoal keeps it in coordinate mode.
        if (com.neoalive.tacz_sewv.compat.fcp.FcpCompat.isHimars(vehicle)) return new WeaponSelection(UNCLASSIFIED, null);
        SeatInfo seat = vehicle.getSeat(seatIndex);
        int weaponCount = seat == null ? 0 : seat.weapons().size();
        if (weaponCount == 0) return new WeaponSelection(UNCLASSIFIED, null);

        int[] slot = resolveRoleSlots(vehicle, seatIndex, weaponCount);
        int special = slot[WEAPON_SPECIAL];

        // Last resort when a role lookup misses. NOT slot 0: on a hull whose first
        // slot is a placeholder, index 0 is the one pick guaranteed to break the
        // turret. Falls back to the first real weapon, or -1 when the seat has none.
        int fallback = firstRealWeapon(vehicle, seatIndex, weaponCount);

        int chosen;
        String[] ammo = null; // null = this pick doesn't load a shell (special/MG)
        int ammoIndex = -1; // fire command: the consumer to switch to, -1 = leave it
        com.neoalive.tacz_sewv.entity.ai.core.gunnery.FireCommand.Pick pick = null;
        int mg = slot[WEAPON_MG];
        boolean mgOnly = mg >= 0 && vehicle instanceof com.neoalive.tacz_sewv.bridge.IAiFireTracker tracker
                && (tracker.tacz_sewv$targetNearFriend(target) || besideUs(vehicle, seatIndex, mg, target))
                && hasUsableAmmo(vehicle, seatIndex, mg, null);
        if (!mgOnly && com.neoalive.tacz_sewv.config.SewvConfig.SCORED_WEAPON_SELECTION.get()) {
            pick = com.neoalive.tacz_sewv.entity.ai.core.gunnery.SeatWeaponPicker
                    .decide(vehicle, seatIndex, target, shooter).pick();
        }
        if (mgOnly) {
            chosen = mg;
        } else if (pick != null) {
            chosen = pick.option().round().slot();
            if (pick.ammoChange()) ammoIndex = pick.option().round().consumerIndex();
        } else if (special >= 0 && specialReady(vehicle, seatIndex, special)
                && specialLinedUp(vehicle, shooter, target)) {
            // SPECIAL only when a shot would leave the rail now. A lofted ATGM stays
            // canShoot-true forever while silent, and used to monopolise the seat.
            chosen = special;
        } else {
            List<WeaponCandidate> candidates = target.getVehicle() instanceof VehicleEntity hull
                    ? (hull.getMaxHealth() >= ARMORED_HEALTH ? VS_ARMORED : VS_LIGHT_VEHICLE)
                    : com.neoalive.tacz_sewv.compat.TripodCompat.isTripod(target) ? VS_ARMORED
                    : com.neoalive.tacz_sewv.compat.lv.LvCompat.isArmouredHull(target.getVehicle()) ? VS_ARMORED
                    : (MobToughness.isSoft(target) ? VS_SOFT_MOB : VS_INFANTRY);

            chosen = -1;
            String[] chosenAmmo = null;
            for (WeaponCandidate c : candidates) {
                int slotIdx = slot[c.role()];
                if (slotIdx < 0) continue;
                if (hasUsableAmmo(vehicle, seatIndex, slotIdx, c.ammoPreferences())) {
                    chosen = slotIdx;
                    chosenAmmo = c.ammoPreferences();
                    break;
                }
            }
            if (chosen < 0) {
                // Every candidate on the table is dry: commit to doctrine's first choice anyway.
                WeaponCandidate first = candidates.get(0);
                chosen = slot[first.role()] >= 0 ? slot[first.role()] : fallback;
                chosenAmmo = first.ammoPreferences();
            }
            ammo = chosenAmmo;
        }

        // Nothing on this seat is usable (every slot is a placeholder) — leave the
        // index alone rather than parking the crew on a turret-breaking slot.
        if (chosen < 0) return new WeaponSelection(UNCLASSIFIED, null);
        int previous = vehicle.getWeaponIndex(seatIndex);
        if (previous != chosen) vehicle.setWeaponIndex(seatIndex, chosen);
        String switchedAmmo = null;
        if (ammoIndex >= 0) switchedAmmo = switchAmmo(vehicle, seatIndex, chosen, ammoIndex);
        else if (ammo != null) switchedAmmo = selectCannonAmmo(vehicle, seatIndex, chosen, ammo);
        int role = roleOf(slot, chosen);
        if (role == UNCLASSIFIED) role = classifySlot(vehicle, seatIndex, chosen);
        if (shooter != null) {
            if (switchedAmmo != null) CrewRadio.onAmmoSwitch(vehicle, switchedAmmo);
            else if (previous != chosen && role == WEAPON_SPECIAL) CrewRadio.onMissileSelected(vehicle);
        }
        return new WeaponSelection(role, switchedAmmo);
    }

    /** On foot right against our own hull, where the machine gun still bears: no shell this close. */
    private static boolean besideUs(VehicleEntity vehicle, int seat, int mg, LivingEntity target) {
        return target.getVehicle() == null
                && com.neoalive.tacz_sewv.entity.ai.core.gunnery.GunReach.near(vehicle, target)
                && com.neoalive.tacz_sewv.entity.ai.core.gunnery.GunReach.reaches(vehicle, seat, mg, target);
    }

    /** The physical slot filling {@code role} (WEAPON_CANNON / _MG / _SPECIAL) on this seat, or -1. */
    public static int slotForRole(VehicleEntity vehicle, int seatIndex, int role) {
        if (seatIndex < 0 || role < 0 || role >= WEAPON_COUNT) return -1;
        SeatInfo seat = vehicle.getSeat(seatIndex);
        int weaponCount = seat == null ? 0 : seat.weapons().size();
        if (weaponCount <= 0) return -1;
        return resolveRoleSlots(vehicle, seatIndex, weaponCount)[role];
    }

    // Which role does this physical slot fill? UNCLASSIFIED if it fills none.
    private static int roleOf(int[] roleToSlot, int slotIndex) {
        for (int r = 0; r < WEAPON_COUNT; r++) {
            if (roleToSlot[r] == slotIndex) return r;
        }
        return UNCLASSIFIED;
    }

    /**
     * Maps the seat's current physical weapon index back to a role. Used by fire voicelines.
     */
    public static int roleOfCurrentWeapon(VehicleEntity vehicle, int seatIndex) {
        if (seatIndex < 0) return UNCLASSIFIED;
        SeatInfo seat = vehicle.getSeat(seatIndex);
        int weaponCount = seat == null ? 0 : seat.weapons().size();
        if (weaponCount <= 0) return UNCLASSIFIED;
        int physical = vehicle.getWeaponIndex(seatIndex);
        return roleOf(resolveRoleSlots(vehicle, seatIndex, weaponCount), physical);
    }

    // Classify each physical slot in the seat and return a role→slot map (values are
    // physical weapon indices, or -1 if the seat has no weapon for that role). The
    // first physical slot matching a role wins. A slot that can't be classified is
    // held aside and, if no true cannon exists, promoted to the CANNON role so the
    // crew still has a usable direct-fire primary on exotic/modded hulls.
    //
    // Placeholder slots are skipped outright (isRealWeapon), BEFORE classification:
    // GunProp.PROJECTILE defaults to "superbwarfare:projectile", so a bodyless
    // placeholder like "Empty" reads as the plain bullet and classifies as a genuine
    // MG — it would be picked against infantry in close, not merely inherited via the
    // unclassified→CANNON promotion. Neither route can reach a placeholder now.
    private static int[] resolveRoleSlots(VehicleEntity vehicle, int seatIndex, int weaponCount) {
        int[] roleToSlot = new int[WEAPON_COUNT];
        for (int r = 0; r < WEAPON_COUNT; r++) roleToSlot[r] = -1;
        int unclassified = -1;
        for (int w = 0; w < weaponCount; w++) {
            if (!isRealWeapon(vehicle, seatIndex, w)) continue;
            int role = classifySlot(vehicle, seatIndex, w);
            if (role != UNCLASSIFIED) {
                if (roleToSlot[role] < 0) roleToSlot[role] = w;
            } else if (unclassified < 0) {
                unclassified = w;
            }
        }
        if (roleToSlot[WEAPON_CANNON] < 0 && unclassified >= 0) {
            roleToSlot[WEAPON_CANNON] = unclassified;
        }
        return roleToSlot;
    }

    /**
     * True when a physical slot is a weapon the crew can actually aim and fire —
     * i.e. it has a configured muzzle velocity.
     *
     * <p>This is a turret-safety gate, not a doctrine preference. SBW aims an
     * AI-crewed turret with {@code RangeTool.calculateFiringSolution}, whose flight
     * time starts at {@code |d0| / muzzleVelocity}; a muzzle velocity of 0 sends that
     * to Infinity and the solver returns NaN. {@code Mth.clamp} does not sanitise NaN
     * and SBW's {@code turretYRot} is a plain field that accumulates off its own
     * previous value, so ONE NaN freezes the turret permanently while the gun keeps
     * firing — and spams vanilla's "Invalid entity rotation: NaN, discarding" as the
     * NaN barrel vector is pushed onto the crew every tick. Players never hit this:
     * their aim path is pure geometry and never runs the solver.
     *
     * <p>{@code GunProp.VELOCITY} DEFAULTS TO 0, so the placeholder weapons addon
     * packs ship ({@code "Empty"}, {@code "Nothing"} — bodies like
     * {@code {"RPM":0,"Magazine":0,"Damage":0}}) resolve to 0. A player would never
     * dwell on an empty slot; the AI happily would.
     *
     * <p>Reads the CONFIGURED velocity rather than {@code getProjectileVelocity()} on
     * purpose: that accessor returns {@code deltaMovement.length() * VELOCITY} for
     * {@code AddShooterDeltaMovement} weapons, which is 0 whenever the hull is parked.
     * Gating on it would make a stationary gunship disarm itself. The dynamic zero is
     * MixinVehicleTurretNaN's job; this only removes slots that are never firable.
     *
     * <p>Defensive like the rest of this class: unreadable gun data must never crash
     * the AI tick. On error assume the slot IS real — the mixin still backstops the
     * NaN, and silently disarming a working weapon is the worse failure.
     */
    /** Package-visible for {@link HeliArmament} (same placeholder / zero-velocity gate). */
    public static boolean isRealWeapon(VehicleEntity vehicle, int seatIndex, int weaponIndex) {
        try {
            GunData gun = gunData(vehicle, seatIndex, weaponIndex);
            if (gun == null) return false; // no data at all — nothing to aim or fire
            Double velocity = gun.get(GunProp.VELOCITY);
            return velocity != null && velocity != 0.0;
        } catch (Exception e) {
            return true;
        }
    }

    // First slot in the seat that is a real weapon, or -1 when every slot is a
    // placeholder (fcp:bigbird, whose only weapon on seats 0/1 is "Empty").
    private static int firstRealWeapon(VehicleEntity vehicle, int seatIndex, int weaponCount) {
        for (int w = 0; w < weaponCount; w++) {
            if (isRealWeapon(vehicle, seatIndex, w)) return w;
        }
        return -1;
    }

    // Classify one physical weapon slot into a role from GunData. Scoring (not
    // early-return if-order) so addon hulls with competing name/projectile/ammo
    // signals resolve by weight. Defensive: unreadable gun data must never crash
    // the AI tick.
    private static int classifySlot(VehicleEntity vehicle, int seatIndex, int weaponIndex) {
        try {
            GunData gun = gunData(vehicle, seatIndex, weaponIndex);
            String name = lower(vehicle.getGunName(seatIndex, weaponIndex));
            String shell = "";
            String projectile = "";
            String ammoId = "";
            Ammo ammoClass = null;
            if (gun != null) {
                shell = lower(gun.get(GunProp.SHELL_TYPE));
                ProjectileInfo pi = gun.get(GunProp.PROJECTILE);
                if (pi != null) projectile = lower(pi.getId());
                List<AmmoConsumer> consumers = gun.get(GunProp.AMMO_CONSUMER);
                if (consumers != null) {
                    for (AmmoConsumer c : consumers) {
                        if (c == null) continue;
                        if (ammoId.isEmpty()) {
                            String id = lower(c.getAmmo());
                            if (!id.isEmpty()) ammoId = id;
                        }
                        if (ammoClass == null && c.getPlayerAmmoType() != null) {
                            ammoClass = c.getPlayerAmmoType();
                        }
                        if (!ammoId.isEmpty() && ammoClass != null) break;
                    }
                }
            }
            int role = classifyFromSignals(name, shell, projectile, ammoId, ammoClass);
            maybeLogNearTie(vehicle, seatIndex, weaponIndex, name, shell, projectile, ammoId, ammoClass, role);
            return role;
        } catch (Exception e) {
            return UNCLASSIFIED;
        }
    }

    /**
     * Package-visible pure classifier for self-checks (no GunData / world).
     * Inputs must already be lowercased (or null — treated as empty).
     */
    public static int classifyFromSignals(String name, String shell, String projectile,
                                   String ammoId, Ammo ammoClass) {
        return pickWinner(scoreRoles(
                emptyToBlank(name), emptyToBlank(shell), emptyToBlank(projectile),
                emptyToBlank(ammoId), ammoClass));
    }

    /** Exposed for the self-check dead-heat case (construct equal SPECIAL/CANNON scores). */
    public static int pickWinnerFromScores(double cannon, double mg, double special) {
        double[] scores = new double[WEAPON_COUNT];
        scores[WEAPON_CANNON] = cannon;
        scores[WEAPON_MG] = mg;
        scores[WEAPON_SPECIAL] = special;
        return pickWinner(scores);
    }

    private static String emptyToBlank(String s) {
        return s == null ? "" : s;
    }

    private static double[] scoreRoles(String name, String shell, String projectile,
                                      String ammoId, Ammo ammoClass) {
        double[] scores = new double[WEAPON_COUNT];
        boolean specialName = false, specialProj = false, specialAmmo = false;

        for (RoleHint h : SPECIAL_HINTS) {
            boolean hit = false;
            if (contains(name, h.needle())) { specialName = true; hit = true; }
            if (contains(projectile, h.needle())) { specialProj = true; hit = true; }
            if (contains(ammoId, h.needle())) { specialAmmo = true; hit = true; }
            if (hit) scores[h.role()] += h.weight();
        }

        // CANNON shell|cannon family: +2 once, only on haystacks that did not match SPECIAL.
        if ((!specialName && cannonFamilyHit(name))
                || (!specialProj && cannonFamilyHit(projectile))
                || (!specialAmmo && cannonFamilyHit(ammoId))) {
            scores[WEAPON_CANNON] += WEIGHT_CANNON_FAMILY;
        }

        // ShellType always applied when present (HE tag, weaker than a SPECIAL word).
        if (!shell.isEmpty() && !shell.equals("default")) {
            scores[WEAPON_CANNON] += WEIGHT_SHELL_TYPE;
        }

        if (ammoClass == Ammo.RIFLE || ammoClass == Ammo.HANDGUN || ammoClass == Ammo.SHOTGUN
                || ammoClass == Ammo.SNIPER || ammoClass == Ammo.HEAVY) {
            scores[WEAPON_MG] += WEIGHT_MG_AMMO_CLASS;
        }
        if (contains(name, "machinegun") || contains(projectile, "machinegun")
                || contains(ammoId, "machinegun")
                || mgWord(name) || mgWord(projectile) || mgWord(ammoId)) {
            scores[WEAPON_MG] += WEIGHT_MG_NAME;
        }
        if (projectile.equals("superbwarfare:projectile")) {
            scores[WEAPON_MG] += WEIGHT_MG_DEFAULT_PROJECTILE;
        }
        return scores;
    }

    private static int pickWinner(double[] scores) {
        double maxScore = 0.0;
        for (double s : scores) {
            if (s > maxScore) maxScore = s;
        }
        if (maxScore <= 0.0) return UNCLASSIFIED;
        for (int role : TIE_PRIORITY) {
            if (scores[role] == maxScore) return role;
        }
        return UNCLASSIFIED;
    }

    private static void maybeLogNearTie(VehicleEntity vehicle, int seatIndex, int weaponIndex,
                                        String name, String shell, String projectile,
                                        String ammoId, Ammo ammoClass, int winner) {
        if (winner == UNCLASSIFIED || !LOGGER.isDebugEnabled()) return;
        double[] scores = scoreRoles(name, shell, projectile, ammoId, ammoClass);
        double second = 0.0;
        for (int r = 0; r < WEAPON_COUNT; r++) {
            if (r == winner) continue;
            if (scores[r] > second) second = scores[r];
        }
        if (scores[winner] - second >= NEAR_TIE_GAP) return;
        LOGGER.debug("[sewv-weapons] near-tie vehicle={} seat={} weapon={} gun={} scores=[c={}, mg={}, sp={}] picked={}",
                vehicle.getType(), seatIndex, weaponIndex, name,
                scores[WEAPON_CANNON], scores[WEAPON_MG], scores[WEAPON_SPECIAL],
                roleName(winner));
    }

    private static String roleName(int role) {
        return switch (role) {
            case WEAPON_CANNON -> "CANNON";
            case WEAPON_MG -> "MG";
            case WEAPON_SPECIAL -> "SPECIAL";
            default -> "UNCLASSIFIED";
        };
    }

    private static boolean cannonFamilyHit(String haystack) {
        return contains(haystack, "shell") || contains(haystack, "cannon");
    }

    private static boolean contains(String haystack, String needle) {
        return !haystack.isEmpty() && haystack.contains(needle);
    }

    private static boolean mgWord(String haystack) {
        return !haystack.isEmpty() && MG_WORD.matcher(haystack).find();
    }

    /**
     * True when the seat's currently selected weapon has no usable rounds (magazine + supplier
     * reserves). Mid-reload does not count as dry. Weaponless seats answer false.
     */
    public static boolean isSelectedWeaponDry(VehicleEntity vehicle, int seatIndex) {
        try {
            GunData gun = gunData(vehicle, seatIndex);
            if (gun == null) return false;
            if (gun.reloading()) return false;
            Entity supplier = vehicle.getAmmoSupplier();
            if (supplier == null) supplier = vehicle;
            return gun.currentAvailableAmmo(supplier) <= 0;
        } catch (Exception e) {
            return false;
        }
    }

    /**
     * True when {@code weaponIndex} has at least one round it could fire right now — read-only,
     * never switches the chambered shell. {@code preferences} null means a single-ammo-type
     * weapon (an MG): usable if any of its consumers (normally exactly one) is non-empty.
     * Otherwise usable if any consumer matching a preference is non-empty, mirroring the same
     * suffix match {@link #selectCannonAmmo} commits with.
     *
     * <p>Drives the cross-role fallback in {@link #selectWeaponForTarget}: doctrine's first
     * choice is skipped in favor of the next candidate on the table when this reads false,
     * rather than the crew staying parked on a dry slot.
     */
    public static boolean hasUsableAmmo(VehicleEntity vehicle, int seatIndex, int weaponIndex,
                                         @javax.annotation.Nullable String[] preferences) {
        try {
            GunData gun = gunData(vehicle, seatIndex, weaponIndex);
            if (gun == null) return true; // unreadable — don't let doctrine steer away on bad data
            List<AmmoConsumer> consumers = gun.get(GunProp.AMMO_CONSUMER);
            if (consumers == null || consumers.isEmpty()) return true; // no ammo concept at all

            Entity supplier = vehicle.getAmmoSupplier();
            Entity source = supplier != null ? supplier : vehicle;
            if (preferences == null) {
                // A consumer counts items only: a chambered gun or a creative box reads as zero there.
                if (gun.hasEnoughAmmoToShoot(source) || gun.countBackupAmmo(source) > 0) return true;
                for (AmmoConsumer c : consumers) {
                    if (c != null && c.count(gun, source) > 0) return true;
                }
                return false;
            }
            for (String want : preferences) {
                for (AmmoConsumer c : consumers) {
                    if (c != null && lower(c.getAmmo()).endsWith(want) && c.count(gun, source) > 0) return true;
                }
            }
            return false;
        } catch (Exception e) {
            return true; // defensive: unreadable data must never block a shot the AI would otherwise take
        }
    }

    /**
     * Turn one weapon's ammo revolver to the first preference in {@code preferences} the
     * hull actually carries. AP/HE/GS on a cannon are not separate weapon slots — they are
     * {@code AmmoType} entries on the SAME slot, each overriding the gun's props — so this
     * goes through SBW's own switch, {@code GunData.changeAmmoConsumer}, driven exactly as
     * the player's {@code EditMessage(type = 5)} drives it: inside {@code modifyGunData}
     * (which copies, mutates and saves) with the hull's {@code ammoSupplier}.
     *
     * <p>Only ever called behind the caller's weapon-switch cooldown. {@code
     * changeAmmoConsumer} calls {@code resetStatus()}, wiping the reload timers — switching
     * every tick would mean a gun that never finishes loading. It no-ops when the index is
     * already selected, so a crew that keeps engaging the same kind of target never pays.
     *
     * <p>A preference the hull has run out of is skipped rather than selected: an empty
     * chamber the AI can't refill is worse than the wrong shell.
     */
    @javax.annotation.Nullable
    private static String selectCannonAmmo(VehicleEntity vehicle, int seatIndex, int weaponIndex,
                                         String[] preferences) {
        try {
            GunData gun = gunData(vehicle, seatIndex, weaponIndex);
            if (gun == null) return null;
            List<AmmoConsumer> consumers = gun.get(GunProp.AMMO_CONSUMER);
            if (consumers == null || consumers.size() < 2) return null;

            Entity supplier = vehicle.getAmmoSupplier();
            Entity source = supplier != null ? supplier : vehicle;
            for (String want : preferences) {
                for (int i = 0; i < consumers.size(); i++) {
                    AmmoConsumer c = consumers.get(i);
                    if (c == null || !lower(c.getAmmo()).endsWith(want)) continue;
                    if (i == gun.selectedAmmoType.get()) return null;
                    if (c.count(gun, source) <= 0) break;
                    int index = i;
                    vehicle.modifyGunData(seatIndex, weaponIndex,
                            d -> d.changeAmmoConsumer(index, source));
                    GUN_MAP.get().invalidate();
                    return c.getAmmo().toString();
                }
            }
        } catch (Exception e) {
            // Unreadable/exotic gun data — fire whatever is chambered rather than crash the tick.
        }
        return null;
    }

    /** Turn {@code weaponIndex} to consumer {@code index}. Costs the reload. Returns the new ammo id. */
    @javax.annotation.Nullable
    private static String switchAmmo(VehicleEntity vehicle, int seatIndex, int weaponIndex, int index) {
        try {
            GunData gun = gunData(vehicle, seatIndex, weaponIndex);
            if (gun == null || gun.selectedAmmoType.get() == index) return null;
            List<AmmoConsumer> consumers = gun.get(GunProp.AMMO_CONSUMER);
            if (consumers == null || index >= consumers.size() || consumers.get(index) == null) return null;
            Entity supplier = vehicle.getAmmoSupplier();
            Entity source = supplier != null ? supplier : vehicle;
            vehicle.modifyGunData(seatIndex, weaponIndex, d -> d.changeAmmoConsumer(index, source));
            GUN_MAP.get().invalidate();
            return consumers.get(index).getAmmo();
        } catch (Exception e) {
            return null;
        }
    }

    /**
     * Chamber consumer {@code index} on this slot when it is not already selected, then start the
     * reload the switch wiped. A no-op when that feed is already in the gun, so a crew that keeps
     * the same store never pays the reload again.
     */
    public static boolean ensureConsumer(VehicleEntity vehicle, int seatIndex, int weaponIndex, int index) {
        if (index < 0) return false;
        try {
            GunData gun = gunData(vehicle, seatIndex, weaponIndex);
            if (gun == null || gun.selectedAmmoType.get() == index) return false;
        } catch (Exception e) {
            return false;
        }
        if (switchAmmo(vehicle, seatIndex, weaponIndex, index) == null) return false;
        kickReload(vehicle, seatIndex, weaponIndex);
        return true;
    }

    /** Start a reload when the chamber is empty and the bay still holds rounds. */
    private static void kickReload(VehicleEntity vehicle, int seatIndex, int weaponIndex) {
        try {
            GunData gun = gunData(vehicle, seatIndex, weaponIndex);
            if (gun == null || gun.reloading()) return;
            Entity supplier = vehicle.getAmmoSupplier();
            Entity source = supplier != null ? supplier : vehicle;
            if (!gun.shouldStartReloading(source)) return;
            vehicle.modifyGunData(seatIndex, weaponIndex, GunData::startReload);
            GUN_MAP.get().invalidate();
        } catch (Exception ignored) {
            // The vehicle's own gun tick reloads a selected feed. A failed kick just waits for it.
        }
    }

    /**
     * Index the doctrine's idle round on this seat's cannon while it has no target. The slot is
     * left alone. Returns whether the ammo changed.
     */
    public static boolean indexIdleRound(VehicleEntity vehicle, int seatIndex, AbstractUnit unit) {
        if (seatIndex < 0 || !com.neoalive.tacz_sewv.config.SewvConfig.SCORED_WEAPON_SELECTION.get()) return false;
        // HIMARS: its ammo types are guidance modes, and only the coordinate one works for a mob.
        if (com.neoalive.tacz_sewv.compat.fcp.FcpCompat.isHimars(vehicle)) return false;
        try {
            com.neoalive.tacz_sewv.entity.ai.core.gunnery.Round r =
                    com.neoalive.tacz_sewv.entity.ai.core.gunnery.SeatWeaponPicker.idleRound(vehicle, seatIndex, unit);
            return r != null && switchAmmo(vehicle, seatIndex, r.slot(), r.consumerIndex()) != null;
        } catch (Exception e) {
            return false;
        }
    }

    /** Role of one physical slot, classified the same way the role map is built. */
    public static int slotRole(VehicleEntity vehicle, int seatIndex, int weaponIndex) {
        return classifySlot(vehicle, seatIndex, weaponIndex);
    }

    // True while the given slot could fire right now: loaded, not reloading/charging,
    // not overheated (GunData.canShoot mirrors exactly what SBW's own fire path
    // checks). The ammo probe uses the vehicle's ammo supplier like SBW does, falling
    // back to the hull itself.
    public static boolean specialReady(VehicleEntity vehicle, int seatIndex, int weaponIndex) {
        try {
            GunData special = gunData(vehicle, seatIndex, weaponIndex);
            if (special == null) return false;
            Entity supplier = vehicle.getAmmoSupplier();
            return special.canShoot(supplier != null ? supplier : vehicle);
        } catch (Exception e) {
            return false;
        }
    }

    /**
     * Barrel already on the straight LOS within a tight gate. Without this, a lofted
     * ATGM solution keeps {@link #specialReady} true forever while nothing leaves the
     * rail, and the seat never falls back to cannon.
     */
    public static boolean specialLinedUp(VehicleEntity vehicle,
                                          @javax.annotation.Nullable AbstractUnit shooter,
                                          LivingEntity target) {
        if (shooter == null) return false;
        try {
            Vec3 shootDir = vehicle.getShootDirectionForHud(shooter, 1.0F);
            Vec3 toTarget = target.getBoundingBox().getCenter()
                    .subtract(vehicle.getShootPos(shooter, 1.0F));
            if (shootDir.lengthSqr() < 1.0E-6 || toTarget.lengthSqr() < 1.0E-6) return false;
            double cos = shootDir.normalize().dot(toTarget.normalize());
            double angleDeg = Math.toDegrees(Math.acos(Mth.clamp(cos, -1.0, 1.0)));
            return angleDeg <= 8.0;
        } catch (Exception e) {
            return false;
        }
    }

    private static String lower(String s) {
        return s == null ? "" : s.toLowerCase(Locale.ROOT);
    }

    /**
     * AI fire assist: fire the seat's selected weapon at {@code target} through the
     * same public path SBW's own AI trigger uses, but within {@code coneDeg} of the
     * straight muzzle-target line instead of SBW's hard-coded 4°. That 4° gate is
     * measured against the barrel's actual direction, and the turret auto-aim
     * points at the BALLISTIC solution — a velocity-3 missile lofts ~6°+ above the
     * line at standoff range, so it can never pass natively; a helicopter's
     * hull-fixed weapons rarely hold a 4° line either. Fires on the same
     * {@code tickCount % ceil(1200/rpm)} instants as SBW's loop, so a same-instant
     * duplicate from the native path is absorbed by the per-vehicle AI fire
     * cooldown in MixinVehicleFireCooldown; canShoot() carries every hold-fire
     * gate (ammo/reload plus this mod's CEASE_FIRE, cooldown, LOS and smoke).
     *
     * @return true if a shot was fired
     */
    public static boolean tryAiFireAssist(VehicleEntity vehicle, AbstractUnit unit,
                                          LivingEntity target, double coneDeg) {
        return tryAiFireAssistResult(vehicle, unit, target, coneDeg) == FireGate.FIRED;
    }

    /**
     * A tripod whose shield is up is damaged wherever the shell is struck, so a gun pinned at its
     * elevation (or depression) stop still has a shot: fire when the barrel's own line meets the
     * shield ({@link com.neoalive.tacz_sewv.compat.TripodCompat#shieldInLine}). SBW's native 4° gate
     * measures to the body and never opens there, which is what left a close MBT silent. Same RPM
     * instants and {@code canShoot} verdict as the fire assist; with the shield down this never fires.
     *
     * @return true if a shot was fired
     */
    public static boolean tryTripodShieldShot(VehicleEntity vehicle, AbstractUnit unit, LivingEntity target) {
        if (!com.neoalive.tacz_sewv.compat.TripodCompat.isTripod(target)) return false;
        try {
            int rpm = Math.max(1, vehicle.vehicleWeaponRpm(unit));
            if (vehicle.tickCount % Math.max(1, (int) Math.ceil(1200.0F / rpm)) != 0) return false;
            // ponytail: a straight line, no drop; a shell lobbed past ~150 blocks may land short of the shell.
            if (!com.neoalive.tacz_sewv.compat.TripodCompat.shieldInLine(target,
                    vehicle.getShootPos(unit, 1.0F), vehicle.getShootDirectionForHud(unit, 1.0F))) {
                return false;
            }
            if (!vehicle.canShoot(unit)) return false;
            vehicle.vehicleShoot(unit, target.getUUID(), null);
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    /** Why {@link #tryAiFireAssist} did or did not shoot — for heli combat debug. */
    public enum FireGate {
        FIRED, RPM_WAIT, CANNOT_SHOOT, BAD_VECTOR, CONE, ERROR
    }

    /**
     * Same as {@link #tryAiFireAssist} but returns the gate that blocked the shot.
     * {@link FireGate#CANNOT_SHOOT} covers MixinVehicleFireCooldown (CEASE_FIRE,
     * AI cooldown, LOS/smoke) and SBW ammo/reload — dig with canShoot alone if needed.
     */
    /**
     * Minimum assist cone for SEM crews. Splash from a loose shot beats never firing;
     * floors even when an old {@code aiFireAssistConeDeg} toml still says 12°.
     */
    public static final double NPC_ASSIST_CONE_FLOOR_DEG = 35.0;

    /** Effective cone for an NPC-crewed seat: max(requested, {@link #NPC_ASSIST_CONE_FLOOR_DEG}). */
    /**
     * The angle the fire assist judges a shot on: the hull's HUD shoot direction against the line
     * from the muzzle to the target's bounding-box centre, degrees; NaN when either is degenerate.
     */
    public static double boresightAngleDeg(VehicleEntity vehicle, AbstractUnit unit, LivingEntity target) {
        return boresightAngleDeg(vehicle, unit, target, null);
    }

    /** As above, against {@code aimPoint} when given (the point the gate was judged on). */
    public static double boresightAngleDeg(VehicleEntity vehicle, AbstractUnit unit, LivingEntity target,
                                           @javax.annotation.Nullable Vec3 aimPoint) {
        Vec3 shootDir = vehicle.getShootDirectionForHud(unit, 1.0F);
        Vec3 aim = aimPoint != null ? aimPoint : target.getBoundingBox().getCenter();
        Vec3 toTarget = aim.subtract(vehicle.getShootPos(unit, 1.0F));
        if (shootDir.lengthSqr() < 1.0E-6 || toTarget.lengthSqr() < 1.0E-6) return Double.NaN;
        return Math.toDegrees(Math.acos(Mth.clamp(shootDir.normalize().dot(toTarget.normalize()), -1.0, 1.0)));
    }

    public static double npcAssistConeDeg(double requestedDeg) {
        return Math.max(requestedDeg, NPC_ASSIST_CONE_FLOOR_DEG);
    }

    public static FireGate tryAiFireAssistResult(VehicleEntity vehicle, AbstractUnit unit,
                                                 LivingEntity target, double coneDeg) {
        return tryAiFireAssistResult(vehicle, unit, target, null, coneDeg, true);
    }

    /**
     * Fire assist with an explicit aim point and control over the NPC cone floor.
     *
     * <p><b>aimPoint</b> is where the shot has to be pointed, which is not always where the target
     * is: a lead solution puts it ahead of a mover, and gating the shot against the target's
     * current centre would then refuse exactly the shots that were correctly aimed. Null keeps the
     * original behaviour of measuring to the target's bounding-box centre.
     *
     * <p><b>npcConeFloor</b> exists to be turned OFF by fixed-wing crews. The floor buys a ground
     * turret loose shots it would otherwise never take, and splash makes that a fair trade at tank
     * ranges. It is not a fair trade for an aircraft: the miss distance of a shot fired {@code a}
     * degrees off at range {@code R} is about {@code R tan(a)}, and an aircraft engages at hundreds
     * of blocks, so a 35 degree floor guarantees misses measured in tens of blocks no matter how
     * well the autopilot flies. Aircraft pass false and gate themselves tightly instead.
     */
    public static FireGate tryAiFireAssistResult(VehicleEntity vehicle, AbstractUnit unit,
                                                 LivingEntity target,
                                                 @javax.annotation.Nullable Vec3 aimPoint,
                                                 double coneDeg, boolean npcConeFloor) {
        return tryAiFireAssistResult(vehicle, unit, target, aimPoint, coneDeg, npcConeFloor, null);
    }

    /**
     * As above, with the barrel direction supplied by the caller.
     *
     * <p><b>shootDir</b> exists because the vector this gate has always read is not the vector SBW
     * fires along. {@code getShootDirectionForHud} resolves the datapack's
     * {@code ShootDirectionForHud}, while {@code GunItem.shootBullet} launches along
     * {@code getShootVec}, which resolves {@code Directions} — and a hull is free to declare them
     * differently. The A-10's cannon does: {@code [0,-0.02,1]} against a HUD line of
     * {@code [0,-0.03,1]}, 0.57 degrees apart, so a shot centred by this gate leaves that much high
     * every time, forever. Worse for a bomb, whose HUD direction is the string {@code "Bomb"} and
     * resolves through {@code bombHitPos}, which answers {@code Vec3.ZERO} on the server.
     *
     * <p>Passing null keeps the HUD vector. Ground and rotary crews still do: they were tuned
     * against it, their turrets are aimed by SBW's own solver rather than by this mod, and
     * correcting them is a separate question from correcting an aircraft that points itself.
     */
    public static FireGate tryAiFireAssistResult(VehicleEntity vehicle, AbstractUnit unit,
                                                 LivingEntity target,
                                                 @javax.annotation.Nullable Vec3 aimPoint,
                                                 double coneDeg, boolean npcConeFloor,
                                                 @javax.annotation.Nullable Vec3 shootDirOverride) {
        try {
            double effectiveCone = npcConeFloor ? npcAssistConeDeg(coneDeg) : Math.max(coneDeg, 0.1);

            int rpm = Math.max(1, vehicle.vehicleWeaponRpm(unit));
            int interval = Math.max(1, (int) Math.ceil(1200.0F / rpm));
            if (vehicle.tickCount % interval != 0) return FireGate.RPM_WAIT;
            if (!vehicle.canShoot(unit)) return FireGate.CANNOT_SHOOT;

            Vec3 shootDir = shootDirOverride != null
                    ? shootDirOverride
                    : vehicle.getShootDirectionForHud(unit, 1.0F);
            Vec3 aim = aimPoint != null ? aimPoint : target.getBoundingBox().getCenter();
            Vec3 toTarget = aim.subtract(vehicle.getShootPos(unit, 1.0F));
            if (shootDir.lengthSqr() < 1.0E-6 || toTarget.lengthSqr() < 1.0E-6) {
                return FireGate.BAD_VECTOR;
            }

            double cos = shootDir.normalize().dot(toTarget.normalize());
            double angleDeg = Math.toDegrees(Math.acos(Mth.clamp(cos, -1.0, 1.0)));
            if (angleDeg >= effectiveCone) return FireGate.CONE;

            vehicle.vehicleShoot(unit, target.getUUID(), null);
            return FireGate.FIRED;
        } catch (Exception e) {
            return FireGate.ERROR;
        }
    }

}
