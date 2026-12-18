package com.neoalive.tacz_sewv.network;

import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;

import net.minecraft.network.FriendlyByteBuf;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.fml.DistExecutor;
import net.minecraftforge.network.NetworkEvent;

import com.neoalive.tacz_sewv.client.editor.MiscEditorClient;
import com.neoalive.tacz_sewv.spawn.TankSpawner.TankFaction;
import com.neoalive.tacz_sewv.util.WorldVehicleClasses.CueKind;

/**
 * Server → client: open the misc cue/armor editor.
 * <p>
 * The armor add-catalog is <em>not</em> on the wire — the client builds it from
 * {@code ForgeRegistries.ITEMS}. Shipping every registered {@code ArmorItem} id hit the shared
 * 512-entry string-list cap on large packs ({@code string list size out of range: 3586}).
 */
public class PacketOpenMiscEditor {

    private final boolean global;
    private final long revision;
    private final Map<CueKind, List<String>> lockedCues;
    private final Map<TankFaction, List<String>> lockedArmor;
    private final Map<CueKind, List<String>> cues;
    private final Map<CueKind, List<String>> cueDefaults;
    private final Map<TankFaction, List<String>> armor;
    private final Map<TankFaction, List<String>> armorDefaults;

    public PacketOpenMiscEditor(boolean global, long revision, Map<CueKind, List<String>> lockedCues,
                                Map<TankFaction, List<String>> lockedArmor, Map<CueKind, List<String>> cues,
                                Map<CueKind, List<String>> cueDefaults,
                                Map<TankFaction, List<String>> armor,
                                Map<TankFaction, List<String>> armorDefaults) {
        this.global = global;
        this.revision = revision;
        this.lockedCues = lockedCues;
        this.lockedArmor = lockedArmor;
        this.cues = cues;
        this.cueDefaults = cueDefaults;
        this.armor = armor;
        this.armorDefaults = armorDefaults;
    }

    public PacketOpenMiscEditor(FriendlyByteBuf buf) {
        this.global = buf.readBoolean();
        this.revision = buf.readVarLong();
        this.lockedCues = readCues(buf);
        this.lockedArmor = readArmor(buf);
        this.cues = readCues(buf);
        this.cueDefaults = readCues(buf);
        this.armor = readArmor(buf);
        this.armorDefaults = readArmor(buf);
    }

    public void encode(FriendlyByteBuf buf) {
        buf.writeBoolean(this.global);
        buf.writeVarLong(this.revision);
        writeCues(buf, this.lockedCues);
        writeArmor(buf, this.lockedArmor);
        writeCues(buf, this.cues);
        writeCues(buf, this.cueDefaults);
        writeArmor(buf, this.armor);
        writeArmor(buf, this.armorDefaults);
    }

    public void handle(Supplier<NetworkEvent.Context> ctx) {
        ctx.get().enqueueWork(() -> DistExecutor.unsafeRunWhenOn(Dist.CLIENT,
                () -> () -> MiscEditorClient.openScreen(
                        this.global, this.revision, this.lockedCues, this.lockedArmor, this.cues, this.cueDefaults, this.armor, this.armorDefaults)));
        ctx.get().setPacketHandled(true);
    }

    private static Map<CueKind, List<String>> readCues(FriendlyByteBuf buf) {
        Map<CueKind, List<String>> map = new EnumMap<>(CueKind.class);
        for (CueKind kind : CueKind.values()) {
            map.put(kind, PacketOpenPoolEditor.readStringList(buf));
        }
        return map;
    }

    private static void writeCues(FriendlyByteBuf buf, Map<CueKind, List<String>> map) {
        for (CueKind kind : CueKind.values()) {
            PacketOpenPoolEditor.writeStringList(buf, map.get(kind));
        }
    }

    private static Map<TankFaction, List<String>> readArmor(FriendlyByteBuf buf) {
        Map<TankFaction, List<String>> map = new EnumMap<>(TankFaction.class);
        for (TankFaction faction : TankFaction.values()) {
            map.put(faction, PacketOpenPoolEditor.readStringList(buf));
        }
        return map;
    }

    private static void writeArmor(FriendlyByteBuf buf, Map<TankFaction, List<String>> map) {
        for (TankFaction faction : TankFaction.values()) {
            PacketOpenPoolEditor.writeStringList(buf, map.get(faction));
        }
    }
}
