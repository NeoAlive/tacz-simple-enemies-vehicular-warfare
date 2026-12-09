package com.neoalive.tacz_sewv.mixin;

import com.atsuishio.superbwarfare.entity.vehicle.base.VehicleEntity;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import com.neoalive.tacz_sewv.crew.VehicleAccess.Verdict;
import com.neoalive.tacz_sewv.crew.VehicleAccessLive;
import com.neoalive.tacz_sewv.entity.ai.support.EnemyCrewInteractGuard;
import com.neoalive.tacz_sewv.util.VehicleEngineLoot;

/**
 * Defense-in-depth for the hull interact lock on SBW's {@code VehicleEntity.interact} and
 * {@code openMenu}. Addon short-circuits (FCP shift-hold, etc.) are caught by
 * {@link EnemyCrewInteractGuard}. The decision is {@link VehicleAccessLive}.
 */
@Mixin(targets = "com.atsuishio.superbwarfare.entity.vehicle.base.VehicleEntity")
public abstract class MixinVehicleInteractLock {

    @Inject(method = "interact", at = @At("HEAD"), cancellable = true, remap = true)
    private void tacz_sewv$blockEnemyVehicleInteract(
            Player player, InteractionHand hand,
            CallbackInfoReturnable<InteractionResult> cir) {

        VehicleEntity self = (VehicleEntity) (Object) this;
        // Rolling out, taxiing or under tow: hands off until it has stopped.
        if (com.neoalive.tacz_sewv.airport.RunwayTraffic.busy(self)) {
            if (!player.level().isClientSide) {
                player.displayClientMessage(net.minecraft.network.chat.Component.translatable("message.tacz_sewv.order.taxiing")
                        .withStyle(net.minecraft.ChatFormatting.YELLOW), true);
            }
            cir.setReturnValue(InteractionResult.FAIL);
            return;
        }
        Verdict verdict = VehicleAccessLive.verdict(player, self);
        if (verdict != Verdict.ALLOW) {
            VehicleAccessLive.tell(player, verdict);
            cir.setReturnValue(InteractionResult.FAIL);
            return;
        }
        VehicleEngineLoot.tryApplyOnUnlock(self);
    }

    /**
     * Sneak + crowbar on an empty hull packs it into an item, which hands the hull over. That is a
     * claim, not a use: teammates and vehicle allies may ride a hull but not take it away.
     *
     * <p>Gated where {@code interact} hands the crowbar on, not at the head of
     * {@code onCrowbarInteract}: the Annihilator and the mortar override that method without
     * calling super and pack the hull themselves, so a head hook never saw them.
     */
    @Inject(method = "interact",
            at = @At(value = "INVOKE",
                    target = "Lcom/atsuishio/superbwarfare/entity/vehicle/base/VehicleEntity;onCrowbarInteract(Lnet/minecraft/world/item/ItemStack;Lnet/minecraft/world/entity/player/Player;Lnet/minecraft/world/InteractionHand;)Lnet/minecraft/world/InteractionResult;",
                    remap = false),
            cancellable = true, remap = true)
    private void tacz_sewv$blockForeignPack(Player player, InteractionHand hand,
                                            CallbackInfoReturnable<InteractionResult> cir) {
        VehicleEntity self = (VehicleEntity) (Object) this;
        if (player.level().isClientSide() || !player.isShiftKeyDown() || !self.getPassengers().isEmpty()) return;
        if (VehicleAccessLive.stampOwnedBy(self, player.getUUID())) return;
        VehicleAccessLive.tell(player, Verdict.FOREIGN);
        cir.setReturnValue(InteractionResult.FAIL);
    }

    /** A subclass that opens the container without {@code super.interact} still has to pass. */
    @Inject(method = "openMenu", at = @At("HEAD"), cancellable = true, remap = false)
    private void tacz_sewv$blockOpenMenu(Player player, CallbackInfo ci) {
        VehicleEntity self = (VehicleEntity) (Object) this;
        // Rolling out, taxiing or under tow: hands off until it has stopped.
        if (com.neoalive.tacz_sewv.airport.RunwayTraffic.busy(self)) {
            if (!player.level().isClientSide) {
                player.displayClientMessage(net.minecraft.network.chat.Component.translatable("message.tacz_sewv.order.taxiing")
                        .withStyle(net.minecraft.ChatFormatting.YELLOW), true);
            }
            ci.cancel();
            return;
        }
        Verdict verdict = VehicleAccessLive.verdict(player, self);
        if (verdict == Verdict.ALLOW) return;
        VehicleAccessLive.tell(player, verdict);
        ci.cancel();
    }
}
