package com.neoalive.tacz_sewv.entity.ai.support;

import net.minecraft.nbt.CompoundTag;
import net.nekoyuni.SimpleEnemyMod.entity.unit.AbstractUnit;
import net.nekoyuni.SimpleEnemyMod.entity.unit.PmcUnitEntity;

/**
 * Whether a carrier puts its squad out on contact. RU/US always do. A PMC does unless the
 * player turned Auto Dismount off; a missing tag is on.
 */
public final class AutoDismount {

    private static final String TAG = "sewv:auto_dismount";

    private AutoDismount() {}

    public static boolean allows(AbstractUnit unit) {
        if (unit instanceof PmcUnitEntity pmc) return autoEnabled(pmc);
        return true;
    }

    public static boolean autoEnabled(PmcUnitEntity pmc) {
        CompoundTag tag = pmc.getPersistentData();
        return !tag.contains(TAG) || tag.getBoolean(TAG);
    }

    public static void setAuto(PmcUnitEntity pmc, boolean enabled) {
        pmc.getPersistentData().putBoolean(TAG, enabled);
    }
}
