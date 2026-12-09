package com.neoalive.tacz_sewv.network;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Supplier;

import javax.annotation.Nullable;

import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.world.phys.AABB;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.fml.DistExecutor;
import net.minecraftforge.network.NetworkEvent;

import com.neoalive.tacz_sewv.client.WireDebugClient;
import com.neoalive.tacz_sewv.entity.ai.sensor.CombatantIndex;

/**
 * S→C snapshot for the wireframe debug overlay. Status: {@code CLEAR}, {@code DATA}, or
 * {@code REFUSED}. Only {@code DATA} carries FOB XZ rects, combatant points and formation slots.
 */
public final class PacketWireDebugState {

    public enum Status {
        CLEAR,
        DATA,
        REFUSED
    }

    /** XZ footprint; client draws a Y band around {@link #bandY}. */
    public static final class FobBox {
        public final float minX;
        public final float maxX;
        public final float minZ;
        public final float maxZ;

        public FobBox(float minX, float maxX, float minZ, float maxZ) {
            this.minX = minX;
            this.maxX = maxX;
            this.minZ = minZ;
            this.maxZ = maxZ;
        }

        public static FobBox of(AABB box) {
            return new FobBox((float) box.minX, (float) box.maxX, (float) box.minZ, (float) box.maxZ);
        }
    }

    public static final class FobEntry {
        public final float bandY;
        @Nullable public final FobBox buffer;
        @Nullable public final FobBox master;
        @Nullable public final FobBox stockpile;
        @Nullable public final FobBox parking;

        public FobEntry(float bandY, @Nullable FobBox buffer, @Nullable FobBox master,
                        @Nullable FobBox stockpile, @Nullable FobBox parking) {
            this.bandY = bandY;
            this.buffer = buffer;
            this.master = master;
            this.stockpile = stockpile;
            this.parking = parking;
        }
    }

    public static final class Combatant {
        public final byte kind;
        public final float x;
        public final float y;
        public final float z;

        public Combatant(byte kind, float x, float y, float z) {
            this.kind = kind;
            this.x = x;
            this.y = y;
            this.z = z;
        }

        public Combatant(CombatantIndex.Entry e) {
            this((byte) e.kind.ordinal(), (float) e.x, (float) e.y, (float) e.z);
        }
    }

    /** A live formation's slots, or an auto formation's last ground probe (with the slots it rejected). */
    public static final class Formation {
        public static final byte LIVE = 0;
        public static final byte AUTO_READY = 1;
        public static final byte AUTO_COOLING = 2;

        public final byte style;
        public final float ax;
        public final float ay;
        public final float az;
        public final float fx;
        public final float fz;
        /** x, y, z per slot. */
        public final float[] slots;
        public final boolean[] pass;

        public Formation(byte style, float ax, float ay, float az, float fx, float fz, float[] slots,
                         boolean[] pass) {
            this.style = style;
            this.ax = ax;
            this.ay = ay;
            this.az = az;
            this.fx = fx;
            this.fz = fz;
            this.slots = slots;
            this.pass = pass;
        }
    }

    private final Status status;
    private final List<FobEntry> fobs;
    private final List<Combatant> combatants;
    private final List<Formation> formations;

    public PacketWireDebugState(Status status, List<FobEntry> fobs, List<Combatant> combatants,
                                List<Formation> formations) {
        this.status = status;
        this.fobs = fobs;
        this.combatants = combatants;
        this.formations = formations;
    }

    public static PacketWireDebugState clear() {
        return new PacketWireDebugState(Status.CLEAR, List.of(), List.of(), List.of());
    }

    public static PacketWireDebugState refused() {
        return new PacketWireDebugState(Status.REFUSED, List.of(), List.of(), List.of());
    }

    public static PacketWireDebugState data(List<FobEntry> fobs, List<Combatant> combatants,
                                            List<Formation> formations) {
        return new PacketWireDebugState(Status.DATA, fobs, combatants, formations);
    }

    public PacketWireDebugState(FriendlyByteBuf buf) {
        this.status = Status.values()[buf.readByte()];
        if (this.status != Status.DATA) {
            this.fobs = List.of();
            this.combatants = List.of();
            this.formations = List.of();
            return;
        }
        int fobCount = buf.readVarInt();
        List<FobEntry> fobList = new ArrayList<>(fobCount);
        for (int i = 0; i < fobCount; i++) {
            float bandY = buf.readFloat();
            int flags = buf.readByte() & 0xFF;
            FobBox buffer = (flags & 1) != 0 ? readBox(buf) : null;
            FobBox master = (flags & 2) != 0 ? readBox(buf) : null;
            FobBox stockpile = (flags & 4) != 0 ? readBox(buf) : null;
            FobBox parking = (flags & 8) != 0 ? readBox(buf) : null;
            fobList.add(new FobEntry(bandY, buffer, master, stockpile, parking));
        }
        this.fobs = fobList;
        int n = buf.readVarInt();
        List<Combatant> cList = new ArrayList<>(n);
        for (int i = 0; i < n; i++) {
            cList.add(new Combatant(buf.readByte(), buf.readFloat(), buf.readFloat(), buf.readFloat()));
        }
        this.combatants = cList;
        int fCount = buf.readVarInt();
        List<Formation> fList = new ArrayList<>(fCount);
        for (int i = 0; i < fCount; i++) {
            byte style = buf.readByte();
            float ax = buf.readFloat();
            float ay = buf.readFloat();
            float az = buf.readFloat();
            float fx = buf.readFloat();
            float fz = buf.readFloat();
            int slotCount = buf.readVarInt();
            float[] slots = new float[slotCount * 3];
            boolean[] pass = new boolean[slotCount];
            for (int s = 0; s < slotCount; s++) {
                slots[s * 3] = buf.readFloat();
                slots[s * 3 + 1] = buf.readFloat();
                slots[s * 3 + 2] = buf.readFloat();
                pass[s] = buf.readBoolean();
            }
            fList.add(new Formation(style, ax, ay, az, fx, fz, slots, pass));
        }
        this.formations = fList;
    }

    public void encode(FriendlyByteBuf buf) {
        buf.writeByte(this.status.ordinal());
        if (this.status != Status.DATA) return;
        buf.writeVarInt(this.fobs.size());
        for (FobEntry f : this.fobs) {
            buf.writeFloat(f.bandY);
            int flags = 0;
            if (f.buffer != null) flags |= 1;
            if (f.master != null) flags |= 2;
            if (f.stockpile != null) flags |= 4;
            if (f.parking != null) flags |= 8;
            buf.writeByte(flags);
            if (f.buffer != null) writeBox(buf, f.buffer);
            if (f.master != null) writeBox(buf, f.master);
            if (f.stockpile != null) writeBox(buf, f.stockpile);
            if (f.parking != null) writeBox(buf, f.parking);
        }
        buf.writeVarInt(this.combatants.size());
        for (Combatant c : this.combatants) {
            buf.writeByte(c.kind);
            buf.writeFloat(c.x);
            buf.writeFloat(c.y);
            buf.writeFloat(c.z);
        }
        buf.writeVarInt(this.formations.size());
        for (Formation f : this.formations) {
            buf.writeByte(f.style);
            buf.writeFloat(f.ax);
            buf.writeFloat(f.ay);
            buf.writeFloat(f.az);
            buf.writeFloat(f.fx);
            buf.writeFloat(f.fz);
            buf.writeVarInt(f.pass.length);
            for (int s = 0; s < f.pass.length; s++) {
                buf.writeFloat(f.slots[s * 3]);
                buf.writeFloat(f.slots[s * 3 + 1]);
                buf.writeFloat(f.slots[s * 3 + 2]);
                buf.writeBoolean(f.pass[s]);
            }
        }
    }

    public void handle(Supplier<NetworkEvent.Context> ctx) {
        ctx.get().enqueueWork(() -> DistExecutor.unsafeRunWhenOn(Dist.CLIENT,
                () -> () -> WireDebugClient.apply(this.status, this.fobs, this.combatants,
                        this.formations)));
        ctx.get().setPacketHandled(true);
    }

    private static FobBox readBox(FriendlyByteBuf buf) {
        return new FobBox(buf.readFloat(), buf.readFloat(), buf.readFloat(), buf.readFloat());
    }

    private static void writeBox(FriendlyByteBuf buf, FobBox box) {
        buf.writeFloat(box.minX);
        buf.writeFloat(box.maxX);
        buf.writeFloat(box.minZ);
        buf.writeFloat(box.maxZ);
    }
}
