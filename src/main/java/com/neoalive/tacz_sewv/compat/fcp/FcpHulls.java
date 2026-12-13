package com.neoalive.tacz_sewv.compat.fcp;

import com.atsuishio.superbwarfare.entity.vehicle.base.VehicleEntity;
import frontline.combat.fcp.FcpWorldSettings;
import frontline.combat.fcp.balance.VehicleRearm;
import frontline.combat.fcp.entity.vehicle.Himars.HimarsEntity;
import frontline.combat.fcp.entity.vehicle.VehicleInventory;
import frontline.combat.fcp.entity.vehicle.engine.EngineControl;
import frontline.combat.fcp.entity.vehicle.engine.EngineControlled;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.registries.ForgeRegistries;

import com.neoalive.tacz_sewv.mixin.fcp.AccessorHimarsEntity;

/** The FCP-typed half of {@link FcpCompat}. Reached only behind {@link FcpCompat#supported()}. */
final class FcpHulls {

    private FcpHulls() {}

    static boolean hasHold(VehicleEntity hull) {
        return hull instanceof VehicleInventory inv && inv.hasVehicleInventory();
    }

    static SimpleContainer hold(VehicleEntity hull) {
        return hull instanceof VehicleInventory inv && inv.hasVehicleInventory() ? inv.getVehicleInventory() : null;
    }

    static boolean engineBlocked(VehicleEntity hull) {
        return EngineControl.blocksInput(hull);
    }

    static void startEngineNow(VehicleEntity hull) {
        if (hull instanceof EngineControlled c && EngineControl.appliesTo(hull) && !hull.isWreck()) {
            c.fcp$setEngineState(EngineControl.RUNNING);
        }
    }

    static void holdEngineStart(VehicleEntity hull) {
        EngineControl.holdStart(hull);
    }

    static void fillCombatLoad(VehicleEntity hull) {
        VehicleRearm.fillCombatLoad(hull);
    }

    static boolean isArtillery(VehicleEntity hull) {
        ResourceLocation key = ForgeRegistries.ENTITY_TYPES.getKey(hull.getType());
        return key != null && FcpWorldSettings.ARTILLERY.contains(key.toString());
    }

    static boolean isHimars(VehicleEntity hull) {
        return hull instanceof HimarsEntity;
    }

    static boolean himarsCoordinateMode(VehicleEntity hull) {
        return hull instanceof HimarsEntity h && h.coordinateMode();
    }

    /** SBW's own ammo switch; HIMARS keeps the loaded rounds across it. */
    static void himarsSelectCoordinateMode(VehicleEntity hull, Entity by) {
        if (!(hull instanceof HimarsEntity h) || h.coordinateMode()) return;
        h.modifyGunData(HimarsEntity.MAIN, d -> d.changeAmmoConsumer(HimarsEntity.COORDINATE_MODE, by));
    }

    static Vec3 himarsLay(VehicleEntity hull) {
        return hull instanceof AccessorHimarsEntity a ? a.tacz_sewv$lockedLay() : null;
    }

    static boolean himarsShotPending(VehicleEntity hull) {
        return hull instanceof AccessorHimarsEntity a && a.tacz_sewv$shotPending();
    }

    static float himarsElevation() {
        return HimarsEntity.COORD_ELEVATION;
    }
}
