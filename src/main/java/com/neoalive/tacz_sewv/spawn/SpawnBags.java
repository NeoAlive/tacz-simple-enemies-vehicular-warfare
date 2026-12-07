package com.neoalive.tacz_sewv.spawn;

import java.util.HashMap;
import java.util.Map;

import net.minecraftforge.event.server.ServerStoppedEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

import com.neoalive.tacz_sewv.TaczSewv;
import com.neoalive.tacz_sewv.util.VehicleTags;
import com.neoalive.tacz_sewv.util.WorldVehiclePools;

/**
 * One {@link ShuffleBag} per faction pool, shared by {@code /sewv spawn} and every event. Transient:
 * a restart opens a fresh cycle. Server thread only.
 */
@Mod.EventBusSubscriber(modid = TaczSewv.MODID)
public final class SpawnBags {

    private record Key(TankSpawner.TankFaction faction, WorldVehiclePools.Category category,
                       @javax.annotation.Nullable VehicleTags.Tag role) {}

    private static final Map<Key, ShuffleBag<String>> BAGS = new HashMap<>();

    private SpawnBags() {}

    public static ShuffleBag<String> of(TankSpawner.TankFaction faction, WorldVehiclePools.Category category) {
        return of(faction, category, null);
    }

    /** A role pick deals from its own bag, so it never reshuffles the pool's main cycle. */
    public static ShuffleBag<String> of(TankSpawner.TankFaction faction, WorldVehiclePools.Category category,
                                        @javax.annotation.Nullable VehicleTags.Tag role) {
        return BAGS.computeIfAbsent(new Key(faction, category, role), k -> new ShuffleBag<>());
    }

    @SubscribeEvent
    public static void onServerStopped(ServerStoppedEvent event) {
        BAGS.clear();
    }
}
