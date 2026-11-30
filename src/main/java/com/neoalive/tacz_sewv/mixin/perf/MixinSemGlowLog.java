package com.neoalive.tacz_sewv.mixin.perf;

import java.io.PrintStream;

import net.nekoyuni.SimpleEnemyMod.event.client.ClientGlowRenderHandler;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

/**
 * SEM prints "Glow event triggered for: id" to stdout on every frame for every selected unit
 * (the TDT fills that set). Drops the print; the glow itself is untouched.
 */
@Mixin(value = ClientGlowRenderHandler.class, remap = false)
public abstract class MixinSemGlowLog {

    @Redirect(
            method = "onRenderLiving",
            at = @At(value = "INVOKE", target = "Ljava/io/PrintStream;println(Ljava/lang/String;)V"),
            remap = false,
            require = 0)
    private static void tacz_sewv$dropGlowPrint(PrintStream out, String line) {
    }
}
