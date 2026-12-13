package com.neoalive.tacz_sewv.network;

import java.util.function.Supplier;

import javax.annotation.Nullable;

import com.atsuishio.superbwarfare.entity.vehicle.base.VehicleEntity;
import com.atsuishio.superbwarfare.item.container.ContainerBlockItem;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.Mth;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraftforge.network.NetworkEvent;
import net.minecraftforge.network.PacketDistributor;

import com.neoalive.tacz_sewv.airport.AirportClearance;
import com.neoalive.tacz_sewv.airport.AirportRegistry;
import com.neoalive.tacz_sewv.airport.RunwaySlots;
import com.neoalive.tacz_sewv.airport.RunwayTraffic;
import com.neoalive.tacz_sewv.block.RunwayBlockEntity;
import com.neoalive.tacz_sewv.config.SewvConfig;
import com.neoalive.tacz_sewv.entity.ai.goal.DrivePlaneGoal;
import com.neoalive.tacz_sewv.entity.ai.plane.PlaneNav;
import com.neoalive.tacz_sewv.spawn.TankSpawner;

/** Client → server: Check Clearance or Deploy Plane from the runway editor. */
public class PacketAirportAction {

    public static final int ACTION_CHECK = 0;
    public static final int ACTION_DEPLOY = 1;

    private final BlockPos pos;
    private final int x1;
    private final int z1;
    private final int x2;
    private final int z2;
    private final int action;
    private final float slotFactor;
    private final float bufferFactor;
    private final float extraFactor;
    private final boolean fromHighEnd;

    public PacketAirportAction(BlockPos pos, int x1, int z1, int x2, int z2, int action,
                               float slotFactor, float bufferFactor, float extraFactor,
                               boolean fromHighEnd) {
        this.pos = pos;
        this.x1 = x1;
        this.z1 = z1;
        this.x2 = x2;
        this.z2 = z2;
        this.action = action;
        this.slotFactor = slotFactor;
        this.bufferFactor = bufferFactor;
        this.extraFactor = extraFactor;
        this.fromHighEnd = fromHighEnd;
    }

    public PacketAirportAction(FriendlyByteBuf buf) {
        this.pos = buf.readBlockPos();
        this.x1 = buf.readVarInt();
        this.z1 = buf.readVarInt();
        this.x2 = buf.readVarInt();
        this.z2 = buf.readVarInt();
        this.action = buf.readVarInt();
        this.slotFactor = buf.readFloat();
        this.bufferFactor = buf.readFloat();
        this.extraFactor = buf.readFloat();
        this.fromHighEnd = buf.readBoolean();
    }

    public void encode(FriendlyByteBuf buf) {
        buf.writeBlockPos(this.pos);
        buf.writeVarInt(this.x1);
        buf.writeVarInt(this.z1);
        buf.writeVarInt(this.x2);
        buf.writeVarInt(this.z2);
        buf.writeVarInt(this.action);
        buf.writeFloat(this.slotFactor);
        buf.writeFloat(this.bufferFactor);
        buf.writeFloat(this.extraFactor);
        buf.writeBoolean(this.fromHighEnd);
    }

    public void handle(Supplier<NetworkEvent.Context> ctx) {
        ctx.get().enqueueWork(() -> {
            ServerPlayer player = ctx.get().getSender();
            if (player == null) return;
            ServerLevel level = player.serverLevel();
            BlockEntity raw = level.getBlockEntity(this.pos);
            if (!(raw instanceof RunwayBlockEntity be)) return;

            if (this.action == ACTION_CHECK) {
                check(player, level, be);
            } else if (this.action == ACTION_DEPLOY) {
                deploy(player, level, be);
            }
        });
        ctx.get().setPacketHandled(true);
    }

    private void check(ServerPlayer player, ServerLevel level, RunwayBlockEntity be) {
        double slot = Mth.clamp(this.slotFactor, 0.02, 0.5);
        double buffer = Mth.clamp(this.bufferFactor, 0.0, 0.2);
        double extra = Mth.clamp(this.extraFactor, 0.0, 0.5);
        int y = be.getBlockPos().getY();
        AirportClearance.Result result = AirportClearance.check(level, be.getBlockPos(),
                new BlockPos(x1, y, z1), new BlockPos(x2, y, z2),
                AirportClearance.Rules.forRunway(slot, buffer, extra), fromHighEnd);
        if (AirportClearance.preserve(SewvConfig.SOFT_RUNWAY_REQUIREMENTS.get(), be.isCleared(), result.status())) {
            reply(player, be, result.status(), result.blocker());
            return;
        }
        be.setCorners(x1, z1, x2, z2);
        be.setFactors(slot, buffer, extra);
        be.setFromHighEnd(fromHighEnd);
        be.clearClearance();
        if (result.status() == AirportClearance.Status.OK && result.touchdown() != null) {
            be.applyClearance(result);
            AirportRegistry.Airport airport = be.airport();
            int parked = airport == null ? 0 : RunwayTraffic.marshal(level, airport.slots());
            if (parked > 0) {
                player.displayClientMessage(Component.translatable(
                        "message.tacz_sewv.airport.marshalled", parked), true);
            }
        }
        reply(player, be, result.status(), result.blocker());
    }

    private void deploy(ServerPlayer player, ServerLevel level, RunwayBlockEntity be) {
        AirportRegistry.Airport airport = be.airport();
        if (!be.isCleared() || airport == null) {
            reply(player, be, AirportClearance.Status.NONE, null);
            return;
        }
        ItemStack stack = player.getMainHandItem();
        if (!(stack.getItem() instanceof ContainerBlockItem)) {
            reply(player, be, AirportClearance.Status.NONE, null);
            return;
        }
        CompoundTag tag = BlockItem.getBlockEntityData(stack);
        if (tag == null || !tag.contains("EntityType")) {
            reply(player, be, AirportClearance.Status.NONE, null);
            return;
        }
        if (!RunwayTraffic.hasSpace(level, airport.slots())) {
            player.displayClientMessage(Component.translatable("message.tacz_sewv.runway.full"), false);
            reply(player, be, AirportClearance.Status.NONE, null);
            return;
        }
        String entityId = tag.getString("EntityType");
        // The container is unpacked, not used as a spawn token: whatever aircraft was put in it
        // comes back out in the state it went in, with nobody aboard. The crewed-and-fuelled
        // version is a testing shortcut and says so.
        VehicleEntity plane = SewvConfig.DEBUG_AUTO_PLANE_DEPLOY.get()
                ? TankSpawner.spawnPlaneWithCrew(level, airport.threshold(),
                        TankSpawner.TankFaction.PMC, player.getUUID(), entityId)
                : TankSpawner.unpackPlane(level, airport.threshold(),
                        TankSpawner.TankFaction.PMC, entityId,
                        tag.contains("Entity") ? tag.getCompound("Entity") : null);
        if (plane == null) {
            reply(player, be, AirportClearance.Status.NOT_POOLED, null);
            return;
        }
        RunwayTraffic.release(plane);
        RunwaySlots.Slot parking = RunwayTraffic.safeStand(plane, airport.slots());
        if (parking == null) {
            for (var passenger : plane.getPassengers()) passenger.discard();
            plane.discard();
            player.displayClientMessage(Component.translatable("message.tacz_sewv.runway.blocked"), false);
            reply(player, be, AirportClearance.Status.NONE, null);
            return;
        }
        float yaw = PlaneNav.yawFromBearingDeg(airport.slots().parkHeadingDeg());
        plane.moveTo(parking.center().getX() + 0.5, parking.center().getY(),
                parking.center().getZ() + 0.5, yaw, 0.0F);
        RunwayTraffic.assign(plane, airport.slots(), parking.index());
        plane.setOldPosAndRot();
        plane.setOnGround(true);
        plane.setYRot(yaw);
        plane.yRotO = yaw;
        // Held on its slot until it is ordered off it, exactly like an aircraft that landed here.
        DrivePlaneGoal.parkAt(plane, plane.getX(), plane.getY(), plane.getZ(), yaw);
        if (!player.getAbilities().instabuild) {
            stack.shrink(1);
        }
        reply(player, be, AirportClearance.Status.OK, null);
    }

    private static void reply(ServerPlayer player, RunwayBlockEntity be,
                              AirportClearance.Status status, @Nullable BlockPos blocker) {
        NetworkHandler.CHANNEL.send(PacketDistributor.PLAYER.with(() -> player),
                PacketOpenAirportGui.result(be, status, blocker));
    }
}
