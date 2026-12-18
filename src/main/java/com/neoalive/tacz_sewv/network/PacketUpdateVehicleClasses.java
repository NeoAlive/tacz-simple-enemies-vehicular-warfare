package com.neoalive.tacz_sewv.network;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;

import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraftforge.network.NetworkEvent;

import com.neoalive.tacz_sewv.spawn.TankSpawner.TankFaction;
import com.neoalive.tacz_sewv.util.GlobalPools;
import com.neoalive.tacz_sewv.util.PoolEditRevision;
import com.neoalive.tacz_sewv.util.PoolEditorAccess;
import com.neoalive.tacz_sewv.util.PoolEntries;
import com.neoalive.tacz_sewv.util.WorldVehicleClasses;
import com.neoalive.tacz_sewv.util.WorldVehicleClasses.CueKind;

/** Client → server: replace world vehicle classes / armor with the misc-editor snapshot. */
public class PacketUpdateVehicleClasses {

    private final boolean global;
    private final long revision;

    private final Map<CueKind, List<String>> cues;
    private final Map<TankFaction, List<String>> armor;

    public PacketUpdateVehicleClasses(boolean global, long revision, Map<CueKind, List<String>> cues,
                                      Map<TankFaction, List<String>> armor) {
        this.global = global;
        this.revision = revision;
        this.cues = cues;
        this.armor = armor;
    }

    public PacketUpdateVehicleClasses(FriendlyByteBuf buf) {
        this.global = buf.readBoolean();
        this.revision = buf.readVarLong();
        this.cues = new EnumMap<>(CueKind.class);
        for (CueKind kind : CueKind.values()) {
            this.cues.put(kind, PacketOpenPoolEditor.readStringList(buf));
        }
        this.armor = new EnumMap<>(TankFaction.class);
        for (TankFaction faction : TankFaction.values()) {
            this.armor.put(faction, PacketOpenPoolEditor.readStringList(buf));
        }
    }

    public void encode(FriendlyByteBuf buf) {
        buf.writeBoolean(this.global);
        buf.writeVarLong(this.revision);
        for (CueKind kind : CueKind.values()) {
            PacketOpenPoolEditor.writeStringList(buf, this.cues.get(kind));
        }
        for (TankFaction faction : TankFaction.values()) {
            PacketOpenPoolEditor.writeStringList(buf, this.armor.get(faction));
        }
    }

    public void handle(Supplier<NetworkEvent.Context> ctx) {
        ctx.get().enqueueWork(() -> {
            ServerPlayer player = ctx.get().getSender();
            if (player == null || !PoolEditorAccess.mayEdit(player)) return;
            if (!PoolEditRevision.matches(player, this.global, this.revision)) return;

            if (this.global) {
                if (!GlobalPools.edit(player, data -> apply(data.misc(), null))) return;
            } else {
                apply(WorldVehicleClasses.get(player.serverLevel()), GlobalPools.get().misc());
            }
            PoolEditRevision.changed(player, this.global);
            player.displayClientMessage(Component.translatable("message.tacz_sewv.misc.saved"), true);
        });
        ctx.get().setPacketHandled(true);
    }

    private void apply(WorldVehicleClasses data, WorldVehicleClasses locked) {
        for (CueKind kind : CueKind.values()) {
            List<String> edited = dedupe(this.cues.get(kind));
            data.setCues(kind, locked == null ? edited : PoolEntries.saveLocal(locked.listCues(kind), data.listCues(kind), edited));
        }
        for (TankFaction faction : TankFaction.values()) {
            List<String> edited = dedupe(this.armor.get(faction));
            data.setArmor(faction, locked == null ? edited : PoolEntries.saveLocal(locked.listArmor(faction), data.listArmor(faction), edited));
        }
    }

    private static List<String> dedupe(List<String> raw) {
        List<String> cleaned = new ArrayList<>();
        if (raw == null) return cleaned;
        for (String id : raw) {
            if (id == null || id.isBlank()) continue;
            if (!cleaned.contains(id)) cleaned.add(id);
        }
        return cleaned;
    }
}
