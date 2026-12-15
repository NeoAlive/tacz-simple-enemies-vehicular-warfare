package com.neoalive.tacz_sewv.compat;

import java.lang.reflect.Method;

import javax.annotation.Nullable;

import com.atsuishio.superbwarfare.entity.vehicle.base.VehicleEntity;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.Vec3;

/**
 * Reflective bridge onto Neo Arms {@code ShipHelipadHost} and {@code StationKeepingVessel}.
 * Inert without Neo Arms. Resolves the interfaces, so any Neo Arms ship with a pad works.
 */
public final class NeoArmsShipAccess {

    private static final String HOST_CLASS = "tech.neoarms.addon.deck.ShipHelipadHost";
    private static final String VESSEL_CLASS = "tech.neoarms.addon.deck.StationKeepingVessel";

    private static boolean resolved;
    @Nullable private static Class<?> hostClass;
    @Nullable private static Class<?> vesselClass;
    @Nullable private static Method mToggleStatic;
    @Nullable private static Method mIsStaticMode;
    @Nullable private static Method mHelipadCenter;
    @Nullable private static Method mHelipadHeading;
    @Nullable private static Method mParkedHelicopter;
    @Nullable private static Method mPlaceOnHelipad;
    @Nullable private static Method mIsCharging;
    @Nullable private static Method mSetCharging;

    private NeoArmsShipAccess() {}

    /** World-space pad of a ship. */
    public record Pad(Vec3 center, float headingDeg, int shipId) {}

    public static boolean isShip(@Nullable Entity entity) {
        if (entity == null || !NeoArmsCompat.present()) return false;
        resolve();
        return hostClass != null && hostClass.isInstance(entity);
    }

    /** Any Neo Arms ship with deck ops (carrier included). */
    public static boolean isVessel(@Nullable Entity entity) {
        if (entity == null || !NeoArmsCompat.present()) return false;
        resolve();
        return vesselClass != null && vesselClass.isInstance(entity);
    }

    public static boolean isStaticMode(@Nullable Entity ship) {
        return isVessel(ship) && Boolean.TRUE.equals(call(mIsStaticMode, ship));
    }

    /** @return the new deck ops state, or null when {@code ship} is not a vessel */
    @Nullable
    public static Boolean toggleStaticMode(@Nullable Entity ship) {
        if (!isVessel(ship)) return null;
        return call(mToggleStatic, ship) instanceof Boolean b ? b : null;
    }

    /** The pad, or null when not a ship / wrecked; {@code requireStatic} also hides an underway ship's pad. */
    @Nullable
    public static Pad pad(@Nullable Entity ship, boolean requireStatic) {
        if (!isShip(ship)) return null;
        if (requireStatic && !isStaticMode(ship)) return null;
        Object c = call(mHelipadCenter, ship);
        Object h = call(mHelipadHeading, ship);
        if (!(c instanceof Vec3 center) || !(h instanceof Number heading)) return null;
        return new Pad(center, heading.floatValue(), ship.getId());
    }

    @Nullable
    public static VehicleEntity parkedHelicopter(@Nullable Entity ship) {
        if (!isShip(ship)) return null;
        return call(mParkedHelicopter, ship) instanceof VehicleEntity v ? v : null;
    }

    public static boolean placeOnHelipad(@Nullable Entity ship, @Nullable Entity entity, float yaw) {
        if (!isShip(ship) || entity == null || mPlaceOnHelipad == null) return false;
        try {
            return Boolean.TRUE.equals(mPlaceOnHelipad.invoke(ship, entity, yaw));
        } catch (Throwable t) {
            return false;
        }
    }

    public static boolean isChargingEnabled(@Nullable Entity ship) {
        return isShip(ship) && Boolean.TRUE.equals(call(mIsCharging, ship));
    }

    public static void setChargingEnabled(@Nullable Entity ship, boolean enabled) {
        if (!isShip(ship) || mSetCharging == null) return;
        try {
            mSetCharging.invoke(ship, enabled);
        } catch (Throwable ignored) {
        }
    }

    @Nullable
    private static Object call(@Nullable Method m, Entity target) {
        if (m == null) return null;
        try {
            return m.invoke(target);
        } catch (Throwable t) {
            return null;
        }
    }

    private static void resolve() {
        if (resolved) return;
        resolved = true;
        if (!NeoArmsCompat.present()) return;
        try {
            Class<?> v = Class.forName(VESSEL_CLASS);
            mIsStaticMode = v.getMethod("isStaticMode");
            mToggleStatic = v.getMethod("toggleStaticMode");
            vesselClass = v;
        } catch (Throwable t) {
            vesselClass = null;
        }
        try {
            Class<?> c = Class.forName(HOST_CLASS);
            mHelipadCenter = c.getMethod("helipadCenter");
            mHelipadHeading = c.getMethod("helipadHeadingDeg");
            mParkedHelicopter = c.getMethod("parkedHelicopter");
            mPlaceOnHelipad = c.getMethod("placeOnHelipad", Entity.class, float.class);
            mIsCharging = c.getMethod("isHeliChargingEnabled");
            mSetCharging = c.getMethod("setHeliChargingEnabled", boolean.class);
            hostClass = c;
        } catch (Throwable t) {
            hostClass = null;
        }
    }
}
