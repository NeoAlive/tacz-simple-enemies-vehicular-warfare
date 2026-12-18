package com.neoalive.tacz_sewv.mixin;

import net.minecraft.world.level.GameRules;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import com.neoalive.tacz_sewv.config.ServerSettings;

@Mixin(GameRules.class)
public abstract class MixinGameRules {

    @Inject(method = "getBoolean", at = @At("RETURN"), cancellable = true)
    private void tacz_sewv$packDefault(GameRules.Key<GameRules.BooleanValue> rule, CallbackInfoReturnable<Boolean> cir) {
        boolean local = cir.getReturnValueZ();
        boolean effective = ServerSettings.gameRule(rule, local);
        if (effective != local) cir.setReturnValue(effective);
    }
}
