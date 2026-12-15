package com.neoalive.tacz_sewv.client;

import net.minecraft.client.Minecraft;

import com.neoalive.tacz_sewv.client.gui.ShipHelipadScreen;
import com.neoalive.tacz_sewv.network.PacketOpenShipHelipadGui;

/** Physical-client stub so common code never touches a Screen class (mirrors {@link HelipadClient}). */
public final class ShipHelipadClient {

    private ShipHelipadClient() {}

    public static void open(PacketOpenShipHelipadGui.Snapshot snap) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.screen instanceof ShipHelipadScreen open && open.shipId() == snap.shipId()) {
            open.update(snap);
            return;
        }
        if (mc.screen != null) return; // a refresh for a panel that was closed meanwhile
        mc.setScreen(new ShipHelipadScreen(snap));
    }
}
