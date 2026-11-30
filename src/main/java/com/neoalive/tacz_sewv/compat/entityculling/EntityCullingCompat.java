package com.neoalive.tacz_sewv.compat.entityculling;

import net.minecraftforge.fml.ModList;

/**
 * Soft-compat facade for EntityCulling. Names no EntityCulling type; {@link EntityCullingHooks}
 * is resolved only when the mod is installed.
 */
public final class EntityCullingCompat {

    public static final String MODID = "entityculling";

    private EntityCullingCompat() {}

    /** Client setup. SEM marks a selected unit glowing only while drawing it, so keep them drawn. */
    public static void register() {
        if (ModList.get() != null && ModList.get().isLoaded(MODID)) {
            EntityCullingHooks.register();
        }
    }
}
