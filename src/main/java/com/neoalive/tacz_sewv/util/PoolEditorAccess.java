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

import com.neoalive.tacz_sewv.network.NetworkHandler;
import com.neoalive.tacz_sewv.network.PacketOpenPoolEditor;
import com.neoalive.tacz_sewv.spawn.TankSpawner.TankFaction;
import com.neoalive.tacz_sewv.util.WorldVehiclePools.Category;

/** Shared open path for the op-only pool clipboard and {@code /sewv pool}. */
public final class PoolEditorAccess {

    private PoolEditorAccess() {}

    public static boolean mayEdit(ServerPlayer player) {
        return player.hasPermissions(2);
    }

    public static int open(ServerPlayer player) {
        if (!mayEdit(player)) {
            player.displayClientMessage(Component.translatable("message.tacz_sewv.pool.denied"), true);
            return 0;
        }
        WorldVehiclePools data = WorldVehiclePools.get(player.serverLevel());
        Map<TankFaction, Map<Category, List<String>>> snapshot = new EnumMap<>(TankFaction.class);
        Map<TankFaction, Map<Category, List<String>>> defaults = new EnumMap<>(TankFaction.class);
        for (TankFaction faction : TankFaction.values()) {
            Map<Category, List<String>> byCat = new EnumMap<>(Category.class);
            Map<Category, List<String>> defCat = new EnumMap<>(Category.class);
            for (Category cat : Category.values()) {
                byCat.put(cat, new ArrayList<>(data.list(faction, cat)));
                defCat.put(cat, new ArrayList<>(WorldVehiclePools.builtInDefaults(faction, cat)));
            }
            snapshot.put(faction, byCat);
            defaults.put(faction, defCat);
        }
        List<String> catalog = catalog();
        // Everything the editor can show: the catalog, every pool, the defaults and the pack presets.
        Set<String> indexed = new LinkedHashSet<>(catalog);
        for (TankFaction faction : TankFaction.values()) {
            for (Category cat : Category.values()) {
                if (cat.isItemPool()) continue;
                indexed.addAll(snapshot.get(faction).get(cat));
                indexed.addAll(defaults.get(faction).get(cat));
            }
        }
        for (VehiclePackPresets.Pack pack : VehiclePackPresets.packs()) {
            indexed.addAll(VehiclePackPresets.allIds(pack));
        }
        NetworkHandler.CHANNEL.send(
                PacketDistributor.PLAYER.with(() -> player),
                new PacketOpenPoolEditor(snapshot, defaults, catalog,
                        VehicleIndex.tags(player.serverLevel(), indexed), data.roleOverrides()));
        return 1;
    }

    /** Registry ids for pool autocomplete — see {@link VehiclePoolCatalogSource}. */
    public static List<String> catalog() {
        return VehiclePoolCatalogSource.scan();
    }
}
