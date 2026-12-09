package com.neoalive.tacz_sewv.client.xaero;

import java.util.function.Predicate;

import javax.annotation.Nullable;

import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;

import com.neoalive.tacz_sewv.map.VehicleMarker;

/**
 * A map order that waits for a click on a marker (board onto, escort, tow, join platoon). Left click on an
 * accepted marker completes it; with {@code pointOk} a click anywhere else completes it with no marker and
 * the server picks what is nearest the point. Right click or Esc cancels. Counted as a pending pick by
 * the order queue, so a queued order is captured only once the pick lands.
 */
public final class MarkerPick {

    public interface Done {
        void picked(@Nullable VehicleMarker marker, BlockPos at);
    }

    private static boolean armed;
    private static String hintKey = "";
    private static Predicate<VehicleMarker> accept = m -> false;
    private static boolean pointOk;
    private static Done done = (m, at) -> {};

    private MarkerPick() {}

    public static void arm(String hint, Predicate<VehicleMarker> accepts, boolean allowPoint, Done onPick) {
        CruisePlot.cancel();
        GuardPlot.cancel();
        PathwayPlot.cancel();
        armed = true;
        hintKey = hint;
        accept = accepts;
        pointOk = allowPoint;
        done = onPick;
        hint(hint, ChatFormatting.GREEN);
    }

    public static boolean armed() {
        return armed;
    }

    public static String hintKey() {
        return hintKey;
    }

    public static void cancel() {
        armed = false;
    }

    /** A map click while armed. Always consumed. */
    public static void click(int button, @Nullable VehicleMarker hovered, BlockPos at) {
        if (button != 0) {
            cancel();
            hint("message.tacz_sewv.map.pick.cancelled", ChatFormatting.GRAY);
            return;
        }
        VehicleMarker m = hovered != null && accept.test(hovered) ? hovered : null;
        if (m == null && !pointOk) {
            hint("message.tacz_sewv.map.pick.need_marker", ChatFormatting.GRAY);
            return;
        }
        Done d = done;
        armed = false;
        // A chained pick (tow: victim, then tower) re-arms from inside this call.
        d.picked(m, at);
    }

    private static void hint(String key, ChatFormatting style) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.player != null) mc.player.displayClientMessage(Component.translatable(key).withStyle(style), true);
    }
}
