package com.neoalive.tacz_sewv.airport;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;

import com.atsuishio.superbwarfare.entity.vehicle.base.VehicleEntity;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.nekoyuni.SimpleEnemyMod.entity.unit.AbstractUnit;

import com.neoalive.tacz_sewv.entity.ai.core.HullFacts;
import com.neoalive.tacz_sewv.entity.ai.goal.DrivePlaneGoal;
import com.neoalive.tacz_sewv.entity.ai.plane.PlaneNav;
import com.neoalive.tacz_sewv.util.LoadedTerrain;
import com.neoalive.tacz_sewv.wing.ground.StandReservations;

/** Parked hulls own their slots. Incoming flights hold temporary reservations. */
public final class RunwayTraffic {

    /** Index of the slot this hull holds. */
    public static final String TAG_SLOT = "sewv:runway_slot";
    /** Which runway that index belongs to — slot 2 of one strip is not slot 2 of another. */
    public static final String TAG_RUNWAY = "sewv:runway_key";

    private RunwayTraffic() {}

    public enum Phase {
        PARKED, QUEUED, HOLDING, APPROACHING, TAXIING, DEPARTING, BLOCKED, GO_AROUND, RECOVERING, DIVERTING;

        public String translationKey() {
            return "gui.tacz_sewv.runway.phase." + name().toLowerCase(java.util.Locale.ROOT);
        }
    }

    public record Contact(int id, net.minecraft.network.chat.Component name, float x, float z, Phase phase, int queue) {}

    private record Status(long strip, Phase phase, long until) {}
    private static final Map<VehicleEntity, Status> STATUSES = new WeakHashMap<>();

    public static void notePhase(VehicleEntity hull, long strip, Phase phase) {
        STATUSES.put(hull, new Status(strip, phase, hull.level().getGameTime() + 40));
    }

    public static List<Contact> contacts(Level level, RunwaySlots slots, int limit) {
        long strip = slots.threshold().asLong();
        long now = level.getGameTime();
        Map<VehicleEntity, Phase> traffic = new java.util.HashMap<>();
        STATUSES.entrySet().removeIf(entry -> entry.getKey().level() == level && entry.getValue().until <= now);
        for (var entry : STATUSES.entrySet()) {
            VehicleEntity hull = entry.getKey();
            Status status = entry.getValue();
            if (hull.level() == level && hull.isAlive() && status.strip == strip) {
                traffic.put(hull, status.phase);
            }
        }
        for (VehicleEntity hull : level.getEntitiesOfClass(VehicleEntity.class, slots.area(), Entity::isAlive)) {
            if (heldSlot(hull, slots) >= 0 && !hull.isWreck()) traffic.putIfAbsent(hull, Phase.PARKED);
            else if (hull.onGround() || hull.isWreck()) traffic.putIfAbsent(hull, Phase.BLOCKED);
        }
        return traffic.entrySet().stream()
                .map(e -> {
                    VehicleEntity hull = e.getKey();
                    int queue = RunwayTower.position(level, strip, hull.getId());
                    return new Contact(hull.getId(), hull.getDisplayName(),
                            (float) (hull.getX() - slots.threshold().getX() - 0.5),
                            (float) (hull.getZ() - slots.threshold().getZ() - 0.5), e.getValue(), queue);
                })
                .sorted(Comparator.comparingInt((Contact c) -> c.queue < 0 ? Integer.MAX_VALUE : c.queue)
                        .thenComparingInt(Contact::id))
                .limit(limit).toList();
    }

    private record Operation(long strip, long until) {}
    private static final Map<VehicleEntity, Operation> ACTIVE = new WeakHashMap<>();
    private static final Map<Level, StandReservations> BOOKINGS = new WeakHashMap<>();

    private static StandReservations bookings(Level level) {
        StandReservations book = BOOKINGS.computeIfAbsent(level, k -> new StandReservations());
        book.expire(level.getGameTime());
        return book;
    }

    public static void participate(VehicleEntity hull, long strip) {
        ACTIVE.put(hull, new Operation(strip, hull.level().getGameTime() + 5));
    }

    public static boolean participating(VehicleEntity hull, long strip) {
        Operation op = ACTIVE.get(hull);
        return op != null && op.strip == strip && hull.level().getGameTime() < op.until
                && hull.getFirstPassenger() instanceof AbstractUnit;
    }

    /** A parked peer still owns its stand but does not close the lane. */
    public static boolean peer(VehicleEntity hull, long strip) {
        if (participating(hull, strip)) return true;
        if (hull.isWreck() || hull.getFirstPassenger() instanceof Player) return false;
        return assignedSlot(hull.getPersistentData(), strip) >= 0;
    }

    // The parking pose can be cleared independently of stand ownership, including on reload.
    static int assignedSlot(CompoundTag tag, long strip) {
        if (!tag.contains(TAG_RUNWAY, CompoundTag.TAG_LONG) || tag.getLong(TAG_RUNWAY) != strip
                || !tag.contains(TAG_SLOT, CompoundTag.TAG_INT)) return -1;
        return Math.max(-1, tag.getInt(TAG_SLOT));
    }

    /** A parked hull can bounce off its wheels while the pilot boards. Ignore stale pins far from the stand. */
    public static boolean atStand(VehicleEntity hull) {
        return atStand(hull.getPersistentData(), hull.position());
    }

    static boolean atStand(CompoundTag tag, Vec3 position) {
        if (!tag.contains(DrivePlaneGoal.TAG_PARKED, CompoundTag.TAG_COMPOUND)) return false;
        CompoundTag park = tag.getCompound(DrivePlaneGoal.TAG_PARKED);
        return position.distanceToSqr(park.getDouble("X"), park.getDouble("Y"), park.getDouble("Z")) <= 4.0 * 4.0;
    }

    public static boolean shared(VehicleEntity self, Entity other) {
        if (!(other instanceof VehicleEntity v) || self.level().isClientSide || self == v) return false;
        Operation a = ACTIVE.get(self);
        if (a != null && participating(self, a.strip)) return peer(v, a.strip);
        Operation b = ACTIVE.get(v);
        return b != null && participating(v, b.strip) && peer(self, b.strip);
    }

    static void leave(VehicleEntity hull) {
        Operation op = ACTIVE.get(hull);
        if (op != null) RunwayTower.release(hull.level(), op.strip, hull.getId());
        finish(hull);
    }

    public static void finish(VehicleEntity v) {
        endOperation(v);
        StandReservations book = BOOKINGS.get(v.level());
        if (book != null) book.release(v.getUUID());
    }

    public static void endOperation(VehicleEntity v) {
        ACTIVE.remove(v);
        STATUSES.remove(v);
        v.getPersistentData().remove(TAG_BUSY);
    }

    public static int reservedStand(VehicleEntity hull, RunwaySlots slots) {
        return bookings(hull.level()).held(hull.getUUID(), slots.threshold().asLong());
    }

    public static int reserveSafe(VehicleEntity hull, RunwaySlots slots) {
        RunwaySlots.Slot stand = safeStand(hull, slots);
        if (stand == null) return -1;
        return bookings(hull.level()).reserve(hull.getUUID(), slots.threshold().asLong(), stand.index(),
                hull.level().getGameTime()) ? stand.index() : -1;
    }

    public static int freeStands(Level level, RunwaySlots slots) {
        StandReservations book = bookings(level);
        var present = level.getEntitiesOfClass(VehicleEntity.class, slots.area(), Entity::isAlive);
        int free = 0;
        for (var slot : slots.slots()) {
            if (book.available(null, slots.threshold().asLong(), slot.index()) && !isTaken(slot, slots, present)) free++;
        }
        return free;
    }

    public static boolean hasSpace(Level level, RunwaySlots slots) {
        return freeStands(level, slots) > 0;
    }

    public static int reserve(VehicleEntity v, RunwaySlots slots) {
        Level level = v.level();
        StandReservations book = bookings(level);
        long strip = slots.threshold().asLong();
        int held = book.held(v.getUUID(), strip);
        if (held >= 0 && held < slots.capacity()) {
            book.reserve(v.getUUID(), strip, held, level.getGameTime());
            return held;
        }
        var present = level.getEntitiesOfClass(VehicleEntity.class, slots.area(), e -> e != v && e.isAlive());
        for (var slot : slots.slots()) {
            if (!isTaken(slot, slots, present) && book.reserve(v.getUUID(), strip, slot.index(), level.getGameTime()))
                return slot.index();
        }
        return -1;
    }

    public static int claim(Level level, RunwaySlots slots, VehicleEntity claimant) {
        int held = heldSlot(claimant, slots);
        if (held >= 0) return held;
        int index = reserve(claimant, slots);
        if (index >= 0) assign(claimant, slots, index);
        return index;
    }

    public static void assign(VehicleEntity v, RunwaySlots slots, int index) {
        v.getPersistentData().putInt(TAG_SLOT, index);
        v.getPersistentData().putLong(TAG_RUNWAY, slots.threshold().asLong());
        bookings(v.level()).release(v.getUUID());
    }

    /** Recheck the actual destination, including blocks and non-aircraft occupants. */
    public static RunwaySlots.Slot safeStand(VehicleEntity v, RunwaySlots slots) {
        var book = bookings(v.level());
        long strip = slots.threshold().asLong();
        int first = book.held(v.getUUID(), strip);
        if (first < 0) first = heldSlot(v, slots);
        var present = v.level().getEntitiesOfClass(VehicleEntity.class, slots.area(), e -> e != v && e.isAlive());
        for (int i = -1; i < slots.capacity(); i++) {
            var slot = slots.slot(i < 0 ? first : i);
            if (slot == null || !book.available(v.getUUID(), strip, slot.index()) || isTaken(slot, slots, present)) continue;
            BlockPos p = slot.center();
            if (!safe(v, p.getX() + 0.5, p.getY(), p.getZ() + 0.5, true, strip)) continue;
            return slot;
        }
        return null;
    }

    public static boolean safe(VehicleEntity v, double x, double y, double z, boolean ground) {
        Operation op = ACTIVE.get(v);
        long strip = op != null ? op.strip : v.getPersistentData().getLong(TAG_RUNWAY);
        return safe(v, x, y, z, ground, strip);
    }

    public static boolean safe(VehicleEntity v, double x, double y, double z, boolean ground, long strip) {
        Level level = v.level();
        AABB box = v.getBoundingBox().move(x - v.getX(), y - v.getY(), z - v.getZ());
        if (!Double.isFinite(x + y + z) || box.maxY >= level.getMaxBuildHeight() || box.minY <= level.getMinBuildHeight()
                || !level.getWorldBorder().isWithinBounds(box)) return false;
        for (int cx = (int) Math.floor(box.minX - 2) >> 4; cx <= (int) Math.floor(box.maxX + 2) >> 4; cx++) {
            for (int cz = (int) Math.floor(box.minZ - 2) >> 4; cz <= (int) Math.floor(box.maxZ + 2) >> 4; cz++) {
                if (!LoadedTerrain.loaded(level, cx, cz)) return false;
            }
        }
        if (ground && !level.getBlockState(BlockPos.containing(x, y - 0.1, z)).blocksMotion()) return false;
        if (level.getBlockCollisions(v, box).iterator().hasNext()) return false;
        return level.getEntities(v, box, e -> e.isAlive() && !e.isSpectator() && !v.hasPassenger(e)
                && (e instanceof Player || e instanceof VehicleEntity other && !peer(other, strip))).isEmpty();
    }

    private static boolean isTaken(RunwaySlots.Slot slot, RunwaySlots slots,
                                   List<VehicleEntity> present) {
        for (VehicleEntity other : present) {
            int held = heldSlot(other, slots);
            if (held == slot.index()) return true;
            if (participating(other, slots.threshold().asLong())) continue;
            if (slot.bounds().contains(other.position())) return true;
        }
        return false;
    }

    /** The slot this hull already holds on this runway, or -1. */
    public static int heldSlot(VehicleEntity v, RunwaySlots slots) {
        int index = assignedSlot(v.getPersistentData(), slots.threshold().asLong());
        return index < slots.capacity() ? index : -1;
    }

    /**
     * Stand every aircraft already on the strip in a slot of its own.
     *
     * <p>Run when a runway is cleared, which is the one moment the segmentation changes under
     * aircraft that are already there: whatever they were parked on a second ago is now a
     * different set of slots, or the takeoff run, and the whole point of the slots is that a
     * landing aircraft can be sent to one knowing it is empty. Marshalling them is the cheap
     * answer — the alternative is a landing that touches down past the parking and taxis into a
     * hull that never agreed to be anywhere in particular.
     *
     * <p>Only aircraft <b>on the ground</b> are moved. The strip's box has height, so one flying
     * over the numbers at the moment the owner presses the button is inside it, and yanking that
     * one out of the air would be a spectacular way to lose an aeroplane.
     *
     * @return how many were parked
     */
    public static int marshal(Level level, RunwaySlots slots) {
        List<VehicleEntity> planes = new ArrayList<>(level.getEntitiesOfClass(
                VehicleEntity.class, slots.area(),
                v -> v.isAlive() && v.onGround() && !participating(v, slots.threshold().asLong()) && HullFacts.isPlaneHull(v)));
        if (planes.isEmpty()) return 0;

        // Nearest the threshold first, so the order they are standing in is the order they are
        // parked in and nothing is dragged past anything else.
        BlockPos t = slots.threshold();
        planes.sort(Comparator.comparingDouble(v -> v.distanceToSqr(t.getX() + 0.5, v.getY(),
                t.getZ() + 0.5)));

        float yaw = PlaneNav.yawFromBearingDeg(slots.parkHeadingDeg());
        int parked = 0;
        for (VehicleEntity plane : planes) {
            RunwaySlots.Slot slot = safeStand(plane, slots);
            if (slot == null) continue;
            plane.setDeltaMovement(Vec3.ZERO);
            plane.moveTo(slot.center().getX() + 0.5, slot.center().getY(),
                    slot.center().getZ() + 0.5, yaw, 0.0F);
            plane.setOldPosAndRot();
            assign(plane, slots, slot.index());
            DrivePlaneGoal.parkAt(plane, plane.getX(), plane.getY(), plane.getZ(), yaw);
            parked++;
        }
        return parked;
    }

    /** Give the slot back. Called when the aircraft leaves — a departure, not a parking move. */
    public static void release(VehicleEntity v) {
        CompoundTag tag = v.getPersistentData();
        tag.remove(TAG_SLOT);
        tag.remove(TAG_RUNWAY);
    }

    /** Game time until which a hull is busy on the ground (rollout, taxi, tow, takeoff roll). */
    public static final String TAG_BUSY = "sewv:ground_busy_until";

    /** Mark the hull busy for the next second; the runway operation re-marks it every tick while it runs. */
    public static void markBusy(VehicleEntity v) {
        v.getPersistentData().putLong(TAG_BUSY, v.level().getGameTime() + 20L);
    }

    /**
     * True while a strip operation moves the hull on the ground. A stamp rather than a flag, so a
     * server stopped mid-taxi leaves nothing locked: the stamp simply runs out.
     */
    public static boolean busy(net.minecraft.world.entity.Entity e) {
        return e instanceof VehicleEntity v && v.getPersistentData().getLong(TAG_BUSY) > v.level().getGameTime();
    }
}
