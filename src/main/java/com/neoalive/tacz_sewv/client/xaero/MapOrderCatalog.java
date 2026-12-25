package com.neoalive.tacz_sewv.client.xaero;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

import javax.annotation.Nullable;

import net.minecraft.client.Minecraft;
import net.minecraft.client.resources.language.I18n;
import net.minecraft.world.entity.player.Player;

import com.neoalive.tacz_sewv.bridge.IHelicopterPilot;
import com.neoalive.tacz_sewv.client.MapMarkers;
import com.neoalive.tacz_sewv.client.PlatoonJoin;
import com.neoalive.tacz_sewv.client.radial.FieldChoice;
import com.neoalive.tacz_sewv.client.radial.OrderQueueClient;
import com.neoalive.tacz_sewv.client.radial.OrderScales;
import com.neoalive.tacz_sewv.client.radial.QuickCommandWheelScreen;
import com.neoalive.tacz_sewv.client.radial.RoleChoice;
import com.neoalive.tacz_sewv.client.radial.WedgeEntry;
import com.neoalive.tacz_sewv.client.radial.WheelUi;
import com.neoalive.tacz_sewv.command.quick.QuickCommandRegistry;
import com.neoalive.tacz_sewv.item.HandheldRadioItem;
import com.neoalive.tacz_sewv.item.RadioSettings;
import com.neoalive.tacz_sewv.item.SignalRelayItem;
import com.neoalive.tacz_sewv.map.VehicleMarker;
import com.neoalive.tacz_sewv.network.NetworkHandler;
import com.neoalive.tacz_sewv.network.PacketBoardVehicle;
import com.neoalive.tacz_sewv.network.PacketCommanderLevel;
import com.neoalive.tacz_sewv.network.PacketEscort;
import com.neoalive.tacz_sewv.network.PacketExitPlatoon;
import com.neoalive.tacz_sewv.network.PacketHelicopterCommand;
import com.neoalive.tacz_sewv.network.PacketQuickCommand;
import com.neoalive.tacz_sewv.network.PacketRadioCommand;
import com.neoalive.tacz_sewv.network.PacketRappelHelicopter;
import com.neoalive.tacz_sewv.network.PacketTowRecovery;

/**
 * The world map's orders, sorted the way the quick wheel sorts them. Each category becomes one row in
 * Xaero's right-click menu and opens {@link OrderFlyout}. Every wheel order is here except the ones
 * that are the player's own act (revive call, rappel self, board queued), the Select category (the map
 * selects for itself) and formations. Orders the wheel aims with the crosshair take the map click, and
 * orders that name a unit arm a {@link MarkerPick}. A category left with no entry is not offered.
 */
public final class MapOrderCatalog {

    public interface Run {
        void run(UnitOrderOption.MapClick click);
    }

    /**
     * @param wheelId the wheel leaf this mirrors, for its description (may be empty)
     * @param label   the drawn label, glyph included
     * @param scale   a value the row steps with the scroll wheel, or null
     */
    public record Entry(String wheelId, String label, int accent, boolean enabled, @Nullable OrderScales.Scale scale,
                        Run run, @Nullable Stepper choice) {
        public Entry(String wheelId, String label, int accent, boolean enabled, @Nullable OrderScales.Scale scale,
                     Run run) {
            this(wheelId, label, accent, enabled, scale, run, null);
        }
    }

    /** A non-numeric value a row steps with the scroll wheel (Alt for a second axis), shown on its right. */
    public interface Stepper {
        void step(int dir, boolean alt);

        String text();
    }

    public record Category(String id, String label, String glyph, int accent, List<Entry> entries) {}

    private MapOrderCatalog() {}

    public static List<Category> categories(int selectedCount, int attackTargetId) {
        List<Category> out = new ArrayList<>();
        add(out, "general", java.util.Arrays.asList(
                action(QuickCommandRegistry.ID_QUICK_FOLLOW, UnitOrderOption.Action.FOLLOW, selectedCount, attackTargetId),
                timed(QuickCommandRegistry.ID_QUICK_HOLD, UnitOrderOption.Action.HOLD, OrderScales.Scale.HOLD_POSITION,
                        selectedCount, attackTargetId),
                action(QuickCommandRegistry.ID_QUICK_MOVE, UnitOrderOption.Action.MOVE, selectedCount, attackTargetId),
                attackTargetId >= 0
                        ? action(QuickCommandRegistry.ID_QUICK_ATTACK, UnitOrderOption.Action.ATTACK_THAT,
                        selectedCount, attackTargetId) : null,
                action(QuickCommandRegistry.ID_QUICK_SUPPRESS, UnitOrderOption.Action.SUPPRESS_HERE, selectedCount,
                        attackTargetId),
                timed(QuickCommandRegistry.ID_QUICK_CEASE_FIRE, UnitOrderOption.Action.CEASE_FIRE,
                        OrderScales.Scale.CEASE_FIRE, selectedCount, attackTargetId),
                timed(QuickCommandRegistry.ID_QUICK_FREE_FIRE, UnitOrderOption.Action.FREE_FIRE,
                        OrderScales.Scale.FREE_FIRE, selectedCount, attackTargetId),
                action(QuickCommandRegistry.ID_SET_GUARD, UnitOrderOption.Action.SET_GUARD, selectedCount, attackTargetId),
                leaf(QuickCommandRegistry.ID_ESCORT, selectedCount > 0, null, c -> {
                    List<Integer> units = new ArrayList<>(MapMarkers.selected());
                    MarkerPick.arm("message.tacz_sewv.map.pick.escort",
                            m -> m.allegiance() != VehicleMarker.Allegiance.HOSTILE && !units.contains(m.driverId()),
                            false, (m, at) -> NetworkHandler.CHANNEL.sendToServer(new PacketEscort(units, m.vehicleId())));
                }),
                action(QuickCommandRegistry.ID_REACH_GUARD, UnitOrderOption.Action.REACH_GUARD, selectedCount,
                        attackTargetId)));
        add(out, "crew", List.of(
                quick(QuickCommandRegistry.ID_QUICK_BOARD, selectedCount, true),
                leaf(QuickCommandRegistry.ID_BOARD_PASSENGER, selectedCount > 0, null, c -> {
                    List<Integer> units = new ArrayList<>(MapMarkers.selected());
                    MarkerPick.arm("message.tacz_sewv.map.pick.board",
                            m -> m.allegiance() != VehicleMarker.Allegiance.HOSTILE && !m.kind().isInfantry(), false,
                            (m, at) -> NetworkHandler.CHANNEL.sendToServer(
                                    new PacketBoardVehicle(units, m.vehicleId(), true)));
                }),
                quick(QuickCommandRegistry.ID_QUICK_DISMOUNT, selectedCount, false),
                quick(QuickCommandRegistry.ID_QUICK_AUTO_DISMOUNT, selectedCount, false),
                action(QuickCommandRegistry.ID_BAIL_OUT, UnitOrderOption.Action.BAIL_OUT, selectedCount, attackTargetId),
                leaf(QuickCommandRegistry.ID_TOW, true, null, c -> MarkerPick.arm("message.tacz_sewv.tow.pick_victim",
                        m -> m.allegiance() == VehicleMarker.Allegiance.OWN && !m.kind().isInfantry(), true,
                        (victim, at) -> MarkerPick.arm("message.tacz_sewv.tow.pick_tower",
                                m -> m.allegiance() == VehicleMarker.Allegiance.OWN && !m.kind().isInfantry()
                                        && (victim == null || m.vehicleId() != victim.vehicleId()), false,
                                (tower, at2) -> NetworkHandler.CHANNEL.sendToServer(victim != null
                                        ? new PacketTowRecovery(victim.vehicleId(), tower.vehicleId())
                                        : new PacketTowRecovery(-1, tower.vehicleId(), at)))))));
        add(out, "land", List.of(
                action(QuickCommandRegistry.ID_QUICK_ENTRENCH, UnitOrderOption.Action.ENTRENCH_HERE, selectedCount,
                        attackTargetId),
                action(QuickCommandRegistry.ID_QUICK_ROUTE_FOB, UnitOrderOption.Action.ROUTE_TO_FOB, selectedCount,
                        attackTargetId),
                quick(QuickCommandRegistry.ID_QUICK_SCAVENGE, selectedCount, false),
                quick(QuickCommandRegistry.ID_QUICK_UNLOAD, selectedCount, false),
                chosen(QuickCommandRegistry.ID_QUICK_SEARCH_GEAR, selectedCount, roleStepper(
                        QuickCommandRegistry.ID_QUICK_SEARCH_GEAR), false),
                chosen(QuickCommandRegistry.ID_QUICK_SWAP_ROLE, selectedCount, roleStepper(
                        QuickCommandRegistry.ID_QUICK_SWAP_ROLE), false),
                chosen(QuickCommandRegistry.ID_QUICK_DEPLOY_EQUIPMENT, selectedCount,
                        stepper(QuickCommandRegistry.ID_QUICK_DEPLOY_EQUIPMENT,
                                () -> I18n.get(FieldChoice.manValueKey())), false),
                quick(QuickCommandRegistry.ID_QUICK_DEPLOY_SANDBAG, selectedCount, false),
                chosen(QuickCommandRegistry.ID_QUICK_MINEFIELD, selectedCount, new Stepper() {
                    @Override
                    public void step(int dir, boolean alt) {
                        if (alt) {
                            FieldChoice.stepShape(dir);
                        } else {
                            FieldChoice.step(QuickCommandRegistry.ID_QUICK_MINEFIELD, dir);
                        }
                    }

                    @Override
                    public String text() {
                        return FieldChoice.mineName() + " / " + FieldChoice.shapeName();
                    }
                }, true)));
        add(out, "air", List.of(
                scaled(action(QuickCommandRegistry.ID_QUICK_TAKEOFF, UnitOrderOption.Action.TAKEOFF, selectedCount,
                        attackTargetId), OrderScales.Scale.ALTITUDE),
                leaf(QuickCommandRegistry.ID_QUICK_RETRIM, selectedCount > 0, OrderScales.Scale.TRIM, c -> {
                    Set<Integer> drivers = MapMarkers.selected();
                    NetworkHandler.CHANNEL.sendToServer(new PacketHelicopterCommand(new ArrayList<>(drivers),
                            IHelicopterPilot.HELI_CMD_RETRIM, null, OrderScales.trimAltitude()));
                }),
                action(QuickCommandRegistry.ID_QUICK_LANDING, UnitOrderOption.Action.LAND_AIRPORT, selectedCount,
                        attackTargetId),
                leaf(QuickCommandRegistry.ID_QUICK_LAND_HELIPAD, selectedCount > 0, null, c -> {
                    Set<Integer> drivers = MapMarkers.selected();
                    NetworkHandler.CHANNEL.sendToServer(new PacketHelicopterCommand(new ArrayList<>(drivers),
                            IHelicopterPilot.HELI_CMD_LAND_HELIPAD, null, 0));
                }),
                action(QuickCommandRegistry.ID_QUICK_EMERGENCY_LAND, UnitOrderOption.Action.EMERGENCY_LAND, selectedCount,
                        attackTargetId),
                action(QuickCommandRegistry.ID_PARATROOP, UnitOrderOption.Action.PARATROOP, selectedCount,
                        attackTargetId),
                leaf(QuickCommandRegistry.ID_RAPPEL_CREW, selectedCount > 0, null, c ->
                        NetworkHandler.CHANNEL.sendToServer(new PacketRappelHelicopter(
                                new ArrayList<>(MapMarkers.selected())))),
                chosen(QuickCommandRegistry.ID_PLANE_ROLE, selectedCount,
                        stepper(QuickCommandRegistry.ID_PLANE_ROLE, FieldChoice::planeRoleName), false)));
        add(out, "procedures", List.of(
                scaled(action(QuickCommandRegistry.ID_QUICK_SEARCH, UnitOrderOption.Action.SAD_HERE, selectedCount,
                        attackTargetId), OrderScales.Scale.SEARCH),
                scaled(action(QuickCommandRegistry.ID_QUICK_PATROL, UnitOrderOption.Action.PATROL_HERE, selectedCount,
                        attackTargetId), OrderScales.Scale.PATROL),
                leaf(QuickCommandRegistry.ID_QUICK_COVER_HOLD, selectedCount > 0, OrderScales.Scale.HOLD, c -> {
                    Player player = Minecraft.getInstance().player;
                    if (player == null) return;
                    String id = QuickCommandRegistry.coverHoldId(OrderScales.get(OrderScales.Scale.HOLD));
                    NetworkHandler.CHANNEL.sendToServer(new PacketQuickCommand(id, new ArrayList<>(MapMarkers.selected()),
                            true, UnitOrderOption.mapPos(player, c.x(), c.y(), c.z())));
                }),
                quick(QuickCommandRegistry.ID_QUICK_EVAC, selectedCount, true),
                action(QuickCommandRegistry.ID_DISMISS, UnitOrderOption.Action.DISMISS, selectedCount, attackTargetId)));
        add(out, "platoon", List.of(
                leaf(QuickCommandRegistry.ID_PLATOON_JOIN, selectedCount > 0, null, c -> {
                    List<Integer> units = new ArrayList<>(MapMarkers.selected());
                    PlatoonJoin.Leader obvious = PlatoonJoin.obvious(units);
                    if (obvious != null) {
                        PlatoonJoin.send(units, obvious);
                        return;
                    }
                    // His icon may sit under others, so the click takes the commander nearest to it.
                    MarkerPick.arm("message.tacz_sewv.map.pick.commander", m -> false, true, (m, at) -> {
                        PlatoonJoin.Leader near = PlatoonJoin.nearest(at.getX(), at.getZ());
                        if (near != null) PlatoonJoin.send(units, near);
                    });
                }),
                leaf(QuickCommandRegistry.ID_PLATOON_EXIT, selectedCount > 0, null, c ->
                        NetworkHandler.CHANNEL.sendToServer(new PacketExitPlatoon(new ArrayList<>(MapMarkers.selected())))),
                withChoice(leaf(QuickCommandRegistry.ID_PLATOON_AUTO_ORDERS, selectedCount > 0, null, c ->
                        NetworkHandler.CHANNEL.sendToServer(
                                new PacketCommanderLevel(new ArrayList<>(MapMarkers.selected()),
                                        FieldChoice.commanderLevel()))),
                        stepper(QuickCommandRegistry.ID_PLATOON_AUTO_ORDERS, FieldChoice::commanderLevelName)),
                quick(QuickCommandRegistry.ID_PLATOON_GARRISON, selectedCount, false),
                quick(QuickCommandRegistry.ID_PLATOON_SORTIE, selectedCount, false),
                quick(QuickCommandRegistry.ID_PLATOON_RELEASE, selectedCount, false)));
        add(out, "formation", List.of(quick(QuickCommandRegistry.ID_AUTO_FORMATION, selectedCount, false)));
        add(out, "support", support());
        List<Entry> map = new ArrayList<>();
        map.add(mapAction(UnitOrderOption.Action.CRUISE, selectedCount, attackTargetId));
        map.add(mapAction(UnitOrderOption.Action.PREFERRED_PATHWAYS, selectedCount, attackTargetId));
        out.add(new Category("map", I18n.get("gui.tacz_sewv.map.cat.map"), "▦", 0x9AA7B4, map));
        return out;
    }

    /** Radio calls on the clicked point, then Signal, each half only when the player can use it. */
    private static List<Entry> support() {
        List<Entry> out = new ArrayList<>();
        Player player = Minecraft.getInstance().player;
        if (player == null) return out;
        if (HandheldRadioItem.canCall(player)) {
            out.add(withChoice(leaf(QuickCommandRegistry.ID_SUPPORT_AIR, true, null,
                    c -> radio(QuickCommandRegistry.supportAirId(FieldChoice.airMode()), c)),
                    stepper(QuickCommandRegistry.ID_SUPPORT_AIR, FieldChoice::airModeName)));
            out.add(leaf(QuickCommandRegistry.ID_SUPPORT_ARTILLERY, true, null,
                    c -> radio(QuickCommandRegistry.ID_SUPPORT_ARTILLERY, c)));
            out.add(withChoice(leaf(QuickCommandRegistry.ID_SUPPORT_MORTAR, true, null,
                    c -> radio(QuickCommandRegistry.ID_SUPPORT_MORTAR, c)), new Stepper() {
                        @Override
                        public void step(int dir, boolean alt) {
                            QuickCommandWheelScreen.stepSupportDelay(dir);
                        }

                        @Override
                        public String text() {
                            int d = QuickCommandWheelScreen.supportDelay();
                            return d <= 0 ? I18n.get("gui.tacz_sewv.support.delay.off")
                                    : I18n.get("gui.tacz_sewv.support.delay.seconds", d);
                        }
                    }));
        }
        if (!SignalRelayItem.findBound(player).isEmpty()) {
            for (WedgeEntry e : QuickCommandRegistry.SIGNAL_LEAVES) {
                if (!(e instanceof WedgeEntry.PipelineEntry p)) continue;
                out.add(leaf(p.pipelineId(), true, null, c -> NetworkHandler.CHANNEL.sendToServer(
                        new PacketQuickCommand(p.pipelineId(), List.of(), false, null))));
            }
        }
        return out;
    }

    private static void radio(String supportId, UnitOrderOption.MapClick c) {
        Player player = Minecraft.getInstance().player;
        RadioSettings.State settings = QuickCommandRegistry.supportSettings(supportId,
                QuickCommandWheelScreen.supportDelay());
        if (player == null || settings == null) return;
        NetworkHandler.CHANNEL.sendToServer(new PacketRadioCommand(settings,
                UnitOrderOption.mapPos(player, c.x(), c.y(), c.z())));
    }

    /** A quick order on the selection; {@code atClick} sends the clicked point too. */
    private static Entry quick(String wheelId, int selectedCount, boolean atClick) {
        return leaf(wheelId, selectedCount > 0, null, c -> {
            Player player = Minecraft.getInstance().player;
            if (player == null) return;
            NetworkHandler.CHANNEL.sendToServer(new PacketQuickCommand(wheelId, new ArrayList<>(MapMarkers.selected()),
                    true, atClick ? UnitOrderOption.mapPos(player, c.x(), c.y(), c.z()) : null));
        });
    }

    /** A wheel choice leaf: sends the id its current value resolves to. */
    private static Entry chosen(String wheelId, int selectedCount, Stepper choice, boolean atClick) {
        return withChoice(leaf(wheelId, selectedCount > 0, null, c -> {
            Player player = Minecraft.getInstance().player;
            if (player == null) return;
            NetworkHandler.CHANNEL.sendToServer(new PacketQuickCommand(RoleChoice.concreteId(wheelId),
                    new ArrayList<>(MapMarkers.selected()), true,
                    atClick ? UnitOrderOption.mapPos(player, c.x(), c.y(), c.z()) : null));
        }), choice);
    }

    private static Stepper stepper(String wheelId, java.util.function.Supplier<String> text) {
        return new Stepper() {
            @Override
            public void step(int dir, boolean alt) {
                FieldChoice.step(wheelId, dir);
            }

            @Override
            public String text() {
                return text.get();
            }
        };
    }

    private static Stepper roleStepper(String wheelId) {
        return new Stepper() {
            @Override
            public void step(int dir, boolean alt) {
                RoleChoice.step(wheelId, dir);
            }

            @Override
            public String text() {
                return I18n.get(RoleChoice.current(wheelId).labelKey());
            }
        };
    }

    private static Entry withChoice(Entry e, Stepper choice) {
        return new Entry(e.wheelId(), e.label(), e.accent(), e.enabled(), e.scale(), e.run(), choice);
    }

    /** The wheel's root Cancel, offered as a plain row of its own. */
    public static Entry cancel(int selectedCount) {
        return leaf(QuickCommandRegistry.ID_QUICK_CANCEL, selectedCount > 0, null, c ->
                NetworkHandler.CHANNEL.sendToServer(new PacketQuickCommand(QuickCommandRegistry.ID_QUICK_CANCEL,
                        new ArrayList<>(MapMarkers.selected()), true, null)));
    }

    /** Map orders run through the wheel's queue: bracketed when queue mode is on and the order queues. */
    public static void fire(Entry e, UnitOrderOption.MapClick c) {
        if (e.wheelId().isEmpty() || !OrderQueueClient.queueable(e.wheelId())) {
            e.run().run(c);
            return;
        }
        OrderQueueClient.begin(e.wheelId(), e.label(), new ArrayList<>(MapMarkers.selected()));
        e.run().run(c);
        OrderQueueClient.endOrAwaitPick();
    }

    private static void add(List<Category> out, String id, List<Entry> entries) {
        List<Entry> kept = new ArrayList<>();
        for (Entry e : entries) {
            if (e != null) kept.add(e);
        }
        if (kept.isEmpty()) return;
        String key = QuickCommandRegistry.LABEL_PREFIX + "cat." + id;
        WedgeEntry.CategoryEntry wheel = wheelCategory(key);
        String glyph = wheel != null ? wheel.icon() : "•";
        int accent = wheel != null ? wheel.accentRgb() : 0xFFFFFF;
        out.add(new Category(id, I18n.get(key), glyph, accent, kept));
    }

    @Nullable
    private static WedgeEntry.CategoryEntry wheelCategory(String labelKey) {
        for (WedgeEntry e : QuickCommandRegistry.rootWedges()) {
            if (e instanceof WedgeEntry.CategoryEntry c && c.labelKey().equals(labelKey)) return c;
        }
        return null;
    }

    private static Entry action(String wheelId, UnitOrderOption.Action action, int selectedCount, int attackTargetId) {
        WedgeEntry.PipelineEntry leaf = WheelUi.leaf(wheelId);
        int accent = leaf != null ? leaf.accentRgb() : 0xFFFFFF;
        String label = I18n.get(UnitOrderOption.labelKey(action), selectedCount);
        return new Entry(wheelId, label, accent, UnitOrderOption.active(action, selectedCount, attackTargetId), null,
                c -> UnitOrderOption.perform(action, c));
    }

    /** An order with a time scale: 0 keeps SEM's own order packet, a time goes as the timed quick order. */
    private static Entry timed(String wheelId, UnitOrderOption.Action action, OrderScales.Scale scale,
                               int selectedCount, int attackTargetId) {
        Entry plain = action(wheelId, action, selectedCount, attackTargetId);
        return new Entry(plain.wheelId(), plain.label(), plain.accent(), plain.enabled(), scale,
                c -> {
                    int seconds = OrderScales.get(scale);
                    if (seconds <= 0) {
                        plain.run().run(c);
                        return;
                    }
                    NetworkHandler.CHANNEL.sendToServer(new PacketQuickCommand(QuickCommandRegistry.timedId(wheelId, seconds),
                            new ArrayList<>(MapMarkers.selected()), true, null));
                });
    }

    private static Entry mapAction(UnitOrderOption.Action action, int selectedCount, int attackTargetId) {
        // Cruise queues under an id of its own (the server holds unknown ids until skipped); pathways are no order.
        String id = action == UnitOrderOption.Action.CRUISE ? "map_cruise" : "";
        return new Entry(id, I18n.get(UnitOrderOption.labelKey(action), selectedCount), 0x9AA7B4,
                UnitOrderOption.active(action, selectedCount, attackTargetId), null,
                c -> UnitOrderOption.perform(action, c));
    }

    private static Entry scaled(Entry e, OrderScales.Scale scale) {
        return new Entry(e.wheelId(), e.label(), e.accent(), e.enabled(), scale, e.run());
    }

    private static Entry leaf(String wheelId, boolean enabled, @Nullable OrderScales.Scale scale, Run run) {
        WedgeEntry.PipelineEntry leaf = WheelUi.leaf(wheelId);
        String glyph = leaf != null ? leaf.icon() : "•";
        int accent = leaf != null ? leaf.accentRgb() : 0xFFFFFF;
        return new Entry(wheelId, glyph + " " + I18n.get(QuickCommandRegistry.labelKey(wheelId)), accent, enabled, scale,
                run);
    }
}
