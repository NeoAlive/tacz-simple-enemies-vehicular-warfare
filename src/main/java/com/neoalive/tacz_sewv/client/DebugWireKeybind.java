package com.neoalive.tacz_sewv.client;

import com.mojang.blaze3d.platform.InputConstants;
import net.minecraft.ChatFormatting;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.settings.KeyConflictContext;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.network.PacketDistributor;

import com.neoalive.tacz_sewv.TaczSewv;
import com.neoalive.tacz_sewv.network.NetworkHandler;
import com.neoalive.tacz_sewv.network.PacketWireDebugToggle;

/**
 * Session toggle for FOB / CombatantIndex wireframes. Unbound by default (bind F in Controls).
 * Tick-polled so SuperbWarfare seat input cancel cannot eat it.
 */
@Mod.EventBusSubscriber(modid = TaczSewv.MODID, value = Dist.CLIENT)
public final class DebugWireKeybind {

    private static final String CATEGORY = "key.categories." + TaczSewv.MODID;

    public static final KeyMapping TOGGLE_WIRE_DEBUG = new KeyMapping(
            "key." + TaczSewv.MODID + ".toggle_wire_debug",
            KeyConflictContext.IN_GAME,
            InputConstants.Type.KEYSYM,
            InputConstants.UNKNOWN.getValue(),
            CATEGORY);

    private DebugWireKeybind() {}

    @SubscribeEvent
    public static void onClientTick(TickEvent.ClientTickEvent event) {
        if (event.phase != TickEvent.Phase.END) return;

        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null || mc.level == null) return;

        boolean pressed = false;
        while (TOGGLE_WIRE_DEBUG.consumeClick()) {
            pressed = true;
        }
        if (!pressed) return;

        boolean next = !WireDebugClient.wantEnabled();
        WireDebugClient.setWantEnabled(next);
        NetworkHandler.CHANNEL.send(PacketDistributor.SERVER.noArg(), new PacketWireDebugToggle(next));
        mc.player.displayClientMessage(
                Component.translatable(next
                                ? "message.tacz_sewv.wire_debug.on"
                                : "message.tacz_sewv.wire_debug.off")
                        .withStyle(ChatFormatting.GRAY),
                true);
    }
}
