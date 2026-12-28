package com.neoalive.tacz_sewv.util;

import com.atsuishio.superbwarfare.entity.vehicle.DroneEntity;
import com.atsuishio.superbwarfare.entity.vehicle.base.VehicleEntity;
import net.minecraft.world.entity.Entity;
import net.minecraftforge.event.TagsUpdatedEvent;
import net.minecraftforge.event.entity.EntityJoinLevelEvent;
import net.minecraftforge.event.entity.EntityLeaveLevelEvent;
import net.minecraftforge.event.entity.player.PlayerEvent;
import net.minecraftforge.event.server.ServerStoppedEvent;
import net.minecraftforge.event.server.ServerStoppingEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import net.nekoyuni.SimpleEnemyMod.entity.unit.AbstractUnit;

import com.neoalive.tacz_sewv.TaczSewv;
import com.neoalive.tacz_sewv.compat.EnhancedFallingTreesCompat;
import com.neoalive.tacz_sewv.compat.EnhancedFallingTreesFeller;
import com.neoalive.tacz_sewv.entity.ai.core.VehicleTargeting;
import com.neoalive.tacz_sewv.entity.ai.goal.BoardVehicleGoal;
import com.neoalive.tacz_sewv.entity.ai.sensor.AwarenessCues;
import com.neoalive.tacz_sewv.entity.ai.sensor.ContactBoard;
import com.neoalive.tacz_sewv.entity.ai.sensor.HullLocalScan;
import com.neoalive.tacz_sewv.entity.ai.support.DroneSupport;
import com.neoalive.tacz_sewv.entity.ai.support.ReviveClaims;
import com.neoalive.tacz_sewv.entity.ai.support.WallCover;
import com.neoalive.tacz_sewv.entity.ai.utility.Facts;
import com.neoalive.tacz_sewv.entity.ai.utility.TacticalPosture;
import com.neoalive.tacz_sewv.map.PreferredPathwayData;

/**
 * Central leave-level / server-stop / logout eviction for static AI and feedback caches that would
 * otherwise retain entity graphs or UUID rows for the whole process life.
 */
@Mod.EventBusSubscriber(modid = TaczSewv.MODID)
public final class CacheEviction {

    private CacheEviction() {}

    @SubscribeEvent
    public static void onEntityJoinLevel(EntityJoinLevelEvent event) {
        if (!event.getLevel().isClientSide() && event.getEntity() instanceof DroneEntity drone) DroneSupport.onJoin(drone);
    }

    @SubscribeEvent
    public static void onEntityLeaveLevel(EntityLeaveLevelEvent event) {
        if (event.getLevel().isClientSide()) return;
        Entity entity = event.getEntity();
        int id = entity.getId();
        if (entity instanceof DroneEntity drone) {
            DroneSupport.onLeave(drone);
            Entity.RemovalReason reason = drone.getRemovalReason();
            if (reason != null) {
                DroneSupport.onAiDroneRemoved(drone, reason);
            }
        }
        if (entity instanceof VehicleEntity) {
            HullLocalScan.invalidate(id);
            VehicleDarknessAccuracy.invalidate(id);
            AwarenessCues.forget(id);
        }
        if (entity instanceof AbstractUnit unit) {
            WallCover.of(unit).release(unit);
            Facts.unbindIfPresent(id);
            TacticalPosture.clearUnit(id);
            DroneSupport.forgetOwner(unit.getUUID());
            ReviveClaims.forgetReviver(id);
        }
    }

    /** Datapack / tag reload can change which states EFT treats as trees. */
    @SubscribeEvent
    public static void onTagsUpdated(TagsUpdatedEvent event) {
        clearTreeTypeCache();
    }

    // Gated: EnhancedFallingTreesFeller imports EFT and must not be linked when it is absent.
    private static void clearTreeTypeCache() {
        if (EnhancedFallingTreesCompat.available()) EnhancedFallingTreesFeller.clearCache();
    }

    @SubscribeEvent
    public static void onServerStopping(ServerStoppingEvent event) {
        clearTreeTypeCache();
        HullLocalScan.clearAll();
        ContactBoard.clearAll();
        com.neoalive.tacz_sewv.entity.ai.support.SuppressiveFire.clearAll();
        com.neoalive.tacz_sewv.entity.ai.support.SuppressOrders.clearAll();
        com.neoalive.tacz_sewv.fpas.SignalTasks.clearAll();
        com.neoalive.tacz_sewv.entity.ai.support.CoverHoldOrders.clearAll();
        com.neoalive.tacz_sewv.entity.ai.breach.BreachOrders.clearAll();
        VehicleDarknessAccuracy.clearAll();
        VehicleTargeting.clearDiagThrottle();
        Facts.clearAll();
        TacticalPosture.clearAll();
        BoardVehicleGoal.clearCancelFeedback();
        com.neoalive.tacz_sewv.compat.ia.IaCompat.clear();
        DroneSupport.clearOwnedCache();
        PreferredPathwayData.clearCatalogCache();
        com.neoalive.tacz_sewv.compat.CorpseCompat.clearAll();
        WarnOnce.clear();
    }

    /** After the last chunk is saved, so nothing the shutdown itself touches can fill these again. */
    @SubscribeEvent
    public static void onServerStopped(ServerStoppedEvent event) {
        com.neoalive.tacz_sewv.invasion.InvasionSpawn.clearCache();
        com.neoalive.tacz_sewv.command.RelightCommand.clearAll();
        com.neoalive.tacz_sewv.crew.UnitJoinBudget.clear();
        com.neoalive.tacz_sewv.entity.ai.sensor.Acquisition.clearAll();
        com.neoalive.tacz_sewv.procedural.marks.EventMarkEngine.clearAll();
        com.neoalive.tacz_sewv.notify.HudNotify.clearAll();
        com.neoalive.tacz_sewv.entity.ai.sensor.LivingGrid.clearAll();
        DroneSupport.clearLoaded();
    }

    @SubscribeEvent
    public static void onPlayerLogout(PlayerEvent.PlayerLoggedOutEvent event) {
        var uuid = event.getEntity().getUUID();
        BoardVehicleGoal.clearCancelFeedback(uuid);
        PreferredPathwayData.clearCatalogCache(uuid);
        DroneSupport.forgetOwner(uuid);
    }
}
