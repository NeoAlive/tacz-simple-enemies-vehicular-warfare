package com.neoalive.tacz_sewv.client;

import java.util.HashMap;
import java.util.Map;

import net.minecraft.client.Minecraft;

import com.neoalive.tacz_sewv.client.gui.config.ConfigHomeScreen;
import com.neoalive.tacz_sewv.client.gui.config.ConfigSession;
import com.neoalive.tacz_sewv.config.ConfigRegistry;
import com.neoalive.tacz_sewv.config.ConfigScope;
import com.neoalive.tacz_sewv.config.ConfigWireCodec;
import com.neoalive.tacz_sewv.network.NetworkHandler;
import com.neoalive.tacz_sewv.network.PacketOpenConfigUI;
import com.neoalive.tacz_sewv.network.PacketRequestConfigUI;

public final class ConfigUIClient {

    private ConfigUIClient() {}

    public static void requestOpen() {
        if (Minecraft.getInstance().player != null) {
            NetworkHandler.CHANNEL.sendToServer(new PacketRequestConfigUI());
        }
    }

    public static void open(PacketOpenConfigUI packet) {
        Map<Integer, String> client = new HashMap<>();
        for (var entry : ConfigRegistry.forScope(ConfigScope.CLIENT)) client.put(entry.index, entry.draftString());
        Minecraft.getInstance().setScreen(new ConfigHomeScreen(new ConfigSession(packet, client, drafts(packet.values()),
                drafts(packet.pack()))));
    }

    private static Map<Integer, String> drafts(Map<Integer, Object> snapshot) {
        Map<Integer, String> drafts = new HashMap<>();
        snapshot.forEach((id, value) -> drafts.put(id, ConfigWireCodec.snapshotToDraft(value)));
        return drafts;
    }
}
