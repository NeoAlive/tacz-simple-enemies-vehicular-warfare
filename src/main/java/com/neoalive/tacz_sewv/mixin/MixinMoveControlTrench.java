package com.neoalive.tacz_sewv.mixin;

import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.ai.control.MoveControl;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;
import net.nekoyuni.SimpleEnemyMod.entity.unit.AbstractUnit;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyVariable;

import com.neoalive.tacz_sewv.block.TrenchNetworks;

/**
 * Vanilla hops a mob whose feet are below the top of the block it stands in. A trench cell's walls count as
 * that top, so units hopped the whole way along a trench, and a unit in the air can neither path nor climb.
 * The other jump, onto a path node higher than a step, is left alone.
 */
@Mixin(MoveControl.class)
public abstract class MixinMoveControlTrench {

    @Shadow
    @Final
    protected Mob mob;

    @ModifyVariable(method = "tick", at = @At("STORE"))
    private VoxelShape tacz_sewv$noHopInTrench(VoxelShape shape) {
        return this.mob instanceof AbstractUnit && TrenchNetworks.isTrackedCell(this.mob.getFeetBlockState())
                ? Shapes.empty() : shape;
    }
}
