package com.neoalive.tacz_sewv.network;

import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;

import net.minecraft.network.FriendlyByteBuf;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.fml.DistExecutor;
import net.minecraftforge.network.NetworkEvent;

import com.neoalive.tacz_sewv.client.editor.TargetStackClient;
import com.neoalive.tacz_sewv.spawn.TankSpawner.TankFaction;
import com.neoalive.tacz_sewv.util.WorldTargetStack;

/** Server to client: open the target priority stack editor with every faction's stack and the defaults. */
public class PacketOpenTargetStack {

    private final Map<TankFaction, WorldTargetStack.Stack> stacks;
    private final Map<TankFaction, WorldTargetStack.Stack> defaults;
    private final int localMask;
    private final int globalMask;
    private final long revision;

    public PacketOpenTargetStack(Map<TankFaction, WorldTargetStack.Stack> stacks,
                                 Map<TankFaction, WorldTargetStack.Stack> defaults,
                                 int localMask, int globalMask, long revision) {
        this.stacks = stacks;
        this.defaults = defaults;
        this.localMask = localMask;
        this.globalMask = globalMask;
        this.revision = revision;
    }

    public PacketOpenTargetStack(FriendlyByteBuf buf) {
        this(readStacks(buf), readStacks(buf), buf.readVarInt(), buf.readVarInt(), buf.readVarLong());
    }

    public void encode(FriendlyByteBuf buf) {
        writeStacks(buf, this.stacks);
        writeStacks(buf, this.defaults);
        buf.writeVarInt(this.localMask);
        buf.writeVarInt(this.globalMask);
        buf.writeVarLong(this.revision);
    }

    public void handle(Supplier<NetworkEvent.Context> ctx) {
        ctx.get().enqueueWork(() -> DistExecutor.unsafeRunWhenOn(Dist.CLIENT,
                () -> () -> TargetStackClient.openScreen(this.stacks, this.defaults, this.localMask, this.globalMask, this.revision)));
        ctx.get().setPacketHandled(true);
    }

    static Map<TankFaction, WorldTargetStack.Stack> readStacks(FriendlyByteBuf buf) {
        Map<TankFaction, WorldTargetStack.Stack> map = new EnumMap<>(TankFaction.class);
        for (TankFaction f : TankFaction.values()) map.put(f, readStack(buf));
        return map;
    }

    static void writeStacks(FriendlyByteBuf buf, Map<TankFaction, WorldTargetStack.Stack> map) {
        for (TankFaction f : TankFaction.values()) {
            WorldTargetStack.Stack s = map.get(f);
            writeStack(buf, s == null ? new WorldTargetStack.Stack(List.of(), List.of()) : s);
        }
    }

    static WorldTargetStack.Stack readStack(FriendlyByteBuf buf) {
        List<String> priority = PacketOpenPoolEditor.readStringList(buf);
        List<String> excluded = PacketOpenPoolEditor.readStringList(buf);
        return new WorldTargetStack.Stack(priority, excluded);
    }

    static void writeStack(FriendlyByteBuf buf, WorldTargetStack.Stack s) {
        PacketOpenPoolEditor.writeStringList(buf, s.priority());
        PacketOpenPoolEditor.writeStringList(buf, s.excluded());
    }
}
