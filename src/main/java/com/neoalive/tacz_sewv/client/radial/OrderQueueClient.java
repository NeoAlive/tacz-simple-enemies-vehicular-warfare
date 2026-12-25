package com.neoalive.tacz_sewv.client.radial;

import java.util.List;

import net.nekoyuni.SimpleEnemyMod.client.gui.overlay.CommanderOverlayRenderer;

import com.neoalive.tacz_sewv.client.ClientEvents;
import com.neoalive.tacz_sewv.command.quick.QuickCommandRegistry;
import com.neoalive.tacz_sewv.network.NetworkHandler;
import com.neoalive.tacz_sewv.network.PacketOrderQueue;

/**
 * Client half of the Quick Wheel order queue: the Tab toggle, the server-synced list, and the
 * BEGIN/END brackets around a queued order's packets (server side: {@code OrderQueue}).
 */
public final class OrderQueueClient {

    private static boolean mode;
    private static long toggledAtMs;
    private static boolean pickPending;
    private static List<String> labels = List.of();

    private OrderQueueClient() {}

    public static boolean isOn() {
        return mode;
    }

    /** Wall-clock time of the last toggle, for the ON/OFF flash. */
    public static long toggledAtMs() {
        return toggledAtMs;
    }

    public static List<String> labels() {
        return labels;
    }

    public static void setLabels(List<String> fromServer) {
        labels = fromServer;
    }

    /** Tab. Turning queue mode off drops everything queued. */
    public static void toggle() {
        mode = !mode;
        toggledAtMs = System.currentTimeMillis();
        if (!mode) {
            pickPending = false;
            labels = List.of();
            NetworkHandler.CHANNEL.sendToServer(new PacketOrderQueue(PacketOrderQueue.CLEAR));
        }
    }

    public static void skip() {
        NetworkHandler.CHANNEL.sendToServer(new PacketOrderQueue(PacketOrderQueue.SKIP));
    }

    /**
     * Orders that act on the player or toggle state rather than direct units fire immediately even
     * in queue mode.
     */
    public static boolean queueable(String pipelineId) {
        if (QuickCommandRegistry.isSelectLeaf(pipelineId)) return false;
        // Signal acts on what the radars see now; replayed later it would name stale contacts.
        if (QuickCommandRegistry.isSignalLeaf(pipelineId)) return false;
        // Airplane Mode is a setting, not an order.
        if (QuickCommandRegistry.isPlaneRole(pipelineId)) return false;
        // Ship toggles act on the ship as it is now.
        if (QuickCommandRegistry.isSurfaceLeaf(pipelineId)) return false;
        return switch (pipelineId) {
            case QuickCommandRegistry.ID_QUICK_CANCEL,
                 QuickCommandRegistry.ID_BOARD_QUEUED,
                 QuickCommandRegistry.ID_PLATOON_JOIN,
                 // A standing setting on the group, not an order.
                 QuickCommandRegistry.ID_AUTO_FORMATION,
                 QuickCommandRegistry.ID_QUICK_STANCE,
                 QuickCommandRegistry.ID_QUICK_AUTO_DISMOUNT,
                 QuickCommandRegistry.ID_PLATOON_EXIT,
                 QuickCommandRegistry.ID_PLATOON_AUTO_ORDERS,
                 QuickCommandRegistry.ID_PLATOON_GARRISON,
                 QuickCommandRegistry.ID_PLATOON_SORTIE,
                 QuickCommandRegistry.ID_PLATOON_RELEASE,
                 QuickCommandRegistry.ID_REVIVE_CALL,
                 QuickCommandRegistry.ID_RAPPEL_SELF,
                 QuickCommandRegistry.ID_RAPPEL_CREW,
                 // Names two hulls, no units: nothing to hold for later.
                 QuickCommandRegistry.ID_TOW,
                 // A crosshair shot fired now; replaying it later would aim wherever the view went.
                 QuickCommandRegistry.ID_SUPPORT_AIR,
                 QuickCommandRegistry.ID_SUPPORT_AIR_AUTO,
                 QuickCommandRegistry.ID_SUPPORT_CARPET_BOMB,
                 QuickCommandRegistry.ID_SUPPORT_AGM,
                 QuickCommandRegistry.ID_SUPPORT_CANNON,
                 QuickCommandRegistry.ID_SUPPORT_ARTILLERY,
                 QuickCommandRegistry.ID_SUPPORT_MORTAR -> false;
            default -> mode;
        };
    }

    public static void begin(String pipelineId, String label, List<Integer> units) {
        NetworkHandler.CHANNEL.sendToServer(
                new PacketOrderQueue(PacketOrderQueue.BEGIN, pipelineId, label, units));
    }

    /**
     * Close the bracket — unless the order armed a pick whose packets are sent on the pick click
     * (SEM's Move To / Attack That, or our Escort / Set Guard); then the bracket stays open until
     * the pick resolves. A cancelled pick sends nothing, and an empty bracket queues nothing.
     */
    public static void endOrAwaitPick() {
        if (picking()) {
            pickPending = true;
        } else {
            end();
        }
    }

    private static boolean picking() {
        return CommanderOverlayRenderer.isSelectingPosition || CommanderOverlayRenderer.isSelectingTarget
                || ClientEvents.hasPendingOrderPick()
                // Map plots send on confirm. Neither names a Xaero type, so this is safe without the map.
                || com.neoalive.tacz_sewv.client.xaero.CruisePlot.armed()
                || com.neoalive.tacz_sewv.client.xaero.GuardPlot.armed()
                || com.neoalive.tacz_sewv.client.xaero.MarkerPick.armed();
    }

    private static void end() {
        NetworkHandler.CHANNEL.sendToServer(new PacketOrderQueue(PacketOrderQueue.END));
    }

    /** Client tick: SEM sends the pick's orders and clears its flag in the same click. */
    public static void tick() {
        if (pickPending && !picking()) {
            pickPending = false;
            end();
        }
    }
}
