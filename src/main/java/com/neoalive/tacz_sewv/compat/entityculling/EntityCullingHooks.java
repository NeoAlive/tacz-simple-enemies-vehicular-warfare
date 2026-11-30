package com.neoalive.tacz_sewv.compat.entityculling;

import com.mojang.logging.LogUtils;
import dev.tr7zw.entityculling.EntityCullingModBase;
import dev.tr7zw.entityculling.access.Cullable;
import net.nekoyuni.SimpleEnemyMod.client.system.ClientGlowManager;
import org.slf4j.Logger;

/** Everything that names an EntityCulling type. Reached only through {@link EntityCullingCompat}. */
final class EntityCullingHooks {

    private static final Logger LOGGER = LogUtils.getLogger();

    private EntityCullingHooks() {}

    static void register() {
        EntityCullingModBase base = EntityCullingModBase.instance;
        if (base == null) {
            LOGGER.warn("EntityCulling is loaded but not initialised; selected units may be culled");
            return;
        }
        // Runs on EntityCulling's cull thread; a stale read only delays the exemption one pass.
        // A whitelisted entity is skipped by the cull pass, so a culled flag set before it was
        // selected would stick. Clear it here.
        base.addDynamicEntityWhitelist(entity -> {
            if (!ClientGlowManager.shouldGlow(entity.getId())) return false;
            if (entity instanceof Cullable cullable) cullable.setCulled(false);
            return true;
        });
    }
}
