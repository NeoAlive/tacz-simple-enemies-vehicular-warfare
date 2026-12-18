package com.neoalive.tacz_sewv.network;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Supplier;

import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraftforge.network.NetworkEvent;

import com.neoalive.tacz_sewv.loadout.LoadoutEditorAccess;
import com.neoalive.tacz_sewv.loadout.LoadoutLayer;
import com.neoalive.tacz_sewv.loadout.LoadoutManager;
import com.neoalive.tacz_sewv.loadout.LoadoutMerge;
import com.neoalive.tacz_sewv.loadout.LoadoutRow;
import com.neoalive.tacz_sewv.loadout.LoadoutValidator;
import com.neoalive.tacz_sewv.spawn.TankSpawner.TankFaction;
import com.neoalive.tacz_sewv.util.GlobalPools;
import com.neoalive.tacz_sewv.util.PoolEditRevision;

/** Client → server: replace the world loadout layer with the editor's snapshot, then re-apply it live. */
public class PacketUpdateLoadouts {

    private final boolean global;
    private final long revision;

    private final Map<TankFaction, LoadoutMerge.Faction> layers;

    public PacketUpdateLoadouts(boolean global, long revision, Map<TankFaction, LoadoutMerge.Faction> layers) {
        this.global = global;
        this.revision = revision;
        this.layers = layers;
    }

    public PacketUpdateLoadouts(FriendlyByteBuf buf) {
        this.global = buf.readBoolean();
        this.revision = buf.readVarLong();
        this.layers = new EnumMap<>(TankFaction.class);
        for (TankFaction faction : TankFaction.values()) this.layers.put(faction, LoadoutWire.readFaction(buf));
    }

    public void encode(FriendlyByteBuf buf) {
        buf.writeBoolean(this.global);
        buf.writeVarLong(this.revision);
        for (TankFaction faction : TankFaction.values()) LoadoutWire.writeFaction(buf, this.layers.get(faction));
    }

    public void handle(Supplier<NetworkEvent.Context> ctx) {
        ctx.get().enqueueWork(() -> {
            ServerPlayer player = ctx.get().getSender();
            if (player == null || !LoadoutEditorAccess.mayEdit(player)) return;
            if (!PoolEditRevision.matches(player, this.global, this.revision)) return;
            LoadoutLayer layer = LoadoutLayer.get(player.server);
            if (layer == null) return;

            Map<TankFaction, LoadoutMerge.Faction> edits = new EnumMap<>(TankFaction.class);
            boolean extended = LoadoutManager.extendedPresent();
            List<String> problems = new ArrayList<>();
            int kept = 0;
            for (TankFaction faction : TankFaction.values()) {
                LoadoutMerge.Faction in = this.layers.get(faction);
                LoadoutMerge.Faction clean = new LoadoutMerge.Faction();
                clean.managed = in.managed;
                clean.replace = in.replace;
                in.hidden.stream().filter(key -> !key.startsWith(LoadoutMerge.GLOBAL_SOURCE + "#"))
                        .forEach(clean.hidden::add);
                String folder = LoadoutLayer.folderOf(faction);
                LoadoutMerge.Faction locked = this.global ? new LoadoutMerge.Faction()
                        : GlobalPools.get().weapons().faction(folder);
                if (locked.managed) {
                    for (LoadoutRow row : layer.faction(folder).rows) {
                        if (LoadoutMerge.locks(locked, row.name)) {
                            clean.rows.add(row);
                        }
                    }
                }
                Set<String> names = new HashSet<>();
                for (LoadoutRow row : in.rows) {
                    LoadoutRow ok = LoadoutValidator.sanitize(row, extended, faction != TankFaction.PMC, problems);
                    if (ok == null || LoadoutMerge.locks(locked, ok.name)) continue;
                    // Names are JSON keys of one file: a duplicate would silently overwrite its twin.
                    String base = ok.name;
                    for (int n = 2; LoadoutMerge.locks(locked, ok.name) || !names.add(ok.name); n++) {
                        ok.name = base + "_" + n;
                    }
                    clean.rows.add(ok);
                    kept++;
                }
                edits.put(faction, clean);
            }
            if (this.global) {
                if (!GlobalPools.edit(player, data -> apply(data.weapons(), edits))) return;
            } else {
                apply(layer, edits);
            }
            PoolEditRevision.changed(player, this.global);
            boolean applied = LoadoutManager.reapply(player.server);
            player.displayClientMessage(Component.translatable(
                    applied ? "message.tacz_sewv.loadout.saved" : "message.tacz_sewv.loadout.saved_inactive", kept), true);
            problems.stream().limit(5).forEach(p ->
                    player.sendSystemMessage(Component.literal("[loadout] " + p)));
            if (problems.size() > 5) {
                player.sendSystemMessage(Component.literal("[loadout] ...and " + (problems.size() - 5) + " more"));
            }
        });
        ctx.get().setPacketHandled(true);
    }

    private static void apply(LoadoutLayer layer, Map<TankFaction, LoadoutMerge.Faction> edits) {
        edits.forEach((faction, edit) -> layer.set(LoadoutLayer.folderOf(faction), edit));
    }
}
