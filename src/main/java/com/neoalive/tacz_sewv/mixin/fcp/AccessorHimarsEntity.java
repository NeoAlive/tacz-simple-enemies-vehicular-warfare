package com.neoalive.tacz_sewv.mixin.fcp;

import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;
import org.spongepowered.asm.mixin.gen.Invoker;

/**
 * HIMARS coordinate-mode internals. Its own lay ({@code lockedLay}) is only applied from
 * {@code adjustTurretAngle}, which SBW never calls for a mob gunner, so the AI turret hook needs
 * to read it. {@code shotPending} says a coordinate shot is armed and waiting for the launcher.
 */
@Mixin(targets = "frontline.combat.fcp.entity.vehicle.Himars.HimarsEntity", remap = false)
public interface AccessorHimarsEntity {

    @Invoker("lockedLay")
    Vec3 tacz_sewv$lockedLay();

    @Accessor("shotPending")
    boolean tacz_sewv$shotPending();
}
