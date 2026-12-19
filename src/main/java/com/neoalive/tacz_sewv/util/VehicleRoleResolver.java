package com.neoalive.tacz_sewv.util;

import java.util.List;
import java.util.Locale;

import javax.annotation.Nullable;

import com.neoalive.tacz_sewv.util.VehicleRoleCatalog.Entry;
import com.neoalive.tacz_sewv.util.VehicleRoleCatalog.Handler;
import com.neoalive.tacz_sewv.util.VehicleRoleCatalog.Role;
import com.neoalive.tacz_sewv.util.VehicleTags.Drive;

/**
 * Pack table, then data facts, then cues, then a leftover that never defaults to tank.
 * Pure besides the cue lists the caller supplies, so {@code selfCheckVehicleRoles} can pin it.
 */
public final class VehicleRoleResolver {

    public record Facts(
            String id,
            @Nullable Drive drive,
            int seats,
            int cargoSeats,
            boolean armed,
            boolean artilleryEntity,
            boolean vehicleMortar,
            boolean missileSystem) {}

    public record Cues(
            List<? extends String> tank,
            List<? extends String> ifv,
            List<? extends String> carrier,
            List<? extends String> technical,
            List<? extends String> antiAir,
            List<? extends String> artillery,
            List<? extends String> mortar,
            List<? extends String> missile) {}

    private static final List<String> IFV_DENY = List.of("hilux_bmp", "toyota_hilux_bmp");
    private static final List<String> CARRIER_DENY = List.of(
            "grad", "fuel", "zu23", "_hmg", "_tow", "_rocket", "_kornet", "_spg9", "_mortar", "_bmp");

    private VehicleRoleResolver() {}

    public static Entry resolve(Facts facts, Cues cues) {
        Entry known = VehicleRoleCatalog.of(facts.id());
        if (known != null) return known;
        Entry data = fromData(facts);
        if (data != null) return data;
        Entry cue = fromCues(facts, cues);
        if (cue != null) return cue;
        return leftover(facts);
    }

    @Nullable
    private static Entry fromData(Facts facts) {
        if (facts.missileSystem()) return new Entry(Role.MISSILE_SYSTEM, Handler.MISSILE_SYSTEM);
        if (facts.vehicleMortar()) return new Entry(Role.MORTAR, Handler.VEHICLE_MORTAR);
        if (facts.artilleryEntity()) return new Entry(Role.ARTILLERY, Handler.TUBE);
        if ("dragonrise_reforge:m270".equals(facts.id())) return new Entry(Role.ARTILLERY, Handler.M270);
        return null;
    }

    @Nullable
    private static Entry fromCues(Facts facts, Cues cues) {
        String id = facts.id() == null ? "" : facts.id().toLowerCase(Locale.ROOT);
        if (matches(id, cues.missile(), null)) return new Entry(Role.MISSILE_SYSTEM, Handler.MISSILE_SYSTEM);
        if (matches(id, cues.mortar(), null)) return new Entry(Role.MORTAR, Handler.NONE);
        if (matches(id, cues.artillery(), null)) {
            Handler h = facts.artilleryEntity() ? Handler.TUBE : Handler.NONE;
            return new Entry(Role.ARTILLERY, h);
        }
        if (matches(id, cues.antiAir(), null)) return new Entry(Role.ANTI_AIR, Handler.NONE);
        if (matches(id, cues.ifv(), IFV_DENY)) return new Entry(Role.IFV, Handler.NONE);
        if (matches(id, cues.technical(), null)) return new Entry(Role.TECHNICAL, Handler.NONE);
        if (matches(id, cues.carrier(), CARRIER_DENY)) return new Entry(Role.CARRIER, Handler.NONE);
        if (matches(id, cues.tank(), null)) return new Entry(Role.TANK, Handler.NONE);
        return null;
    }

    private static Entry leftover(Facts facts) {
        Drive d = facts.drive();
        boolean ground = d == Drive.WHEEL || d == Drive.TRACK;
        if (!ground) return new Entry(Role.CARRIER, Handler.NONE);
        if (!facts.armed() && facts.cargoSeats() > 0) return new Entry(Role.CARRIER, Handler.NONE);
        if (facts.armed() && facts.cargoSeats() >= 2) return new Entry(Role.IFV, Handler.NONE);
        if (facts.armed() && d == Drive.WHEEL) return new Entry(Role.TECHNICAL, Handler.NONE);
        if (facts.armed() && d == Drive.TRACK) return new Entry(Role.TANK, Handler.NONE);
        if (!facts.armed()) return new Entry(Role.CARRIER, Handler.NONE);
        return new Entry(Role.TECHNICAL, Handler.NONE);
    }

    private static boolean matches(String id, List<? extends String> cues, @Nullable List<String> deny) {
        if (cues == null) return false;
        if (deny != null) {
            for (String d : deny) {
                if (d != null && !d.isBlank() && id.contains(d.toLowerCase(Locale.ROOT))) return false;
            }
        }
        for (String clue : cues) {
            if (clue == null || clue.isBlank()) continue;
            if (id.contains(clue.toLowerCase(Locale.ROOT))) return true;
        }
        return false;
    }
}
