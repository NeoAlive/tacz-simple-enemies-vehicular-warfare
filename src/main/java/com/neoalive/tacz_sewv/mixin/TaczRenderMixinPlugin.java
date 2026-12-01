package com.neoalive.tacz_sewv.mixin;

import java.util.List;
import java.util.Set;

import net.minecraftforge.fml.loading.LoadingModList;
import org.objectweb.asm.tree.ClassNode;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.spongepowered.asm.mixin.extensibility.IMixinConfigPlugin;
import org.spongepowered.asm.mixin.extensibility.IMixinInfo;

/**
 * Skips our TaCZ render mixins when another TaCZ render optimiser is loaded. TaCZ:Accel redirects
 * the same calls with require = 1, and two redirects on one call crash whichever loses.
 * Every other mixin in the gated configs applies as before.
 */
public final class TaczRenderMixinPlugin implements IMixinConfigPlugin {

    private static final Logger LOG = LoggerFactory.getLogger("tacz_sewv");

    private static final List<String> OPTIMISERS = List.of("taczaccelerated");

    private static final Set<String> TACZ_RENDER = Set.of(
            "MixinTacz120Render",
            "MixinTaczAttachmentLod",
            "MixinTaczBoneTransform",
            "MixinTaczCubeCompile",
            "MixinTaczGunFlush",
            "MixinTaczModelFlush");

    private static Boolean yields;

    private static boolean yields() {
        if (yields == null) {
            String found = OPTIMISERS.stream()
                    .filter(id -> LoadingModList.get().getModFileById(id) != null)
                    .findFirst()
                    .orElse(null);
            yields = found != null;
            if (yields) LOG.info("TaCZ render hooks off, {} is loaded", found);
        }
        return yields;
    }

    @Override
    public void onLoad(String mixinPackage) {}

    @Override
    public String getRefMapperConfig() {
        return null;
    }

    @Override
    public boolean shouldApplyMixin(String targetClassName, String mixinClassName) {
        String simple = mixinClassName.substring(mixinClassName.lastIndexOf('.') + 1);
        return !TACZ_RENDER.contains(simple) || !yields();
    }

    @Override
    public void acceptTargets(Set<String> myTargets, Set<String> otherTargets) {}

    @Override
    public List<String> getMixins() {
        return null;
    }

    @Override
    public void preApply(String targetClassName, ClassNode targetClass, String mixinClassName, IMixinInfo mixinInfo) {}

    @Override
    public void postApply(String targetClassName, ClassNode targetClass, String mixinClassName, IMixinInfo mixinInfo) {}
}
