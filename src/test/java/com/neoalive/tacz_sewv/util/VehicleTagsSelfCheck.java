package com.neoalive.tacz_sewv.util;

import java.util.EnumSet;
import java.util.Set;

import com.neoalive.tacz_sewv.util.VehicleTags.Drive;
import com.neoalive.tacz_sewv.util.VehicleTags.Tag;
import com.neoalive.tacz_sewv.util.VehicleTags.Verdict;
import com.neoalive.tacz_sewv.util.WorldVehiclePools.Category;

/** {@code ./gradlew selfCheckVehicleTags}. Inputs are read off SBW's shipped vehicle data. */
public final class VehicleTagsSelfCheck {

    private VehicleTagsSelfCheck() {}

    public static void main(String[] args) {
        // id, drive, seats, armed, buoyancy, tube, expected home pools
        check("t_90a", Drive.TRACK, 3, true, 0, false, EnumSet.of(Category.GROUND));
        check("m_1a_2", Drive.TRACK, 5, true, 0, false, EnumSet.of(Category.GROUND));
        check("bmp_2", Drive.TRACK, 7, true, 0.052, false, EnumSet.of(Category.GROUND, Category.SURFACE));
        check("bradley", Drive.TRACK, 7, true, 0.047, false, EnumSet.of(Category.GROUND, Category.SURFACE));
        check("lav_150", Drive.WHEEL, 5, true, 0.052, false, EnumSet.of(Category.GROUND, Category.SURFACE));
        check("truck", Drive.WHEEL, 2, false, 0, false, EnumSet.of(Category.GROUND));
        check("speedboat", Drive.SHIP, 5, true, 0.09, false, EnumSet.of(Category.SURFACE));
        check("ah_6", Drive.ROTOR, 4, true, 0, false, EnumSet.of(Category.ROTOR));
        check("mi_28", Drive.ROTOR, 2, true, 0, false, EnumSet.of(Category.ROTOR));
        check("a_10a", Drive.PLANE, 1, true, 0, false, EnumSet.of(Category.PLANE));
        check("tow", Drive.FIXED, 1, true, 0, false, EnumSet.of(Category.TOW));
        check("mk_42", Drive.FIXED, 1, true, 0, false, EnumSet.of(Category.TOW));
        check("mortar", Drive.FIXED, 0, false, 0, true, EnumSet.of(Category.MORTAR));
        check("type_63", null, 0, false, 0, true, EnumSet.of(Category.MORTAR));
        check("laser_tower", Drive.FIXED, 0, false, 0, false, EnumSet.noneOf(Category.class));
        check("air_sheep", Drive.OTHER, 2, false, 0.1, false, EnumSet.noneOf(Category.class));

        int bmp = VehicleTags.hullClass(Drive.TRACK, 7, true, 0.052, false);
        assert VehicleTags.verdict(Category.GROUND, bmp) == Verdict.FITS;
        assert VehicleTags.verdict(Category.SURFACE, bmp) == Verdict.FITS;
        assert VehicleTags.verdict(Category.ROTOR, bmp) == Verdict.MISPLACED;
        int heli = VehicleTags.hullClass(Drive.ROTOR, 2, true, 0, false);
        assert VehicleTags.verdict(Category.PLANE, heli) == Verdict.MISPLACED;
        int tow = VehicleTags.hullClass(Drive.FIXED, 1, true, 0, false);
        assert VehicleTags.verdict(Category.GROUND, tow) == Verdict.MISPLACED : "fixed mount in ground warns";
        int tank = VehicleTags.hullClass(Drive.TRACK, 3, true, 0, false);
        assert VehicleTags.verdict(Category.TOW, tank) == Verdict.MISPLACED : "tow pool is checked";
        assert VehicleTags.verdict(Category.MORTAR, tank) == Verdict.MISPLACED : "mortar pool is checked";
        int tower = VehicleTags.hullClass(Drive.FIXED, 0, false, 0, false);
        assert VehicleTags.verdict(Category.GROUND, tower) == Verdict.NO_POOL;
        assert VehicleTags.verdict(Category.GROUND, 0) == Verdict.UNKNOWN;
        assert VehicleTags.hullClass(null, 3, true, 0, false) == 0;
        for (Category item : new Category[] {Category.GRENADE, Category.MINE}) {
            assert VehicleTags.verdict(item, tank) == Verdict.FITS;
        }

        // Role tags never move a verdict: only hull class bits decide.
        int roles = Tag.IFV.bit() | Tag.CARRIER.bit() | Tag.ANTI_AIR.bit() | Tag.ARTILLERY.bit()
                | Tag.MISSILE_SYSTEM.bit() | Tag.UNARMED.bit();
        for (Category c : Category.values()) {
            assert VehicleTags.verdict(c, tank) == VehicleTags.verdict(c, tank | roles) : c;
        }
        for (Tag t : Tag.values()) {
            boolean hull = t.ordinal() <= Tag.NO_POOL.ordinal();
            assert t.hullClass() == hull : t;
        }
        // Wire order: appended tags must not shift existing bits.
        assert Tag.GROUND.bit() == 1 && Tag.NO_POOL.bit() == 1 << 6 && Tag.UNARMED.bit() == 1 << 13;
        assert Tag.TANK.bit() == 1 << 14 && Tag.SPECIAL.bit() == 1 << 17;
        assert (VehicleTags.roleBits() & Tag.SPECIAL.bit()) == 0;

        // Role overrides: add forces a role on, remove forces it off, hull class is never touched.
        int truck = VehicleTags.Tag.GROUND.bit() | VehicleTags.Tag.UNARMED.bit();
        int ifv = VehicleTags.Tag.IFV.bit();
        int carrier = VehicleTags.Tag.CARRIER.bit();
        assert VehicleTags.withOverride(truck, 0, 0) == truck;
        assert VehicleTags.has(VehicleTags.withOverride(truck, carrier, 0), VehicleTags.Tag.CARRIER);
        assert !VehicleTags.has(VehicleTags.withOverride(truck, 0, VehicleTags.Tag.UNARMED.bit()), VehicleTags.Tag.UNARMED);
        int both = VehicleTags.withOverride(truck | ifv, carrier, ifv);
        assert VehicleTags.has(both, VehicleTags.Tag.CARRIER) && !VehicleTags.has(both, VehicleTags.Tag.IFV);
        int hull = VehicleTags.withOverride(truck, VehicleTags.Tag.ROTOR.bit(), VehicleTags.Tag.GROUND.bit());
        assert VehicleTags.has(hull, VehicleTags.Tag.GROUND) && !VehicleTags.has(hull, VehicleTags.Tag.ROTOR) : "hull class is not a role";
        assert (VehicleTags.roleBits() & VehicleTags.Tag.GROUND.bit()) == 0;
        assert (VehicleTags.roleBits() & VehicleTags.Tag.ANTI_AIR.bit()) != 0;

        System.out.println("VehicleTagsSelfCheck OK");
    }

    private static void check(String id, Drive drive, int seats, boolean armed, double buoyancy, boolean tube,
                              Set<Category> expected) {
        int mask = VehicleTags.hullClass(drive, seats, armed, buoyancy, tube);
        Set<Category> home = VehicleTags.homePools(mask);
        assert home.equals(expected) : id + " home " + home + " expected " + expected;
        for (Category c : expected) {
            assert VehicleTags.verdict(c, mask) == Verdict.FITS : id + " in " + c;
        }
    }
}
