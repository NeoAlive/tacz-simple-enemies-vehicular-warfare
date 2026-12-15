package com.neoalive.tacz_sewv.network;

import java.util.UUID;
import java.util.function.Supplier;

import com.atsuishio.superbwarfare.entity.vehicle.base.VehicleEntity;
import com.atsuishio.superbwarfare.item.container.ContainerBlockItem;
import net.minecraft.ChatFormatting;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.network.NetworkEvent;
import net.minecraftforge.registries.ForgeRegistries;

import com.neoalive.tacz_sewv.compat.NeoArmsShipAccess;
import com.neoalive.tacz_sewv.entity.ai.core.HullFacts;

/** Client to server: refresh / deploy a helicopter / toggle charging on a Neo Arms ship helipad. */
public class PacketShipHelipadAction {

    public static final int REFRESH = 0;
    public static final int DEPLOY = 1;
    public static final int SET_CHARGING = 2;

    /** Panel range from the pad. Covers the bow of the hull. */
    private static final double MAX_DISTANCE = 80.0;

    private final int shipId;
    private final int action;
    private final boolean flag;

    public PacketShipHelipadAction(int shipId, int action, boolean flag) {
        this.shipId = shipId;
        this.action = action;
        this.flag = flag;
    }

    public PacketShipHelipadAction(FriendlyByteBuf buf) {
        this.shipId = buf.readVarInt();
        this.action = buf.readVarInt();
        this.flag = buf.readBoolean();
    }

    public void encode(FriendlyByteBuf buf) {
        buf.writeVarInt(this.shipId);
        buf.writeVarInt(this.action);
        buf.writeBoolean(this.flag);
    }

    public void handle(Supplier<NetworkEvent.Context> ctx) {
        ctx.get().enqueueWork(() -> {
            ServerPlayer player = ctx.get().getSender();
            if (player == null) return;
            ServerLevel level = player.serverLevel();
            Entity ship = level.getEntity(this.shipId);
            NeoArmsShipAccess.Pad pad = NeoArmsShipAccess.pad(ship, false);
            if (pad == null) return;
            if (player.getVehicle() != ship && player.position().distanceTo(pad.center()) > MAX_DISTANCE) {
                tell(player, false, "gui.tacz_sewv.ship_helipad.too_far");
                return;
            }
            switch (this.action) {
                case DEPLOY -> deploy(player, level, ship, pad);
                case SET_CHARGING -> NeoArmsShipAccess.setChargingEnabled(ship, this.flag);
                default -> { }
            }
            PacketOpenShipHelipadGui.send(player, ship);
        });
        ctx.get().setPacketHandled(true);
    }

    private static void deploy(ServerPlayer player, ServerLevel level, Entity ship, NeoArmsShipAccess.Pad pad) {
        if (!NeoArmsShipAccess.isStaticMode(ship)) {
            tell(player, false, "gui.tacz_sewv.ship_helipad.need_hold");
            return;
        }
        if (NeoArmsShipAccess.parkedHelicopter(ship) != null) {
            tell(player, false, "gui.tacz_sewv.ship_helipad.pad_busy");
            return;
        }
        ItemStack stack = player.getMainHandItem();
        CompoundTag tag = stack.getItem() instanceof ContainerBlockItem ? BlockItem.getBlockEntityData(stack) : null;
        if (tag == null || !tag.contains("EntityType")) {
            tell(player, false, "gui.tacz_sewv.ship_helipad.need_container");
            return;
        }
        // Not TankSpawner.unpackPlane: that only takes the plane pool.
        ResourceLocation id = ResourceLocation.tryParse(tag.getString("EntityType"));
        if (id == null || !ForgeRegistries.ENTITY_TYPES.containsKey(id)) {
            tell(player, false, "gui.tacz_sewv.ship_helipad.not_heli");
            return;
        }
        EntityType<?> type = ForgeRegistries.ENTITY_TYPES.getValue(id);
        Entity raw = type == null ? null : type.create(level);
        if (!(raw instanceof VehicleEntity heli)) {
            tell(player, false, "gui.tacz_sewv.ship_helipad.not_heli");
            return;
        }
        if (tag.contains("Entity")) {
            CompoundTag entityTag = tag.getCompound("Entity");
            if (!entityTag.isEmpty()) {
                heli.load(entityTag);
                // Fresh UUID or addFreshEntity silently drops a duplicated crate.
                heli.setUUID(UUID.randomUUID());
            }
        }
        if (!HullFacts.isHelicopterHull(heli)) {
            heli.discard();
            tell(player, false, "gui.tacz_sewv.ship_helipad.not_heli");
            return;
        }
        heli.setDeltaMovement(Vec3.ZERO);
        if (!NeoArmsShipAccess.placeOnHelipad(ship, heli, pad.headingDeg())) {
            heli.discard();
            tell(player, false, "gui.tacz_sewv.ship_helipad.no_deck");
            return;
        }
        level.addFreshEntity(heli);
        if (!player.getAbilities().instabuild) {
            stack.shrink(1);
        }
        tell(player, true, "gui.tacz_sewv.ship_helipad.deploy_ok");
    }

    private static void tell(ServerPlayer player, boolean ok, String key) {
        player.displayClientMessage(Component.translatable(key)
                .withStyle(ok ? ChatFormatting.GREEN : ChatFormatting.RED), true);
    }
}
