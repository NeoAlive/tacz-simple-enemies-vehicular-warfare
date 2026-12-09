package com.neoalive.tacz_sewv.client;

import java.util.List;

import javax.annotation.Nullable;

import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;

import com.neoalive.tacz_sewv.network.PacketWireDebugState;
import com.neoalive.tacz_sewv.network.PacketWireDebugState.Combatant;
import com.neoalive.tacz_sewv.network.PacketWireDebugState.FobEntry;
import com.neoalive.tacz_sewv.network.PacketWireDebugState.Status;

/**
 * Client cache for the wireframe debug overlay. Stale after 2 s without a heartbeat.
 */
public final class WireDebugClient {

    private static final long STALE_MS = 2000L;

    private static volatile boolean wantEnabled;
    @Nullable private static List<FobEntry> fobs = List.of();
    @Nullable private static List<Combatant> combatants = List.of();
    private static List<PacketWireDebugState.Formation> formations = List.of();
    private static long receivedAtMs;

    private WireDebugClient() {}

    public static boolean wantEnabled() {
        return wantEnabled;
    }

    /** Optimistic local flip before the server answers. */
    public static void setWantEnabled(boolean enabled) {
        wantEnabled = enabled;
        if (!enabled) {
            fobs = List.of();
            combatants = List.of();
            formations = List.of();
            receivedAtMs = 0L;
        }
    }

    public static void apply(Status status, List<FobEntry> nextFobs, List<Combatant> nextCombatants,
                             List<PacketWireDebugState.Formation> nextFormations) {
        Minecraft mc = Minecraft.getInstance();
        if (status == Status.REFUSED) {
            wantEnabled = false;
            fobs = List.of();
            combatants = List.of();
            formations = List.of();
            receivedAtMs = 0L;
            if (mc.player != null) {
                mc.player.displayClientMessage(
                        Component.translatable("message.tacz_sewv.wire_debug.refused")
                                .withStyle(ChatFormatting.RED),
                        true);
            }
            return;
        }
        if (status == Status.CLEAR) {
            fobs = List.of();
            combatants = List.of();
            formations = List.of();
            receivedAtMs = 0L;
            return;
        }
        fobs = nextFobs;
        combatants = nextCombatants;
        formations = nextFormations;
        receivedAtMs = System.currentTimeMillis();
    }

    public static boolean hasLive() {
        return wantEnabled && receivedAtMs != 0L
                && System.currentTimeMillis() - receivedAtMs <= STALE_MS;
    }

    public static List<FobEntry> fobs() {
        return fobs == null ? List.of() : fobs;
    }

    public static List<Combatant> combatants() {
        return combatants == null ? List.of() : combatants;
    }

    public static List<PacketWireDebugState.Formation> formations() {
        return formations;
    }

    public static void clearAll() {
        wantEnabled = false;
        fobs = List.of();
        combatants = List.of();
        formations = List.of();
        receivedAtMs = 0L;
    }
}
