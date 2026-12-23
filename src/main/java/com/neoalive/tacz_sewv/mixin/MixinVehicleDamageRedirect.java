package com.neoalive.tacz_sewv.mixin;

import com.atsuishio.superbwarfare.entity.vehicle.base.VehicleEntity;
import com.atsuishio.superbwarfare.entity.vehicle.damage.DamageModifier;
import net.minecraft.world.damagesource.DamageSource;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

import com.neoalive.tacz_sewv.ballistics.VehicleGunfireTranslation;

/**
 * The single {@code @Redirect} owner for SBW {@link DamageModifier#compute} inside
 * {@code VehicleEntity.hurt} — Mixin's {@code @Redirect} claims exclusive ownership of the
 * instruction it targets, so two mixins cannot both redirect the same call; every concern that
 * wants to override a hull's computed damage has to dispatch from here instead of adding its own
 * mixin on the same seam.
 *
 * <p>TaCZ ballistic translation only ({@link VehicleGunfireTranslation}). Mob melee has its own hook,
 * {@link MixinVehicleMobMelee}, so it keeps working when this one yields.
 *
 * <p><b>Other mods redirect this same call</b> — Doggie's New Vehicle 1.1.39
 * ({@code DnvVehicleArmorMixin}, {@code require = 1}) and Frontline Combat Pack 2.0
 * ({@code VehicleArmorMixin}, defaultRequire 1) both do, and two {@code @Redirect}s on one
 * instruction is a hard Mixin error that takes the whole game down at load. So this one yields:
 * on a redirect conflict Mixin keeps the HIGHER-priority redirector and skips the other, so
 * {@code priority = 900} (below the default 1000) makes the other mod's redirect win
 * deterministically, and {@code require = 0} lets this one then be skipped without crashing.
 * (1100 was tried first and was backwards: it won, and DNV's {@code require = 1} crashed instead.) The cost is that ballistic translation is inactive on such an
 * install ({@code TaczSewv.commonSetup} logs it). The real fix is MixinExtras
 * {@code @WrapOperation}, which chains with a foreign redirect instead of competing with it — it
 * needs MixinExtras bundled via jarJar, which this build does not do yet.
 */
@Mixin(value = VehicleEntity.class, priority = 900)
public abstract class MixinVehicleDamageRedirect {

    // 0.8.9.1 passes the hurt hull as compute()'s first argument, so the redirect handler now
    // receives it directly instead of casting through the mixin-local `this`.
    @Redirect(
            method = "hurt",
            at = @At(
                    value = "INVOKE",
                    target = "Lcom/atsuishio/superbwarfare/entity/vehicle/damage/DamageModifier;compute(Lnet/minecraft/world/entity/Entity;Lnet/minecraft/world/damagesource/DamageSource;F)F",
                    remap = false
            ),
            remap = true,
            require = 0
    )
    private float tacz_sewv$redirectDamageCompute(DamageModifier modifier, net.minecraft.world.entity.Entity hurtEntity,
                                                  DamageSource source, float amount) {
        VehicleEntity hull = (VehicleEntity) (Object) this;

        Float translated = VehicleGunfireTranslation.tryTranslate(hull, modifier, source, amount);
        if (translated != null) return translated;

        return modifier.compute(hurtEntity, source, amount);
    }
}
