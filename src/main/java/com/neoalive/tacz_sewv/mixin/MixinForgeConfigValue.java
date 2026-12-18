package com.neoalive.tacz_sewv.mixin;

import net.minecraftforge.common.ForgeConfigSpec;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import com.neoalive.tacz_sewv.config.ServerSettings;

@Mixin(value = ForgeConfigSpec.ConfigValue.class, remap = false)
public abstract class MixinForgeConfigValue {

    @Inject(method = "get", at = @At("RETURN"), cancellable = true)
    private void tacz_sewv$packDefault(CallbackInfoReturnable<Object> cir) {
        Object raw = cir.getReturnValue();
        Object effective = ServerSettings.forgeValue((ForgeConfigSpec.ConfigValue<?>) (Object) this, raw);
        if (effective != raw) cir.setReturnValue(effective);
    }
}
