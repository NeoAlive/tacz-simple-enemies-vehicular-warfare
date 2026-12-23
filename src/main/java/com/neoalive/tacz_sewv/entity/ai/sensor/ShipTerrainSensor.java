package com.neoalive.tacz_sewv.entity.ai.sensor;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.WeakHashMap;

import com.atsuishio.superbwarfare.entity.vehicle.DroneEntity;
import com.atsuishio.superbwarfare.entity.vehicle.base.VehicleEntity;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import net.minecraft.core.BlockPos;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.FluidTags;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

import com.neoalive.tacz_sewv.compat.NeoArmsCarrierAccess;
import com.neoalive.tacz_sewv.compat.NeoArmsShipAccess;
import com.neoalive.tacz_sewv.compat.lv.LvCompat;
import com.neoalive.tacz_sewv.config.SewvConfig;
import com.neoalive.tacz_sewv.entity.ai.navigation.ShipFootprint;
import com.neoalive.tacz_sewv.entity.ai.navigation.VehicleOrca;
import com.neoalive.tacz_sewv.entity.ai.support.WaterSupport;
import com.neoalive.tacz_sewv.util.LoadedTerrain;

/** Terrain and traffic sampled in the ship's predicted poses. */
public final class ShipTerrainSensor {

    private static final double PEER_CLEARANCE = 0.6;
    /** A helm stamps itself once per replan, so this has to outlast ShipHelm.REPLAN_TICKS. */
    private static final int HELM_FRESH_TICKS = 4;
    private static final WeakHashMap<Entity, Long> ACTIVE_HELMS = new WeakHashMap<>();

    private record Peer(int id, double x, double z, double vx, double vz, double radius, double halfBeam, double yawRate,
                        List<ShipFootprint.Box> boxes, VehicleOrca.HalfPlane preference) {}

    private record WaterChunk(boolean loaded, int[] dryRows) {}

    private record Passing(int peerId, double fx, double fz) {}

    private final Long2ObjectOpenHashMap<WaterChunk> water = new Long2ObjectOpenHashMap<>();
    private Entity hull;
    private ShipFootprint footprint;
    private List<Peer> peers = List.of();
    private int waterY;
    private int draft;
    private long waterTick;
    private final LongOpenHashSet initialDry = new LongOpenHashSet();
    private int[] initialContacts = new int[0];
    private Passing passing;

    public boolean enabled() {
        return SewvConfig.VEHICLE_TERRAIN_AVOIDANCE.get();
    }

    public void begin(Entity ship, int horizon, double travel) {
        long tick = ship.level().getGameTime();
        ShipFootprint shape = ShipFootprint.of(ship);
        Integer surface = WaterSupport.navigationY(ship.level(), ship.blockPosition());
        int y = surface != null ? surface : (this.hull == ship ? waterY : ship.getBlockY() - 1);
        if (this.hull != ship || waterY != y || draft != shape.draft() || tick - waterTick >= 5) {
            this.water.clear();
            this.waterTick = tick;
        }
        this.hull = ship;
        this.footprint = shape;
        this.waterY = y;
        this.draft = footprint.draft();
        ACTIVE_HELMS.put(ship, tick);
        double yaw = Math.toRadians(ship.getYRot());
        List<ShipFootprint.Box> initial = footprint.at(ship.getX(), ship.getY(), ship.getZ(), yaw);
        this.initialDry.clear();
        waterClear(initial, true);
        AABB search = footprint.boundsAt(ship.getX(), ship.getY(), ship.getZ(), yaw)
                .inflate(travel + horizon * 1.5, 2, travel + horizon * 1.5);
        var entities = ship.level().getEntities(ship, search,
                e -> e.isAlive() && e.getRootVehicle() != ship.getRootVehicle()
                        && !NeoArmsCarrierAccess.isDeckParked(e) && isHull(e));
        entities.sort(Comparator.comparingInt(Entity::getId));
        List<Peer> neighbors = new ArrayList<>();
        Vec3 velocity = ship.getDeltaMovement();
        for (Entity entity : entities) {
            Entity root = entity.getRootVehicle();
            boolean stationary = NeoArmsShipAccess.isStaticMode(root);
            Vec3 v = stationary ? Vec3.ZERO : root.getDeltaMovement();
            double yawRate = stationary ? 0 : Math.toRadians(Mth.wrapDegrees(root.getYRot() - root.yRotO));
            ShipFootprint peerShape = ShipFootprint.of(entity);
            double px = entity.getX() - ship.getX();
            double pz = entity.getZ() - ship.getZ();
            double radius = footprint.halfBeam() + peerShape.halfBeam() + PEER_CLEARANCE;
            VehicleOrca.HalfPlane preference = null;
            if (entity == root && tick - ACTIVE_HELMS.getOrDefault(root, tick - HELM_FRESH_TICKS - 1) <= HELM_FRESH_TICKS
                    && !stationary && px * px + pz * pz > radius * radius) {
                preference = VehicleOrca.halfPlane(px, pz, velocity.x, velocity.z, v.x, v.z,
                        radius, horizon, 0.06);
            }
            neighbors.add(new Peer(entity.getId(), entity.getX(), entity.getZ(), v.x, v.z,
                    peerShape.radius(), peerShape.halfBeam(), yawRate,
                    peerShape.at(entity.getX(), entity.getY(), entity.getZ(), Math.toRadians(entity.getYRot())),
                    preference));
        }
        this.peers = neighbors;
        this.initialContacts = new int[peers.size()];
        for (int i = 0; i < peers.size(); i++) initialContacts[i] = contacts(initial, peers.get(i), 0);
    }

    public static boolean isHull(Entity entity) {
        if (entity instanceof VehicleEntity) return !(entity instanceof DroneEntity);
        return LvCompat.isLvHull(entity) || NeoArmsShipAccess.isVessel(entity);
    }

    public boolean clear(double x, double z, double yaw, double ticks) {
        var boxes = footprint.at(x, hull.getY(), z, yaw);
        if (!waterClear(boxes, false)) return false;
        for (int i = 0; i < peers.size(); i++) {
            Peer peer = peers.get(i);
            double dx = peer.x + peer.vx * ticks - x;
            double dz = peer.z + peer.vz * ticks - z;
            double reach = footprint.radius() + peer.radius + PEER_CLEARANCE;
            if (dx * dx + dz * dz > reach * reach) continue;
            int contacts = contacts(boxes, peer, ticks);
            if (contacts == 0) continue;
            if (contacts > initialContacts[i]) return false;
            double rx = peer.x - hull.getX();
            double rz = peer.z - hull.getZ();
            if (dx * rx + dz * rz + 0.01 < rx * rx + rz * rz) return false;
        }
        return true;
    }

    private static int contacts(List<ShipFootprint.Box> boxes, Peer peer, double ticks) {
        int count = 0;
        double yaw = Math.copySign(Math.min(Math.abs(peer.yawRate * ticks), Math.PI / 3), peer.yawRate);
        double cos = Math.cos(yaw);
        double sin = Math.sin(yaw);
        for (ShipFootprint.Box obstacle : peer.boxes) {
            double dx = obstacle.x() - peer.x;
            double dz = obstacle.z() - peer.z;
            var moved = new ShipFootprint.Box(peer.x + dx * cos - dz * sin + peer.vx * ticks,
                    peer.z + dx * sin + dz * cos + peer.vz * ticks,
                    obstacle.cos() * cos - obstacle.sin() * sin, obstacle.sin() * cos + obstacle.cos() * sin,
                    obstacle.width(), obstacle.length(), obstacle.bottom(), obstacle.top());
            for (ShipFootprint.Box box : boxes) {
                if (box.overlaps(moved, PEER_CLEARANCE)) count++;
            }
        }
        return count;
    }

    /** Give a closing encounter a course change while both hulls still have room to turn. */
    public Vec3 passingTarget(double x, double z) {
        Vec3 course = new Vec3(x - hull.getX(), 0, z - hull.getZ()).normalize();
        if (this.passing != null) {
            for (Peer peer : peers) {
                if (peer.id != passing.peerId) continue;
                double along = (peer.x - hull.getX()) * passing.fx + (peer.z - hull.getZ()) * passing.fz;
                if (along > -0.5 * (footprint.radius() + peer.radius)) {
                    return bypass(peer, passing);
                }
                break;
            }
            this.passing = null;
        }
        if (course.lengthSqr() < 0.5) return new Vec3(x, 0, z);

        Peer nearest = null;
        double best = Double.POSITIVE_INFINITY;
        Vec3 movement = hull.getDeltaMovement();
        double ownSpeed = movement.x * course.x + movement.z * course.z;
        for (Peer peer : peers) {
            double px = peer.x - hull.getX();
            double pz = peer.z - hull.getZ();
            double along = px * course.x + pz * course.z;
            double offset = pz * course.x - px * course.z;
            double encounterRange = Math.max(34, 1.5 * (footprint.radius() + peer.radius) + 10);
            if (along <= 0 || along >= Math.min(encounterRange, best)) continue;
            if (Math.abs(offset) > footprint.halfBeam() + peer.halfBeam + 1.5) continue;
            double peerSpeed = peer.vx * course.x + peer.vz * course.z;
            if (peerSpeed > 0.04 && peerSpeed >= ownSpeed - 0.02) continue;
            nearest = peer;
            best = along;
        }
        if (nearest == null) return new Vec3(x, 0, z);

        this.passing = new Passing(nearest.id, course.x, course.z);
        return bypass(nearest, passing);
    }

    private Vec3 bypass(Peer peer, Passing pass) {
        double lead = Math.max(10, Math.min(24, footprint.radius()));
        double beam = footprint.halfBeam() + peer.halfBeam;
        double clearance = beam + Math.max(6, Math.min(18, footprint.radius() * 0.45));
        double lateral = (peer.z - hull.getZ()) * pass.fx - (peer.x - hull.getX()) * pass.fz;
        double offset = Mth.clamp(clearance + lateral, -lead, lead);
        return new Vec3(hull.getX() + pass.fx * lead - pass.fz * offset, 0,
                hull.getZ() + pass.fz * lead + pass.fx * offset);
    }

    public double reciprocalCost(double vx, double vz) {
        double cost = 0;
        Vec3 current = hull.getDeltaMovement();
        for (Peer peer : peers) {
            if (peer.preference != null) {
                cost += Math.max(0, -VehicleOrca.margin(vx, vz, current.x, current.z, peer.preference));
            }
        }
        return cost;
    }

    private boolean waterClear(List<ShipFootprint.Box> boxes, boolean collectInitial) {
        for (ShipFootprint.Box box : boxes) {
            if (box.bottom() > hull.getY() + 2.0) continue;
            AABB bounds = box.bounds();
            int minX = Mth.floor(bounds.minX);
            int maxX = Mth.floor(bounds.maxX);
            int minZ = Mth.floor(bounds.minZ);
            int maxZ = Mth.floor(bounds.maxZ);
            for (int cx = minX >> 4; cx <= maxX >> 4; cx++) {
                int x0 = Math.max(minX - (cx << 4), 0);
                int x1 = Math.min(maxX - (cx << 4), 15);
                int mask = ((1 << (x1 - x0 + 1)) - 1) << x0;
                for (int cz = minZ >> 4; cz <= maxZ >> 4; cz++) {
                    WaterChunk chunk = waterChunk(cx, cz);
                    int z0 = Math.max(minZ - (cz << 4), 0);
                    int z1 = Math.min(maxZ - (cz << 4), 15);
                    for (int row = z0; row <= z1; row++) {
                        int z = (cz << 4) + row;
                        int dry = chunk.loaded ? chunk.dryRows[row] & mask : mask;
                        while (dry != 0) {
                            int x = (cx << 4) + Integer.numberOfTrailingZeros(dry);
                            dry &= dry - 1;
                            if (!coversColumn(box, x, z)) continue;
                            long key = ((long) x << 32) | (z & 0xFFFFFFFFL);
                            if (collectInitial) {
                                if (chunk.loaded) initialDry.add(key);
                            } else if (!chunk.loaded || !initialDry.contains(key)) {
                                return false;
                            }
                        }
                    }
                }
            }
        }
        return true;
    }

    private WaterChunk waterChunk(int chunkX, int chunkZ) {
        long key = ((long) chunkX << 32) | (chunkZ & 0xFFFFFFFFL);
        WaterChunk cached = water.get(key);
        if (cached != null) return cached;
        var chunk = LoadedTerrain.chunk(hull.level(), chunkX, chunkZ);
        int[] rows = new int[16];
        if (chunk != null) {
            var pos = new BlockPos.MutableBlockPos();
            for (int row = 0; row < 16; row++) {
                int z = (chunkZ << 4) + row;
                for (int col = 0; col < 16; col++) {
                    int x = (chunkX << 4) + col;
                    int y = chunk.getFluidState(pos.set(x, waterY, z)).is(FluidTags.WATER)
                            ? waterY : waterY - 1;
                    if (WaterSupport.depthAt(chunk, x, y, z, draft) < draft) rows[row] |= 1 << col;
                }
            }
        }
        cached = new WaterChunk(chunk != null, rows);
        water.put(key, cached);
        return cached;
    }

    public static boolean coversColumn(ShipFootprint.Box box, int x, int z) {
        double side = (x + 0.5 - box.x()) * box.cos() + (z + 0.5 - box.z()) * box.sin();
        double forward = (z + 0.5 - box.z()) * box.cos() - (x + 0.5 - box.x()) * box.sin();
        double pad = 0.5 * (Math.abs(box.cos()) + Math.abs(box.sin()));
        return Math.abs(side) <= box.width() + pad && Math.abs(forward) <= box.length() + pad;
    }

    public void showFootprint(ServerLevel level) {
        var boxes = footprint.at(hull.getX(), hull.getY(), hull.getZ(), Math.toRadians(hull.getYRot()));
        for (ShipFootprint.Box box : boxes) {
            for (int side : new int[]{-1, 1}) {
                for (int end : new int[]{-1, 1}) {
                    double x = box.x() + side * box.width() * box.cos() - end * box.length() * box.sin();
                    double z = box.z() + side * box.width() * box.sin() + end * box.length() * box.cos();
                    level.sendParticles(ParticleTypes.ELECTRIC_SPARK, x, box.bottom() + 0.4,
                            z, 1, 0, 0, 0, 0);
                }
            }
        }
        for (Peer peer : peers) {
            level.sendParticles(ParticleTypes.CRIT, peer.x, hull.getY() + 1, peer.z, 1, 0, 0, 0, 0);
        }
    }

    public void clear() {
        if (this.hull != null) ACTIVE_HELMS.remove(this.hull);
        this.hull = null;
        this.footprint = null;
        this.peers = List.of();
        this.passing = null;
        this.water.clear();
    }
}
