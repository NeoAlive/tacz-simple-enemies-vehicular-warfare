package com.neoalive.tacz_sewv.mixin;

import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.ai.goal.DoorInteractGoal;
import net.nekoyuni.SimpleEnemyMod.entity.ai.goals.SmartSquadDoorGoal;
import net.nekoyuni.SimpleEnemyMod.entity.unit.AbstractUnit;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import com.neoalive.tacz_sewv.entity.ai.breach.BreachOrders;

/** A team at a door opens it itself. SEM's goal would open it early or shut it on the next man. */
@Mixin(SmartSquadDoorGoal.class)
public abstract class MixinSmartSquadDoorGoal extends DoorInteractGoal {

    private MixinSmartSquadDoorGoal(Mob mob) {
        super(mob);
    }

    @Inject(method = "canUse", at = @At("HEAD"), cancellable = true, require = 0)
    private void tacz_sewv$leaveBreachDoor(CallbackInfoReturnable<Boolean> cir) {
        if (this.mob instanceof AbstractUnit unit && BreachOrders.breaching(unit)) cir.setReturnValue(false);
    }
}
