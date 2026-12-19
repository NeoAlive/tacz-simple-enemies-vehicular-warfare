package com.neoalive.tacz_sewv.client;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import com.atsuishio.superbwarfare.data.vehicle.subdata.EngineType;
import com.atsuishio.superbwarfare.entity.vehicle.DroneEntity;
import com.atsuishio.superbwarfare.entity.vehicle.base.VehicleEntity;
import net.minecraft.client.Minecraft;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.AABB;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.event.entity.EntityLeaveLevelEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import net.nekoyuni.SimpleEnemyMod.client.gui.overlay.CommanderOverlayRenderer;
import net.nekoyuni.SimpleEnemyMod.client.system.ClientGlowManager;
import net.nekoyuni.SimpleEnemyMod.entity.unit.PmcUnitEntity;

import com.neoalive.tacz_sewv.TaczSewv;
import com.neoalive.tacz_sewv.entity.ai.core.HullFacts;
import com.neoalive.tacz_sewv.entity.ai.core.VehicleTargeting;
import com.neoalive.tacz_sewv.entity.ai.support.SupportRole;
import com.neoalive.tacz_sewv.entity.unit.PmcCommanderEntity;
import com.neoalive.tacz_sewv.map.VehicleMarker;
import com.neoalive.tacz_sewv.network.NetworkHandler;
import com.neoalive.tacz_sewv.network.PacketSelectionCheck;

/**
 * Client-side unit selection the Quick Wheel orders (A / N / Live Select / the Select category).
 * The name predates the wheel: it was the Tactical Data Terminal's ribbon. Who an order reaches is
 * decided by {@link com.neoalive.tacz_sewv.client.radial.WheelScope}, not here.
 */
@Mod.EventBusSubscriber(modid = TaczSewv.MODID, value = Dist.CLIENT)
public final class TdtSelection {

    public static final double SCAN_RADIUS = 512.0;

    /**
     * {@code vehicleId} is -1 when dismounted — what {@link #distinctCount} dedupes a crew by.
     * {@code name} is the unit's rolled identity ({@link com.neoalive.tacz_sewv.crew.NpcIdentity}),
     * read off its synced custom name rather than persistent data — persistent NBT never leaves
     * the server, but a custom name is ordinary synced entity data. Empty if unassigned (name
     * assignment disabled, or — for the ambient/ownerless case, which can't reach this scan at all
     * since every entry here already passed {@code isOwnedBy(player)} — never applicable here).
     */
    public record Entry(int id, VehicleMarker.Kind kind, boolean isCommander, int platoonColorRgb,
                        int vehicleId, String name) {}

    private static final LinkedHashSet<Integer> SELECTED = new LinkedHashSet<>();
    private static List<Entry> scanned = List.of();

    private TdtSelection() {}

    public static Set<Integer> selected() {
        return SELECTED;
    }

    public static List<Entry> scanned() {
        return scanned;
    }

    public static int selectedCount() {
        return SELECTED.size();
    }

    public static boolean isSelected(int id) {
        return SELECTED.contains(id);
    }

    /** Refresh the nearby owned-PMC list. Prunes only selection the client can prove is gone. */
    public static void scan() {
        pruneSelection();
        askServerAboutUnseen();
        scanned = scanEntries(SCAN_RADIUS);
        syncGlow();
    }

    /**
     * Drops a selected id only when the client can <b>see</b> it is no longer an owned live PMC.
     * An id the client has no entity for is out of tracking range, not gone — this used to be a
     * {@code retainAll} against the scan, so a selection quietly emptied itself the moment a unit
     * drove past the tracking distance and every bulk order (Route Vehicles to FOB especially)
     * became a no-op with nothing on screen to explain it.
     */
    private static void pruneSelection() {
        Minecraft mc = Minecraft.getInstance();
        Player player = mc.player;
        if (player == null || mc.level == null) return;
        SELECTED.removeIf(id -> {
            Entity e = mc.level.getEntity(id);
            if (e == null) return false;
            return !(e instanceof PmcUnitEntity pmc) || !pmc.isAlive() || !pmc.isOwnedBy(player);
        });
    }

    /**
     * A selected unit that dies leaves the client about a second later, after which {@link #pruneSelection} can no
     * longer tell it from a unit gone out of tracking range, so it stayed selected for good: the wheel kept counting
     * it and every order went to it instead of the units still alive. Health is synced, so the entity leaving
     * still says whether it died; one that only went out of range leaves alive and stays selected (and the server
     * check in {@link #askServerAboutUnseen} drops it later if it dies out there).
     */
    /** At most one server check a second: the wheel, voice and map menu all refresh on open. */
    private static final long CHECK_INTERVAL_MS = 1000L;
    private static long lastCheckMs;

    /**
     * Selected ids the client cannot see go to the server ({@link PacketSelectionCheck}), which answers the ones
     * no level holds any more. That covers what {@link #onEntityLeave} cannot: a unit that died out of view range,
     * or was removed without dying.
     */
    private static void askServerAboutUnseen() {
        Minecraft mc = Minecraft.getInstance();
        if (mc.level == null || mc.getConnection() == null || SELECTED.isEmpty()) return;
        long now = System.currentTimeMillis();
        if (now - lastCheckMs < CHECK_INTERVAL_MS) return;
        List<Integer> unseen = new ArrayList<>();
        for (int id : SELECTED) {
            if (mc.level.getEntity(id) == null) unseen.add(id);
        }
        if (unseen.isEmpty()) return;
        lastCheckMs = now;
        NetworkHandler.CHANNEL.sendToServer(new PacketSelectionCheck(unseen));
    }

    /** The server's answer: these ids are gone for good. One the client can see is kept, it is clearly still here. */
    public static void dropGone(List<Integer> ids) {
        Minecraft mc = Minecraft.getInstance();
        boolean changed = false;
        for (int id : ids) {
            if (mc.level != null && mc.level.getEntity(id) != null) continue;
            changed |= SELECTED.remove(id);
        }
        if (changed) syncGlow();
    }

    @SubscribeEvent
    public static void onEntityLeave(EntityLeaveLevelEvent event) {
        if (!event.getLevel().isClientSide()) return;
        if (!(event.getEntity() instanceof PmcUnitEntity pmc) || !pmc.isDeadOrDying()) return;
        if (SELECTED.remove(pmc.getId())) syncGlow();
    }

    public static void toggle(int id) {
        if (!SELECTED.add(id)) {
            SELECTED.remove(id);
        }
        syncGlow();
    }

    public static void select(int id) {
        SELECTED.add(id);
        syncGlow();
    }

    public static void deselect(int id) {
        SELECTED.remove(id);
        syncGlow();
    }

    public static void selectAll() {
        SELECTED.clear();
        for (Entry e : scanned) {
            SELECTED.add(e.id());
        }
        syncGlow();
    }

    public static void deselectAll() {
        SELECTED.clear();
        syncGlow();
    }

    /** SEM Select All: select everything scanned, or clear if already all selected. */
    public static void toggleSelectAll() {
        if (!scanned.isEmpty() && SELECTED.size() >= scanned.size()) {
            deselectAll();
        } else {
            selectAll();
        }
    }

    /** Select the whole group if none of it is selected yet, otherwise deselect all of it. */
    public static void toggleGroup(List<Entry> entries) {
        boolean anySelected = anySelected(entries);
        for (Entry e : entries) {
            if (anySelected) {
                SELECTED.remove(e.id());
            } else {
                SELECTED.add(e.id());
            }
        }
        syncGlow();
    }

    public static boolean anySelected(List<Entry> entries) {
        for (Entry e : entries) {
            if (SELECTED.contains(e.id())) return true;
        }
        return false;
    }

    public static boolean allSelected() {
        return !scanned.isEmpty() && SELECTED.size() >= scanned.size();
    }

    /** Non-platoon entries only — a platoon member shows under {@link #byPlatoon} instead. */
    public static Map<VehicleMarker.Kind, List<Entry>> byKind() {
        Map<VehicleMarker.Kind, List<Entry>> map = new EnumMap<>(VehicleMarker.Kind.class);
        for (Entry e : scanned) {
            if (e.platoonColorRgb() != 0) continue;
            map.computeIfAbsent(e.kind(), k -> new ArrayList<>()).add(e);
        }
        return map;
    }

    /** Platoon entries, keyed by the platoon's colour (the only platoon identity synced to the client). */
    public static Map<Integer, List<Entry>> byPlatoon() {
        Map<Integer, List<Entry>> map = new LinkedHashMap<>();
        for (Entry e : scanned) {
            if (e.platoonColorRgb() == 0) continue;
            map.computeIfAbsent(e.platoonColorRgb(), c -> new ArrayList<>()).add(e);
        }
        return map;
    }

    /** How many distinct vehicles/dismounted units a bucket represents — a shared crew counts once. */
    public static int distinctCount(List<Entry> entries) {
        Set<Integer> keys = new HashSet<>();
        for (Entry e : entries) {
            keys.add(e.vehicleId() >= 0 ? e.vehicleId() : e.id());
        }
        return keys.size();
    }

    /** Generic armor/infantry icon for a platoon bucket — every member shares one broad family. */
    public static VehicleMarker.Kind representativeKind(List<Entry> entries) {
        if (!entries.isEmpty() && entries.get(0).kind().isInfantry()) {
            return VehicleMarker.Kind.INFANTRY;
        }
        return VehicleMarker.Kind.ARMOR;
    }

    public static void syncGlow() {
        ClientGlowManager.clear();
        for (int id : SELECTED) {
            ClientGlowManager.addEntity(id);
        }
    }

    public static void clearGlow() {
        ClientGlowManager.clear();
    }

    /** Seed SEM's pick-mode snapshot from an explicit id list (Quick Attack). */
    public static void writeSnapshotIds(java.util.Collection<Integer> ids) {
        CommanderOverlayRenderer.selectedUnitsSnapshot = new LinkedHashSet<>(ids);
    }

    public static VehicleMarker.Kind kindOf(PmcUnitEntity pmc) {
        Entity vehicle = pmc.getVehicle();
        if (vehicle instanceof VehicleEntity hull) {
            return hullKind(hull);
        }
        return infantryKind(pmc);
    }

    private static List<Entry> scanEntries(double radius) {
        Minecraft mc = Minecraft.getInstance();
        Player player = mc.player;
        if (player == null || mc.level == null) return List.of();

        List<Entry> out = new ArrayList<>();
        AABB box = player.getBoundingBox().inflate(radius, radius + 512.0, radius);
        double rSq = radius * radius;
        for (PmcUnitEntity pmc : mc.level.getEntitiesOfClass(PmcUnitEntity.class, box)) {
            if (!pmc.isOwnedBy(player)) continue;
            double dx = pmc.getX() - player.getX();
            double dz = pmc.getZ() - player.getZ();
            if (dx * dx + dz * dz > rSq) continue;
            VehicleMarker marker = MapMarkers.markerForDriver(pmc.getId());
            int vehicleId = -1;
            if (pmc.getVehicle() instanceof VehicleEntity hull) {
                vehicleId = hull.getId();
                // MapMarkers carries one marker per hull, keyed by its driver's id — a non-driver
                // seat (gunner etc.) has none of its own, so fall back to the hull's actual driver.
                if (marker == null && hull.getFirstPassenger() != null) {
                    marker = MapMarkers.markerForDriver(hull.getFirstPassenger().getId());
                }
            }
            int platoonColor = marker != null ? marker.platoonColorRgb() : 0;
            String name = pmc.getCustomName() != null ? pmc.getCustomName().getString() : "";
            out.add(new Entry(pmc.getId(), kindOf(pmc), pmc instanceof PmcCommanderEntity, platoonColor,
                    vehicleId, name));
        }
        // A unit that is already selected stays listed however far away it is. The scan reaches
        // only as far as the client tracks entities, while the map — where the selection is usually
        // made — reaches the whole explored world, so without this the ribbon shows an empty
        // selection for units the player can plainly see marked on the map.
        Set<Integer> present = new HashSet<>();
        for (Entry e : out) {
            present.add(e.id());
        }
        for (int id : SELECTED) {
            if (!present.add(id)) continue;
            out.add(offRangeEntry(id));
        }
        out.sort((a, b) -> Integer.compare(a.id(), b.id()));
        return List.copyOf(out);
    }

    /**
     * Ribbon entry for a selected unit the client has no entity for. {@link MapMarkers} still
     * carries it (the server syncs every own hull regardless of distance), so kind and platoon
     * survive; an infantry marker is its own "vehicle", hence the dismounted {@code -1}.
     */
    private static Entry offRangeEntry(int id) {
        VehicleMarker marker = MapMarkers.markerForDriver(id);
        if (marker == null) {
            return new Entry(id, VehicleMarker.Kind.INFANTRY, false, 0, -1, "");
        }
        int vehicleId = marker.kind().isInfantry() ? -1 : marker.vehicleId();
        return new Entry(id, marker.kind(), marker.isCommanderUnit(), marker.platoonColorRgb(), vehicleId, "");
    }

    private static VehicleMarker.Kind infantryKind(PmcUnitEntity unit) {
        if (unit instanceof PmcCommanderEntity) {
            return VehicleMarker.Kind.INFANTRY_COMMANDER;
        }
        SupportRole role = SupportRole.of(unit);
        if (VehicleTargeting.isMedic(unit) || role == SupportRole.MEDIC) {
            return VehicleMarker.Kind.INFANTRY_MEDIC;
        }
        if (role == SupportRole.COMBAT_ENGINEER) {
            return VehicleMarker.Kind.INFANTRY_COMBAT_ENGINEER;
        }
        if (VehicleTargeting.isEngineer(unit) || role == SupportRole.ENGINEER) {
            return VehicleMarker.Kind.INFANTRY_ENGINEER;
        }
        return VehicleMarker.Kind.INFANTRY;
    }

    /** Client-safe mirror of OwnedVehicleTracker.computeKind — no NBT cache write. */
    private static VehicleMarker.Kind hullKind(VehicleEntity hull) {
        if (hull instanceof DroneEntity) return VehicleMarker.Kind.DRONE;
        EngineType engine = null;
        try {
            engine = hull.computed().getEngineType();
        } catch (Throwable ignored) {
            // computed() can fail on incomplete client data; fall through to armour.
        }
        if (engine == EngineType.SHIP) return VehicleMarker.Kind.SURFACE_COMBATANT;
        if (engine == EngineType.AIRCRAFT) return VehicleMarker.Kind.FIXED_WING;
        if (engine == EngineType.HELICOPTER) return VehicleMarker.Kind.ROTARY_WING;
        if (HullFacts.isArtilleryHull(hull)) return VehicleMarker.Kind.ARTILLERY;
        if (engine == EngineType.FIXED) return VehicleMarker.Kind.EMPLACEMENT;
        if (HullFacts.isMissileSystemHull(hull)) return VehicleMarker.Kind.MISSILE_SYSTEM;
        if (HullFacts.isAntiAirHull(hull)) return VehicleMarker.Kind.ANTI_AIR;
        return switch (HullFacts.resolve(hull).role()) {
            case IFV -> VehicleMarker.Kind.MECHANIZED;
            case CARRIER -> VehicleMarker.Kind.CARRIER;
            case TECHNICAL -> VehicleMarker.Kind.TECHNICAL;
            default -> VehicleMarker.Kind.ARMOR;
        };
    }
}
