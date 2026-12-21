package com.neoalive.tacz_sewv.mixin;

import com.atsuishio.superbwarfare.entity.vehicle.base.ArtilleryEntity;
import net.minecraft.world.entity.Entity;
import net.nekoyuni.SimpleEnemyMod.entity.unit.AbstractUnit;
import org.joml.Vector3f;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

import com.neoalive.tacz_sewv.entity.ai.core.HullFacts;
import com.neoalive.tacz_sewv.entity.ai.support.ArtillerySupport;

/**
 * Owns {@code shootVec} for an AI-crewed artillery hull. SBW's {@code ArtilleryEntity.baseTick}
 * writes {@code shootVec = controlledShootVec(controller)} every tick, which for a mob is just where
 * its face or the barrel points. Server: {@link ArtillerySupport#layVector}. Client: the synced value unchanged,
 * so the client never overwrites the server's lay with the crew's face; the artillery branch of
 * {@link MixinVehicleMissileAim} then slews the turret onto it on both sides.
 */
@Mixin(ArtilleryEntity.class)
public abstract class MixinArtilleryShootVec {

    @Redirect(method = "baseTick", remap = true,
            at = @At(value = "INVOKE", remap = false,
                    target = "Lcom/atsuishio/superbwarfare/entity/vehicle/base/ArtilleryEntity;controlledShootVec(Lnet/minecraft/world/entity/Entity;)Lorg/joml/Vector3f;"))
    private Vector3f tacz_sewv$layShootVec(ArtilleryEntity hull, Entity controller) {
        if (!(controller instanceof AbstractUnit gunner) || !HullFacts.isArtilleryHull(hull)) {
            return hull.controlledShootVec(controller);
        }
        if (hull.level().isClientSide()) return new Vector3f(hull.getShootVec());
        return ArtillerySupport.layVector(hull, gunner).toVector3f();
    }
}
