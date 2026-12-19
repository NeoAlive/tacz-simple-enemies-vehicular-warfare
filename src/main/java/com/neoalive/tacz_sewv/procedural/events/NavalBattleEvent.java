package com.neoalive.tacz_sewv.procedural.events;

import java.util.ArrayList;
import java.util.List;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.tags.BiomeTags;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.biome.Biomes;
import net.minecraft.world.phys.AABB;
import net.nekoyuni.SimpleEnemyMod.procedural.events.system.DynamicEvent;

import com.neoalive.tacz_sewv.config.EasyMode;
import com.neoalive.tacz_sewv.config.SewvConfig;
import com.neoalive.tacz_sewv.entity.ai.navigation.ShipFootprint;
import com.neoalive.tacz_sewv.entity.ai.sensor.ShipTerrainSensor;
import com.neoalive.tacz_sewv.entity.ai.support.WaterSupport;
import com.neoalive.tacz_sewv.spawn.AmbientSpawnGate;
import com.neoalive.tacz_sewv.spawn.TankSpawner;
import com.neoalive.tacz_sewv.util.LoadedTerrain;

/** Two ocean flotillas placed together after the whole layout has cleared preflight. */
public final class NavalBattleEvent extends DynamicEvent {

    public static final String ID = "naval_battle";

    private static final int MIN_DISTANCE = 90;
    private static final int MAX_DISTANCE = 240;
    private static final double LINE_OFFSET = 60;
    private static final double SLOT_SPACING = 16;
    private static final int MAX_REACH = 224;
    private static final TankSpawner.TankFaction[] FACTIONS = {
            TankSpawner.TankFaction.RU, TankSpawner.TankFaction.US
    };

    private record Ship(TankSpawner.PreparedSurface prepared, ShipFootprint shape) {}

    private record Slot(Ship ship, BlockPos pos, float yaw) {}

    public static int siteReach(ServerLevel level) {
        for (var faction : FACTIONS) {
            for (String id : faction.surfacePool(level)) {
                if (!id.equals("superbwarfare:speedboat") && !id.equals("superbwarfare:tiny_speedboat")) {
                    return MAX_REACH;
                }
            }
        }
        double abreast = (SewvConfig.NAVAL_SURFACE_PER_SIDE.get() - 1) * SLOT_SPACING * 0.5;
        return Mth.ceil(Math.hypot(LINE_OFFSET, abreast) + 10);
    }

    public NavalBattleEvent() {
        super(ID);
    }

    @Override
    public double getBaseChance() {
        return SewvConfig.NAVAL_BASE_CHANCE.get();
    }

    @Override
    public double getFailureMultiplier() {
        return EasyMode.failureMultiplier(SewvConfig.NAVAL_FAILURE_MULTIPLIER.get());
    }

    @Override
    public int getMinDistance() {
        return MIN_DISTANCE;
    }

    @Override
    public int getMaxDistance() {
        return MAX_DISTANCE;
    }

    @Override
    public boolean canExecute(ServerLevel level, ServerPlayer player) {
        return SewvConfig.NAVAL_EVENTS_ENABLED.get();
    }

    @Override
    public boolean execute(ServerLevel level, ServerPlayer player, BlockPos centerPos) {
        if (!LoadedTerrain.loadedAt(level, centerPos) || !isFightableOcean(level, centerPos)
                || !WaterSupport.navigable(level, centerPos.getX(), centerPos.getZ())
                || !AmbientSpawnGate.allowsAt(level, centerPos)) return false;

        int requested = SewvConfig.NAVAL_SURFACE_PER_SIDE.get();
        if (requested == 0) return false;
        List<Ship> ru = new ArrayList<>();
        List<Ship> us = new ArrayList<>();
        List<Entity> deployed = new ArrayList<>();
        List<Slot> committed = List.of();
        try {
            deal(level, centerPos, FACTIONS[0], requested, ru);
            deal(level, centerPos, FACTIONS[1], requested, us);
            if (ru.isEmpty() || us.isEmpty()) return false;
            boolean alongX = EventSpawns.acrossX(player, centerPos);
            List<Slot> slots = locate(level, player, centerPos, alongX, ru, us);
            if (slots.isEmpty()) return false;
            for (Slot slot : slots) {
                deployed.add(slot.ship.prepared.hull());
                if (TankSpawner.deploySurface(level, slot.ship.prepared, slot.pos, slot.yaw) == null) return false;
            }
            committed = slots;
            return true;
        } finally {
            if (committed.isEmpty()) {
                for (Entity hull : deployed) {
                    if (level.getEntity(hull.getUUID()) != hull) continue;
                    for (Entity crew : hull.getPassengers()) crew.discard();
                    hull.discard();
                }
            }
            returnUnused(ru, committed);
            returnUnused(us, committed);
        }
    }

    private static void deal(ServerLevel level, BlockPos center, TankSpawner.TankFaction faction,
                             int count, List<Ship> roster) {
        for (int i = 0; i < count; i++) {
            TankSpawner.PreparedSurface prepared = TankSpawner.prepareSurface(level, center, faction);
            if (prepared == null) break;
            roster.add(new Ship(prepared, ShipFootprint.read(prepared.hull())));
        }
    }

    private static void returnUnused(List<Ship> roster, List<Slot> committed) {
        for (Ship ship : roster) {
            if (committed.stream().noneMatch(slot -> slot.ship == ship)) TankSpawner.returnSurface(ship.prepared);
        }
    }

    private static List<Slot> locate(ServerLevel level, ServerPlayer player, BlockPos center, boolean alongX,
                                     List<Ship> ru, List<Ship> us) {
        int count = Math.min(ru.size(), us.size());
        for (int n = count; n >= 1; n = n == 1 ? 0 : Math.max(1, n / 2)) {
            List<Ship> left = ru.subList(0, n);
            List<Ship> right = us.subList(0, n);
            double distance = Math.max(LINE_OFFSET, largest(left) + largest(right) + 24);
            for (int shift : new int[]{0, 16, 32}) {
                int dx = (int) Mth.clamp(player.getX() - center.getX(), -shift, shift);
                int dz = (int) Mth.clamp(player.getZ() - center.getZ(), -shift, shift);
                BlockPos origin = center.offset(dx, 0, dz);
                if (origin.distToCenterSqr(player.getX(), origin.getY() + 0.5, player.getZ()) < 64 * 64) continue;
                List<Slot> slots = new ArrayList<>(n * 2);
                if (waterLane(level, origin, distance, alongX)
                        && line(level, player, origin, distance, alongX, left, slots)
                        && line(level, player, origin, -distance, alongX, right, slots)) return slots;
                slots.clear();
                if (waterLane(level, origin, distance, !alongX)
                        && line(level, player, origin, distance, !alongX, left, slots)
                        && line(level, player, origin, -distance, !alongX, right, slots)) return slots;
            }
        }
        return List.of();
    }

    private static boolean waterLane(ServerLevel level, BlockPos center, double distance, boolean alongX) {
        int reach = Mth.ceil(distance);
        for (int step = -reach; step <= reach; step++) {
            int x = center.getX() + (alongX ? step : 0);
            int z = center.getZ() + (alongX ? 0 : step);
            if (!WaterSupport.navigable(level, x, z)) return false;
        }
        return true;
    }

    private static double largest(List<Ship> ships) {
        double largest = 0;
        for (Ship ship : ships) largest = Math.max(largest, ship.shape.radius());
        return largest;
    }

    private static boolean line(ServerLevel level, ServerPlayer player, BlockPos center, double offset, boolean alongX,
                                List<Ship> roster, List<Slot> slots) {
        double[] positions = new double[roster.size()];
        for (int i = 1; i < positions.length; i++) {
            double pair = roster.get(i - 1).shape.radius() + roster.get(i).shape.radius();
            positions[i] = positions[i - 1] + Math.max(SLOT_SPACING, pair + 8);
        }
        double middle = positions[positions.length - 1] * 0.5;
        for (int i = 0; i < positions.length; i++) {
            int across = (int) Math.round(positions[i] - middle);
            int separation = (int) Math.round(offset);
            Ship ship = roster.get(i);
            if (Math.hypot(across, separation) + ship.shape.radius() > MAX_REACH) return false;
            BlockPos requested = alongX ? center.offset(separation, 0, across) : center.offset(across, 0, separation);
            if (!LoadedTerrain.loadedAt(level, requested)
                    || requested.distToCenterSqr(player.getX(), requested.getY() + 0.5, player.getZ())
                    < Math.pow(Math.max(32, ship.shape.radius() + 16), 2)) return false;
            Integer water = WaterSupport.surfaceY(level, requested.getX(), requested.getZ());
            if (water == null) return false;
            BlockPos pos = requested.atY(water + 1);
            boolean broadside = ship.shape.bow() + ship.shape.stern() >= 16;
            float facing = alongX ? (offset > 0 ? 90 : -90) : (offset > 0 ? 180 : 0);
            float yaw = broadside ? facing - 90 : facing;
            if (!clear(level, pos, ship.shape, yaw)) return false;
            slots.add(new Slot(ship, pos, yaw));
        }
        return true;
    }

    private static boolean clear(ServerLevel level, BlockPos pos, ShipFootprint ship, float yaw) {
        double x = pos.getX() + 0.5;
        double z = pos.getZ() + 0.5;
        double heading = Math.toRadians(yaw);
        AABB bounds = ship.boundsAt(x, pos.getY(), z, heading);
        double advance = Math.min(12, Math.max(3, ship.radius() * 0.35));
        AABB maneuver = bounds.inflate(advance, 0, advance);
        for (int chunkX = Mth.floor(maneuver.minX) >> 4; chunkX <= Mth.floor(maneuver.maxX) >> 4; chunkX++) {
            for (int chunkZ = Mth.floor(maneuver.minZ) >> 4; chunkZ <= Mth.floor(maneuver.maxZ) >> 4; chunkZ++) {
                BlockPos sample = new BlockPos(Mth.clamp(pos.getX(), chunkX << 4, (chunkX << 4) + 15),
                        pos.getY(), Mth.clamp(pos.getZ(), chunkZ << 4, (chunkZ << 4) + 15));
                if (!LoadedTerrain.loaded(level, chunkX, chunkZ) || !level.isPositionEntityTicking(sample)
                        || !AmbientSpawnGate.allowsAt(level, sample)) return false;
            }
        }
        int draft = ship.draft();
        if (!waterUnder(level, ship, x, pos.getY(), z, heading, draft)) return false;
        if (!waterUnder(level, ship, x - Math.sin(heading) * advance, pos.getY(),
                z + Math.cos(heading) * advance, heading, draft)) return false;
        return level.noCollision(maneuver)
                && level.getEntities((Entity) null, maneuver, ShipTerrainSensor::isHull).isEmpty();
    }

    private static boolean waterUnder(ServerLevel level, ShipFootprint ship, double x, int y, double z,
                                      double heading, int draft) {
        for (ShipFootprint.Box box : ship.at(x, y, z, heading)) {
            if (box.bottom() > y + 2.0) continue;
            AABB area = box.bounds();
            for (int bx = Mth.floor(area.minX); bx <= Mth.floor(area.maxX); bx++) {
                for (int bz = Mth.floor(area.minZ); bz <= Mth.floor(area.maxZ); bz++) {
                    if (!ShipTerrainSensor.coversColumn(box, bx, bz)) continue;
                    if (!LoadedTerrain.loadedAt(level, bx, bz)
                            || WaterSupport.depthAt(level, bx, y - 1, bz, draft) < draft) return false;
                }
            }
        }
        return true;
    }

    /**
     * Ocean, but not one that is frozen over. Every ocean variant carries {@code IS_OCEAN}, so the
     * tag does the including and only the two frozen ones need naming — a list of the wanted
     * biomes would silently miss any the game or a mod adds later.
     */
    private static boolean isFightableOcean(ServerLevel level, BlockPos pos) {
        Holder<Biome> biome = level.getBiome(pos);
        if (!biome.is(BiomeTags.IS_OCEAN)) return false;
        return !biome.is(Biomes.FROZEN_OCEAN) && !biome.is(Biomes.DEEP_FROZEN_OCEAN);
    }
}
