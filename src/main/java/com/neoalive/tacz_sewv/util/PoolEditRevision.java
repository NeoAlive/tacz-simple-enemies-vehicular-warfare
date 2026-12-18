package com.neoalive.tacz_sewv.util;

import java.util.Map;
import java.util.WeakHashMap;

import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;

public final class PoolEditRevision {

    private static final Map<MinecraftServer, Long> LOCAL = new WeakHashMap<>();
    private static long shared;
    private static long sequence;

    private PoolEditRevision() {}

    public static synchronized long current(ServerPlayer player, boolean global) {
        return global ? shared : Math.max(shared, LOCAL.getOrDefault(player.server, 0L));
    }

    public static boolean matches(ServerPlayer player, boolean global, long revision) {
        if (current(player, global) == revision) return true;
        player.displayClientMessage(Component.translatable("message.tacz_sewv.pool.edit_stale"), true);
        return false;
    }

    public static synchronized void changed(ServerPlayer player, boolean global) {
        if (global) globalChanged();
        else LOCAL.put(player.server, ++sequence);
    }

    static synchronized void globalChanged() {
        shared = ++sequence;
    }
}
