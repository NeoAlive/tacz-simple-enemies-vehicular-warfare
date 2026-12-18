package com.neoalive.tacz_sewv.mixin.compat;

import org.spongepowered.asm.mixin.Mixin;

/** Empty on purpose: {@code GunfireOverhaulMixinPlugin.preApply} does the work. */
@Mixin(targets = "com.atsuishio.superbwarfare.data.gun.AmmoConsumer", remap = false)
public abstract class MixinAmmoConsumerOpen {}
