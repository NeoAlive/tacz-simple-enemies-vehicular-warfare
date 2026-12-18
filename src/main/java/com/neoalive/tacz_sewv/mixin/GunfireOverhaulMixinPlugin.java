package com.neoalive.tacz_sewv.mixin;

import org.objectweb.asm.Opcodes;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.FieldNode;
import org.spongepowered.asm.mixin.extensibility.IMixinInfo;

/**
 * Gunfire Overhaul reads {@code AmmoConsumer.type} from its GunItem mixin, a field that is
 * private in SBW 0.8.9.x. Widening it here keeps both mods working.
 */
public final class GunfireOverhaulMixinPlugin extends AbstractSoftDepMixinPlugin {

    @Override
    protected String modId() {
        return "gunfireoverhaul";
    }

    @Override
    public void preApply(String targetClassName, ClassNode targetClass, String mixinClassName, IMixinInfo mixinInfo) {
        for (FieldNode field : targetClass.fields) {
            if ("type".equals(field.name)) {
                field.access = (field.access & ~(Opcodes.ACC_PRIVATE | Opcodes.ACC_PROTECTED)) | Opcodes.ACC_PUBLIC;
            }
        }
    }
}
