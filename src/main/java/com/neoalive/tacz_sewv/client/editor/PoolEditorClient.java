package com.neoalive.tacz_sewv.client.editor;

import java.util.List;
import java.util.Map;

import net.minecraft.client.Minecraft;

import com.neoalive.tacz_sewv.client.gui.PoolEditorScreen;
import com.neoalive.tacz_sewv.spawn.TankSpawner.TankFaction;
import com.neoalive.tacz_sewv.util.WorldVehiclePools.Category;

/**
 * Physical-client stub for the pool-editor packet.
 * Isolates {@link PoolEditorScreen} (and its {@code Screen} supertype) from the common
 * class {@code PacketOpenPoolEditor}, which is loaded on the dedicated server.
 */
public final class PoolEditorClient {

    private PoolEditorClient() {}

    public static void openScreen(boolean global, long revision, Map<TankFaction, Map<Category, List<String>>> locked,
                                  Map<TankFaction, Map<Category, List<String>>> pools,
                                  Map<TankFaction, Map<Category, List<String>>> defaults,
                                  List<String> catalog, Map<String, Integer> tags, Map<String, int[]> roles, Map<String, int[]> lockedRoles,
                                  Map<String, Map<TankFaction, Map<Category, List<String>>>> presets) {
        Minecraft.getInstance().setScreen(new PoolEditorScreen(global, revision, locked, pools, defaults, catalog, tags, roles, lockedRoles, presets));
    }
}
