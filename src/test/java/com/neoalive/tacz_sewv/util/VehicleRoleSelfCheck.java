package com.neoalive.tacz_sewv.util;


import com.neoalive.tacz_sewv.util.VehicleRoleCatalog.Handler;
import com.neoalive.tacz_sewv.util.VehicleRoleCatalog.Role;
import com.neoalive.tacz_sewv.util.VehicleRoleResolver.Cues;
import com.neoalive.tacz_sewv.util.VehicleRoleResolver.Facts;
import com.neoalive.tacz_sewv.util.VehicleTags.Drive;

/** Headless pins for pack-first role resolution. */
public final class VehicleRoleSelfCheck {

    private static final Cues CUES = new Cues(
            WorldVehicleClasses.builtInCues(WorldVehicleClasses.CueKind.TANK),
            WorldVehicleClasses.builtInCues(WorldVehicleClasses.CueKind.IFV),
            WorldVehicleClasses.DEFAULT_CARRIER,
            WorldVehicleClasses.builtInCues(WorldVehicleClasses.CueKind.TECHNICAL),
            WorldVehicleClasses.builtInCues(WorldVehicleClasses.CueKind.ANTI_AIR),
            WorldVehicleClasses.builtInCues(WorldVehicleClasses.CueKind.ARTILLERY),
            WorldVehicleClasses.builtInCues(WorldVehicleClasses.CueKind.MORTAR),
            WorldVehicleClasses.builtInCues(WorldVehicleClasses.CueKind.MISSILE_SYSTEM));

    public static void main(String[] args) {
        catalogPins();
        leftoverNeverDefaultsToTank();
        cuesAreFallback();
        System.out.println("VehicleRoleSelfCheck OK");
    }

    private static void catalogPins() {
        check(VehicleRoleCatalog.size() > 300, "catalog covers the installed packs");
        check(role("fcp:m1a2") == Role.TANK, "abrams is a tank");
        check(role("fcp:stryker_m2") == Role.CARRIER, "mg stryker is a carrier");
        check(role("fcp:stryker_tow") == Role.IFV, "atgm stryker with a squad is an ifv");
        check(role("fcp:stryker_mgs") == Role.TECHNICAL, "stryker mgs is a technical");
        check(role("dragonrise_reforge:bmpt72") == Role.TECHNICAL, "bmpt is a technical");
        check(role("dragonrise_reforge:2s25m") == Role.TANK, "2s25 is a tank");
        check(role("dragonrise_reforge:ztd05") == Role.TANK, "ztd is a tank");
        check(role("dragonrise_reforge:zlt11") == Role.TANK, "zlt is a tank");
        check(role("dragonrise_reforge:m1128") == Role.TECHNICAL, "m1128 is a technical");
        check(role("dragonrise_reforge:2s38") == Role.ARTILLERY, "2s38 is artillery");
        check(role("dragonrise_reforge:bkan1c") == Role.ARTILLERY, "bkan is artillery");
        check(VehicleRoleCatalog.of("dragonrise_reforge:m270").handler() == Handler.M270, "m270 is special");
        check(role("fcp:khrizantema") == Role.TECHNICAL, "khrizantema is a technical");
        check(role("fcp:m113a2") == Role.CARRIER, "m113 is a carrier");
        check(role("neartharmory:chuzhev30a") == Role.CARRIER, "mg apc is a carrier");
        check(role("fcp:bmw_e34") == Role.CARRIER, "civilian car is a carrier");
        check(VehicleRoleCatalog.of("neartharmory:m_777") == null, "incomplete m777 stays off the catalog");
        check(VehicleRoleCatalog.of("dragonrise_reforge:cyborg_tank") == null, "joke hull stays off the catalog");
        check(VehicleRoleCatalog.of("fcp:himars").special(), "himars needs a handler");
        check(VehicleRoleCatalog.of("superbwarfare:type_63").special(), "type 63 is special");
        check(VehicleRoleCatalog.of("fcp:toyota_hilux_mortar").role() == Role.MORTAR, "hilux mortar");
    }

    private static void leftoverNeverDefaultsToTank() {
        Facts unarmed = new Facts("addon:farm_truck", Drive.WHEEL, 4, 2, false, false, false, false);
        check(VehicleRoleResolver.resolve(unarmed, CUES).role() == Role.CARRIER, "unarmed leftover is a carrier");
        Facts wheeledGun = new Facts("addon:gun_jeep", Drive.WHEEL, 2, 0, true, false, false, false);
        check(VehicleRoleResolver.resolve(wheeledGun, CUES).role() == Role.TECHNICAL, "armed wheeled leftover is a technical");
        Facts trackedGun = new Facts("addon:mystery_td", Drive.TRACK, 3, 0, true, false, false, false);
        check(VehicleRoleResolver.resolve(trackedGun, CUES).role() == Role.TANK, "armed tracked leftover with no squad is a tank");
        Facts squad = new Facts("addon:mystery_apc", Drive.TRACK, 8, 5, true, false, false, false);
        check(VehicleRoleResolver.resolve(squad, CUES).role() == Role.IFV, "armed leftover with a squad is an ifv");
    }

    private static void cuesAreFallback() {
        Facts jeep = new Facts("addon:technical_hilux", Drive.WHEEL, 4, 2, true, false, false, false);
        check(VehicleRoleResolver.resolve(jeep, CUES).role() == Role.TECHNICAL, "hilux cue is a technical");
        Facts tank = new Facts("addon:t90_clone", Drive.TRACK, 3, 0, true, false, false, false);
        check(VehicleRoleResolver.resolve(tank, CUES).role() == Role.TANK, "t90 cue is a tank");
        Facts known = new Facts("fcp:m1a2", Drive.TRACK, 3, 0, true, false, false, false);
        check(VehicleRoleResolver.resolve(known, CUES).role() == Role.TANK, "catalog beats cues");
    }

    private static Role role(String id) {
        return VehicleRoleCatalog.of(id).role();
    }

    private static void check(boolean ok, String msg) {
        if (!ok) throw new AssertionError(msg);
    }
}
