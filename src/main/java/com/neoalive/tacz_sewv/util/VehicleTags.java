package com.neoalive.tacz_sewv.util;

import java.util.EnumSet;
import java.util.Set;

import com.neoalive.tacz_sewv.util.WorldVehiclePools.Category;

/**
 * Tags the pool editor index gives each vehicle id, and which pools they point at. Pure: the server
 * reads the vehicle data ({@code VehicleIndex}) and hands the inputs here, so
 * {@code ./gradlew selfCheckVehicleTags} pins the rules headless.
 *
 * <p>Advisory only. Nothing here refuses an entry or changes what a spawner accepts; that stays
 * {@link VehicleClassify#fits}. Only the hull class tags decide a warning, the role tags are shown.
 */
public final class VehicleTags {

    private VehicleTags() {}

    /** Bit order is the wire order of the editor packet: append, never reorder. */
    public enum Tag {
        GROUND, SURFACE, ROTOR, PLANE, EMPLACEMENT, TUBE, NO_POOL,
        AMPHIBIOUS, IFV, CARRIER, ANTI_AIR, ARTILLERY, MISSILE_SYSTEM, UNARMED,
        TANK, TECHNICAL, MORTAR, SPECIAL;

        public int bit() {
            return 1 << ordinal();
        }

        public boolean hullClass() {
            return ordinal() <= NO_POOL.ordinal();
        }
    }

    /** How the hull moves, folded from SBW's engine type. Null input means the data is unreadable. */
    public enum Drive { WHEEL, TRACK, SHIP, ROTOR, PLANE, FIXED, OTHER }

    /** The answer for one id in one pool. */
    public enum Verdict { FITS, MISPLACED, NO_POOL, UNKNOWN }

    public static boolean has(int mask, Tag t) {
        return (mask & t.bit()) != 0;
    }

    /** Every role bit: the tags a pool entry's override may set or clear. Hull class is the data's and never overridden. SPECIAL is code-owned. */
    public static int roleBits() {
        int m = 0;
        for (Tag t : Tag.values()) {
            if (!t.hullClass() && t != Tag.SPECIAL) m |= t.bit();
        }
        return m;
    }

    /** {@code mask} with an entry's role override applied: {@code add} forced on, {@code remove} forced off, roles only. */
    public static int withOverride(int mask, int add, int remove) {
        int roles = roleBits();
        return (mask & ~(remove & roles)) | (add & roles);
    }

    /**
     * The hull class bits. {@code tube} is a seatless indirect fire weapon by class (SBW mortar,
     * Type 63), which the mortar pool accepts whatever its engine data says. 0 = unknown.
     */
    public static int hullClass(Drive drive, int seats, boolean armedSeat, double buoyancy, boolean tube) {
        if (tube) return Tag.TUBE.bit();
        if (drive == null) return 0;
        return switch (drive) {
            case WHEEL, TRACK -> Tag.GROUND.bit() | (buoyancy > 0.0 ? Tag.AMPHIBIOUS.bit() : 0);
            case SHIP -> Tag.SURFACE.bit();
            case ROTOR -> Tag.ROTOR.bit();
            case PLANE -> Tag.PLANE.bit();
            case FIXED -> seats > 0 && armedSeat ? Tag.EMPLACEMENT.bit() : Tag.NO_POOL.bit();
            case OTHER -> Tag.NO_POOL.bit();
        };
    }

    /** Pools the hull class belongs in. Empty for an unknown or poolless hull. */
    public static Set<Category> homePools(int mask) {
        EnumSet<Category> out = EnumSet.noneOf(Category.class);
        if (has(mask, Tag.GROUND)) {
            out.add(Category.GROUND);
            if (has(mask, Tag.AMPHIBIOUS)) out.add(Category.SURFACE);
        }
        if (has(mask, Tag.SURFACE)) out.add(Category.SURFACE);
        if (has(mask, Tag.ROTOR)) out.add(Category.ROTOR);
        if (has(mask, Tag.PLANE)) out.add(Category.PLANE);
        if (has(mask, Tag.EMPLACEMENT)) out.add(Category.TOW);
        if (has(mask, Tag.TUBE)) out.add(Category.MORTAR);
        return out;
    }

    public static Verdict verdict(Category pool, int mask) {
        if (pool.isItemPool()) return Verdict.FITS;
        if (has(mask, Tag.NO_POOL)) return Verdict.NO_POOL;
        Set<Category> home = homePools(mask);
        if (home.isEmpty()) return Verdict.UNKNOWN;
        return home.contains(pool) ? Verdict.FITS : Verdict.MISPLACED;
    }
}
