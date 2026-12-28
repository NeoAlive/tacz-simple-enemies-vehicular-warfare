package com.neoalive.tacz_sewv.compat.lv;

import java.util.UUID;

import javax.annotation.Nullable;

import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.MobSpawnType;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.nekoyuni.SimpleEnemyMod.entity.unit.AbstractUnit;
import org.joml.Vector3f;
import org.ywzj.vehicle.api.YwzjVehicleAPI;
import org.ywzj.vehicle.custom.vehicle.BaseVehicleData;
import org.ywzj.vehicle.entity.vehicle.AbstractVehicle;
import org.ywzj.vehicle.vehicle.part.PartUnit;
import org.ywzj.vehicle.vehicle.part.WeaponUnit;
import org.ywzj.vehicle.vehicle.weapon.AbstractVehicleWeapon;

import com.neoalive.tacz_sewv.TaczSewv;
import com.neoalive.tacz_sewv.procedural.reserve.Reserves;
import com.neoalive.tacz_sewv.spawn.SpawnDeny;
import com.neoalive.tacz_sewv.spawn.TankSpawner;
import com.neoalive.tacz_sewv.spawn.TankSpawner.TankFaction;
import com.neoalive.tacz_sewv.util.WarnOnce;
import com.neoalive.tacz_sewv.util.WorldVehiclePools;

/**
 * {@code TankSpawner.spawnCrewedVehicle} for Limitless Vehicles: an LV hull picked from one of the
 * faction's ordinary pools by {@code TankSpawner.spawnFromPool}, fuelled and loaded, with one unit
 * per seat.
 *
 * <p>The crew is <b>not</b> mounted here. On its first server tick an LV hull throws every
 * passenger out ({@code AbstractVehicle.tick}, {@code tickCount == 1}); {@link LvEvents} exempts
 * our units from that, but the spawn does not lean on it where it can do without — the crew is
 * queued in {@link LvPendingCrews} and boards once that tick has passed.
 *
 * <p>LV pool entries are <em>vehicle data</em> ids, which are not entity types (several data ids
 * build the same generic {@code tracked_vehicle} entity), so they are resolved through LV's data
 * manager, and an id sitting in the wrong class of pool is skipped with a warning.
 */
final class LvSpawner {

    private LvSpawner() {}

    /**
     * Spawn a crewed hull from LV data id {@code id} into pool class {@code category}: a GROUND id
     * must build a wheeled or tracked hull, SURFACE a boat, ROTOR a rotorcraft (landed; its pilot
     * takes off once it has somewhere to go). Anything else is refused with a one-time warning.
     */
    @Nullable
    static Entity spawnCrewed(ServerLevel level, BlockPos requestedPos, TankFaction faction,
                              @Nullable UUID ownerId, String id, WorldVehiclePools.Category category) {
        if (LvHulls.categoryOf(id) != category) {
            WarnOnce.warn(TaczSewv.LOGGER, "sewv-lv-wrong-pool-" + id + "-" + category,
                    "[sewv] Limitless Vehicles id '" + id + "' is not a " + category.name().toLowerCase()
                            + " hull for crewed spawns; skipping it.");
            SpawnDeny.set(SpawnDeny.Why.POOL);
            return null;
        }
        AbstractVehicle hull = build(level, requestedPos, id);
        if (hull == null || hull.getMainCubeOBB() == null || LvHulls.kindOf(hull) == null) {
            SpawnDeny.set(SpawnDeny.Why.NOT_VEHICLE);
            return null;
        }
        LvHulls.Kind kind = LvHulls.kindOf(hull);

        Vector3f ext = hull.getMainCubeOBB().obb().extents();
        double half = Math.max(ext.x, ext.z);
        double height = ext.y * 2.0;
        java.util.function.Function<Vec3, AABB> boxAt =
                at -> new AABB(at.x - half, at.y, at.z - half, at.x + half, at.y + height, at.z + half);
        BlockPos pos = kind == LvHulls.Kind.VESSEL
                ? TankSpawner.findClearWaterSpawn(level, requestedPos, boxAt)
                : TankSpawner.findClearSpawn(level, requestedPos, boxAt);
        if (pos == null) return null;

        hull.setPos(pos.getX() + 0.5, pos.getY(), pos.getZ() + 0.5);
        return deploy(level, hull, faction, ownerId, id);
    }

    @Nullable
    static Entity prepareSurface(ServerLevel level, BlockPos pos, String id) {
        if (LvHulls.categoryOf(id) != WorldVehiclePools.Category.SURFACE) return null;
        AbstractVehicle hull = build(level, pos, id);
        if (hull == null || hull.getMainCubeOBB() == null) return null;
        hull.updateOBBs();
        return hull;
    }

    @Nullable
    static Entity deploySurface(ServerLevel level, Entity hull, TankFaction faction) {
        if (!(hull instanceof AbstractVehicle vehicle)) return null;
        vehicle.updateOBBs();
        if (!addSuppliedHull(level, vehicle)) return null;
        // Exact event placement needs both crews before commit. LvEvents preserves their first-tick seats.
        Reserves.pass(seats(vehicle));
        mountCrew(level, vehicle, faction, null);
        return vehicle.isRemoved() ? null : vehicle;
    }

    @Nullable
    private static Entity deploy(ServerLevel level, AbstractVehicle hull, TankFaction faction,
                                 @Nullable UUID ownerId, String id) {
        int seats = seats(hull);
        if (Reserves.holds(level, faction, id, LvHulls.categoryOf(id), hull.blockPosition(), seats)) return hull;
        // This crew joins on a later tick, outside the event, so its passes go back.
        Reserves.pass(-seats);
        if (!addSuppliedHull(level, hull)) return null;
        LvPendingCrews.enqueue(level, hull, faction, ownerId);
        return hull;
    }

    private static int seats(AbstractVehicle hull) {
        return hull.seats == null ? 1 : Math.max(1, hull.seats.size());
    }

    private static boolean addSuppliedHull(ServerLevel level, AbstractVehicle hull) {
        if (!level.addFreshEntity(hull)) return false;
        // A fresh hull starts dry and empty. A crew cannot refuel or rearm itself, so it leaves full;
        // after that the supply doctrine (LvSupply) decides who gets topped up.
        if (hull.energyInfo != null) hull.setEnergy(hull.energyInfo.energyCapacity);
        loadMagazines(hull);

        return true;
    }

    /** Called by {@link LvPendingCrews} once the hull is past its first tick: one unit per seat. */
    static void mountCrew(ServerLevel level, Entity entity, TankFaction faction, @Nullable UUID ownerId) {
        if (!(entity instanceof AbstractVehicle hull) || !hull.isAlive()) return;
        int seats = hull.seats == null ? 0 : hull.seats.size();
        int mounted = 0;
        for (int i = 0; i < seats; i++) {
            AbstractUnit crew = TankSpawner.createCrewUnit(level, faction, ownerId);
            crew.setPos(hull.getX(), hull.getY(), hull.getZ());
            crew.finalizeSpawn(level, level.getCurrentDifficultyAt(hull.blockPosition()), MobSpawnType.EVENT, null, null);
            if (!level.addFreshEntity(crew) || !crew.startRiding(hull)) {
                crew.discard();
                break;
            }
            mounted++;
        }
        // Never leave a fuelled, loaded, empty hull: that is exactly what RU/US infantry scavenge.
        if (mounted == 0) hull.discard();
    }

    private static void loadMagazines(AbstractVehicle hull) {
        for (PartUnit<?> part : hull.getPartUnits()) {
            if (!(part instanceof WeaponUnit wu)) continue;
            for (AbstractVehicleWeapon<?> weapon : wu.getIndexedWeapons()) {
                weapon.setRemainAmmo(weapon.getMaxCapacity());
            }
        }
    }

    /** A hull built from its data but not yet in the world. */
    @Nullable
    private static AbstractVehicle build(ServerLevel level, BlockPos pos, String id) {
        BaseVehicleData data = resolve(id);
        if (data == null) return null;
        float yaw = level.random.nextFloat() * 360.0F;
        AbstractVehicle hull = data.construct(level, Vec3.atBottomCenterOf(pos), 0.0F, yaw);
        if (hull != null) hull.initData(); // seats, OBBs and energy info; onAddedToWorld then skips it
        return hull;
    }

    @Nullable
    private static BaseVehicleData resolve(String id) {
        ResourceLocation rl = ResourceLocation.tryParse(id);
        if (rl == null) return null;
        try {
            return YwzjVehicleAPI.getVehicleDataManager().getVehicleData(rl).orElse(null);
        } catch (Throwable t) {
            return null;
        }
    }
}
