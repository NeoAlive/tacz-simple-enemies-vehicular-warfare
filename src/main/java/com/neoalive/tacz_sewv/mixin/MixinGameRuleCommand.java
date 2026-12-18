package com.neoalive.tacz_sewv.mixin;

import net.minecraft.commands.CommandSourceStack;
import net.minecraft.network.chat.Component;
import net.minecraft.server.commands.GameRuleCommand;
import net.minecraft.world.level.GameRules;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import com.neoalive.tacz_sewv.config.ServerSettings;

@Mixin(GameRuleCommand.class)
public abstract class MixinGameRuleCommand {

    @Inject(method = "queryRule", at = @At("HEAD"), cancellable = true)
    private static void tacz_sewv$showEffectiveDefault(CommandSourceStack source, GameRules.Key<?> key,
                                                      CallbackInfoReturnable<Integer> cir) {
        if (!(source.getServer().getGameRules().getRule(key) instanceof GameRules.BooleanValue rule)) return;
        boolean effective = ServerSettings.gameRule(key, rule.get());
        if (effective == rule.get()) return;
        source.sendSuccess(() -> Component.translatable("commands.gamerule.query", key.getId(),
                Boolean.toString(effective)), false);
        cir.setReturnValue(effective ? 1 : 0);
    }
}
