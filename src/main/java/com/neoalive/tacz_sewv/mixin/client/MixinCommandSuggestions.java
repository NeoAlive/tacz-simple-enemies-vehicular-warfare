package com.neoalive.tacz_sewv.mixin.client;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

import com.mojang.brigadier.suggestion.Suggestion;
import com.mojang.brigadier.suggestion.Suggestions;
import net.minecraft.client.gui.components.CommandSuggestions;
import net.minecraft.client.gui.components.EditBox;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import com.neoalive.tacz_sewv.client.SpawnSuggestionOrder;

/**
 * Brigadier sorts every suggestion alphabetically, which buries spawn categories under vehicle ids.
 * After vanilla's prefix partition, put {@code /sewv spawn} literals first.
 */
@Mixin(CommandSuggestions.class)
public abstract class MixinCommandSuggestions {

    @Shadow @Final EditBox input;

    @Inject(method = "sortSuggestions", at = @At("RETURN"), cancellable = true)
    private void tacz_sewv$spawnLiteralsFirst(
            Suggestions suggestions, CallbackInfoReturnable<List<Suggestion>> cir) {
        if (!SpawnSuggestionOrder.applies(this.input.getValue())) return;
        List<Suggestion> sorted = new ArrayList<>(cir.getReturnValue());
        sorted.sort(Comparator
                .comparingInt((Suggestion s) -> SpawnSuggestionOrder.group(s.getText()))
                .thenComparingInt(s -> {
                    int i = SpawnSuggestionOrder.index(s.getText());
                    return i < 0 ? Integer.MAX_VALUE : i;
                })
                .thenComparing(Suggestion::getText, String.CASE_INSENSITIVE_ORDER));
        cir.setReturnValue(sorted);
    }
}
