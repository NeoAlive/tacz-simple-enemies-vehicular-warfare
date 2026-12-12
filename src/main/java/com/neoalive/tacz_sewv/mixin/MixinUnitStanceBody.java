package com.neoalive.tacz_sewv.mixin;

import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityDimensions;
import net.minecraft.world.entity.Pose;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.nekoyuni.SimpleEnemyMod.entity.unit.AbstractUnit;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import com.neoalive.tacz_sewv.entity.ai.support.UnitStance;

/** Kneel and prone shorten the box and move the eyes forward with the folded body. */
@Mixin(Entity.class)
public abstract class MixinUnitStanceBody {

    @Inject(method = "getDimensions", at = @At("RETURN"), cancellable = true)
    private void tacz_sewv$stanceDimensions(Pose pose, CallbackInfoReturnable<EntityDimensions> ci) {
        if (!((Object) this instanceof AbstractUnit unit)) return;
        EntityDimensions sized = UnitStance.dimensions(unit, ci.getReturnValue());
        if (sized != null) ci.setReturnValue(sized);
    }

    @Inject(method = "makeBoundingBox", at = @At("RETURN"), cancellable = true)
    private void tacz_sewv$stanceBox(CallbackInfoReturnable<AABB> ci) {
        if (!((Object) this instanceof AbstractUnit unit)) return;
        AABB shifted = UnitStance.shiftBox(unit, ci.getReturnValue());
        if (shifted != null) ci.setReturnValue(shifted);
    }

    @Inject(method = "getEyePosition(F)Lnet/minecraft/world/phys/Vec3;", at = @At("RETURN"), cancellable = true)
    private void tacz_sewv$stanceEye(float partial, CallbackInfoReturnable<Vec3> ci) {
        if (!((Object) this instanceof AbstractUnit unit)) return;
        Vec3 shifted = UnitStance.shiftEye(unit, ci.getReturnValue());
        if (shifted != null) ci.setReturnValue(shifted);
    }
}
