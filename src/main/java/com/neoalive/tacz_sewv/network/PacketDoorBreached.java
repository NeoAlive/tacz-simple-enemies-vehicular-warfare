package com.neoalive.tacz_sewv.network;

import java.util.function.Supplier;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.fml.DistExecutor;
import net.minecraftforge.network.NetworkEvent;

import com.neoalive.tacz_sewv.client.BreachedDoors;

/** S2C: the door at {@code pos}, lower half, was kicked off its hinges toward {@code in}. */
public record PacketDoorBreached(BlockPos pos, BlockState state, Direction in) {

    public PacketDoorBreached(FriendlyByteBuf buf) {
        this(buf.readBlockPos(), Block.stateById(buf.readVarInt()), buf.readEnum(Direction.class));
    }

    public void encode(FriendlyByteBuf buf) {
        buf.writeBlockPos(this.pos);
        buf.writeVarInt(Block.getId(this.state));
        buf.writeEnum(this.in);
    }

    public void handle(Supplier<NetworkEvent.Context> context) {
        context.get().enqueueWork(() -> DistExecutor.unsafeRunWhenOn(Dist.CLIENT,
                () -> () -> BreachedDoors.add(this.pos, this.state, this.in)));
        context.get().setPacketHandled(true);
    }
}
