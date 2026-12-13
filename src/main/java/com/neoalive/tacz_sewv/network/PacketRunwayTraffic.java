package com.neoalive.tacz_sewv.network;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Supplier;

import net.minecraft.core.BlockPos;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.fml.DistExecutor;
import net.minecraftforge.network.NetworkEvent;

import com.neoalive.tacz_sewv.airport.RunwayTraffic.Contact;
import com.neoalive.tacz_sewv.airport.RunwayTraffic.Phase;
import com.neoalive.tacz_sewv.client.gui.AirportTrafficScreen;

public record PacketRunwayTraffic(BlockPos pos, int length, int width, float heading, int capacity, int free,
                                  List<Contact> contacts) {

    public static final int MAX_CONTACTS = 256;

    public PacketRunwayTraffic(FriendlyByteBuf buf) {
        this(buf.readBlockPos(), buf.readVarInt(), buf.readVarInt(), buf.readFloat(), buf.readVarInt(),
                buf.readVarInt(), readContacts(buf));
    }

    private static List<Contact> readContacts(FriendlyByteBuf buf) {
        int count = buf.readVarInt();
        if (count < 0 || count > MAX_CONTACTS) throw new IllegalArgumentException("runway traffic count " + count);
        List<Contact> out = new ArrayList<>(count);
        for (int i = 0; i < count; i++) {
            out.add(new Contact(buf.readVarInt(), buf.readComponent(), buf.readFloat(), buf.readFloat(),
                    buf.readEnum(Phase.class), buf.readVarInt()));
        }
        return out;
    }

    public void encode(FriendlyByteBuf buf) {
        buf.writeBlockPos(pos);
        buf.writeVarInt(length);
        buf.writeVarInt(width);
        buf.writeFloat(heading);
        buf.writeVarInt(capacity);
        buf.writeVarInt(free);
        int count = Math.min(contacts.size(), MAX_CONTACTS);
        buf.writeVarInt(count);
        for (int i = 0; i < count; i++) {
            Contact contact = contacts.get(i);
            buf.writeVarInt(contact.id());
            buf.writeComponent(contact.name());
            buf.writeFloat(contact.x());
            buf.writeFloat(contact.z());
            buf.writeEnum(contact.phase());
            buf.writeVarInt(contact.queue());
        }
    }

    public void handle(Supplier<NetworkEvent.Context> context) {
        context.get().enqueueWork(() -> DistExecutor.unsafeRunWhenOn(Dist.CLIENT,
                () -> () -> AirportTrafficScreen.accept(this)));
        context.get().setPacketHandled(true);
    }
}
