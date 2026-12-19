package com.neoalive.tacz_sewv.util;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraftforge.network.PacketDistributor;

import com.neoalive.tacz_sewv.loadout.LoadoutLayer;
import com.neoalive.tacz_sewv.loadout.LoadoutManager;
import com.neoalive.tacz_sewv.network.NetworkHandler;
import com.neoalive.tacz_sewv.network.PacketMinePool;
import com.neoalive.tacz_sewv.network.PacketOpenPoolEditor;
import com.neoalive.tacz_sewv.spawn.TankSpawner.TankFaction;
import com.neoalive.tacz_sewv.util.WorldVehiclePools.Category;

/** Shared open path for the op-only pool clipboard and {@code /sewv pool}. */
public final class PoolEditorAccess {

    private PoolEditorAccess() {}

    public static boolean mayEdit(ServerPlayer player) {
        return player.hasPermissions(2);
    }

    public static void resetAll(ServerPlayer player, boolean global) {
        if (!mayEdit(player)) return;
        if (global) {
            if (GlobalPools.edit(player, GlobalPools.Data::resetToDefaults)) finishReset(player, true);
            return;
        }
        LoadoutLayer loadouts = LoadoutLayer.get(player.server);
        if (loadouts == null) return;

        WorldVehiclePools.get(player.serverLevel()).clear();
        WorldVehicleClasses.get(player.serverLevel()).clear();
        loadouts.clear();
        finishReset(player, false);
    }

    private static void finishReset(ServerPlayer player, boolean global) {
        PoolEditRevision.changed(player, global);
        boolean applied = LoadoutManager.reapply(player.server);
        for (ServerPlayer online : player.server.getPlayerList().getPlayers()) {
            PacketMinePool.sendTo(online);
        }
        player.displayClientMessage(Component.translatable(global
                ? (applied ? "message.tacz_sewv.pool.global_reset" : "message.tacz_sewv.pool.global_reset_pending")
                : (applied ? "message.tacz_sewv.pool.local_cleared" : "message.tacz_sewv.pool.local_cleared_pending")), true);
    }

    public static int open(ServerPlayer player) {
        return open(player, false);
    }

    public static int open(ServerPlayer player, boolean global) {
        if (!mayEdit(player)) {
            player.displayClientMessage(Component.translatable("message.tacz_sewv.pool.denied"), true);
            return 0;
        }
        WorldVehiclePools shared = GlobalPools.get().vehicles();
        WorldVehiclePools data = global ? shared : WorldVehiclePools.get(player.serverLevel());
        Map<TankFaction, Map<Category, List<String>>> locked = new EnumMap<>(TankFaction.class);
        Map<TankFaction, Map<Category, List<String>>> snapshot = new EnumMap<>(TankFaction.class);
        Map<TankFaction, Map<Category, List<String>>> defaults = new EnumMap<>(TankFaction.class);
        for (TankFaction faction : TankFaction.values()) {
            Map<Category, List<String>> byCat = new EnumMap<>(Category.class);
            Map<Category, List<String>> lockedCat = new EnumMap<>(Category.class);
            Map<Category, List<String>> defCat = new EnumMap<>(Category.class);
            for (Category cat : Category.values()) {
                byCat.put(cat, new ArrayList<>(data.list(faction, cat)));
                lockedCat.put(cat, global ? List.of() : new ArrayList<>(shared.list(faction, cat)));
                defCat.put(cat, global ? WorldVehiclePools.builtInDefaults(faction, cat) : List.of());
            }
            snapshot.put(faction, byCat);
            defaults.put(faction, defCat);
            locked.put(faction, lockedCat);
        }
        List<String> catalog = catalog();
        // Everything the editor can show: the catalog, every pool, the defaults and the pack presets.
        Set<String> indexed = new LinkedHashSet<>(catalog);
        for (TankFaction faction : TankFaction.values()) {
            for (Category cat : Category.values()) {
                if (cat.isItemPool()) continue;
                indexed.addAll(snapshot.get(faction).get(cat));
                indexed.addAll(defaults.get(faction).get(cat));
                indexed.addAll(locked.get(faction).get(cat));
            }
        }
        for (VehiclePackPresets.Pack pack : VehiclePackPresets.packs()) {
            indexed.addAll(VehiclePackPresets.allIds(pack));
        }
        var presets = DatapackVehiclePresets.active();
        for (var preset : presets.values()) {
            preset.values().forEach(categories -> categories.forEach((category, ids) -> {
                if (!category.isItemPool()) indexed.addAll(ids);
            }));
        }
        NetworkHandler.CHANNEL.send(
                PacketDistributor.PLAYER.with(() -> player),
                new PacketOpenPoolEditor(global, PoolEditRevision.current(player, global), locked, snapshot, defaults, catalog,
                        VehicleIndex.tags(player.serverLevel(), indexed), data.roleOverrides(),
                        global ? Map.of() : shared.roleOverrides(), presets));
        return 1;
    }

    /** Registry ids for pool autocomplete — see {@link VehiclePoolCatalogSource}. */
    public static List<String> catalog() {
        return VehiclePoolCatalogSource.scan();
    }
}
