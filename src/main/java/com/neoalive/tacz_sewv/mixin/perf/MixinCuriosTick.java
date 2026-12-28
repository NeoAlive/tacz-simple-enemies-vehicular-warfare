package com.neoalive.tacz_sewv.mixin.perf;

import net.minecraft.world.entity.LivingEntity;
import net.minecraftforge.event.entity.living.LivingEvent;
import net.nekoyuni.SimpleEnemyMod.entity.unit.AbstractUnit;
import net.nekoyuni.SimpleEnemyMod.entity.unit.PmcUnitEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import com.neoalive.tacz_sewv.config.SewvConfig;

/**
 * RU/US units get the Curios tick twice a second instead of every tick. All it does for them is show new gear to
 * clients and fly the parachute, so a unit in the air keeps every tick. PMC wear what their player gives them and
 * are left alone.
 */
@Pseudo
@Mixin(targets = "top.theillusivec4.curios.common.event.CuriosEventHandler", remap = false)
public abstract class MixinCuriosTick {

    @Inject(method = "tick(Lnet/minecraftforge/event/entity/living/LivingEvent$LivingTickEvent;)V", at = @At("HEAD"),
            cancellable = true, require = 0)
    private void tacz_sewv$groundedUnits(LivingEvent.LivingTickEvent event, CallbackInfo ci) {
        LivingEntity e = event.getEntity();
        if (!(e instanceof AbstractUnit) || e instanceof PmcUnitEntity || e.level().isClientSide()) return;
        if (e.tickCount % 10 == 0 || !e.onGround() && !e.isPassenger() && !e.isInWater()) return;
        if (SewvConfig.UNIT_CURIOS_THROTTLE.get()) ci.cancel();
    }
}
