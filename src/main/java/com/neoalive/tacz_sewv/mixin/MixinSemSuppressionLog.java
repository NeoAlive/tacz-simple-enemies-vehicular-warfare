package com.neoalive.tacz_sewv.mixin;

import net.nekoyuni.SimpleEnemyMod.entity.ai.suppression.CombatSuppressionManager;
import net.nekoyuni.SimpleEnemyMod.scenario.SemScenarioRuntimeManager;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * SEM walks a map of every recent shooter and target pair for each suppressed unit, only to decide
 * whether to write a scenario log line. The log drops that line unless a scenario runs. Measured at
 * 22% of the server thread in a 400 unit battle.
 */
@Mixin(value = CombatSuppressionManager.class, remap = false)
public abstract class MixinSemSuppressionLog {

    @Inject(method = "shouldLogSuppressionApplied", at = @At("HEAD"), cancellable = true, require = 0)
    private static void tacz_sewv$onlyInScenario(CallbackInfoReturnable<Boolean> cir) {
        if (!SemScenarioRuntimeManager.get().isRunning()) cir.setReturnValue(false);
    }
}
