package com.neoalive.tacz_sewv.compat.ia;

import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.world.entity.Entity;

/** Client half of {@link IaCompat}: no IA types here either, and only client code calls it. */
public final class IaClientCompat {

    private IaClientCompat() {}

    /**
     * From a SEM unit model's setupAnim TAIL: when IA is about to pose {@code entity} as a scene actor,
     * gives the model a player rest pose for that one draw. See {@link IaPoseBridge}.
     */
    public static void poseBridge(Entity entity, ModelPart fakeRoot) {
        if (IaCompat.present()) IaPoseBridge.apply(entity, fakeRoot);
    }

    /** {@code entity} is being drawn as an IA scene actor right now. */
    public static boolean drawingActor(Entity entity) {
        return IaCompat.present() && IaPoseBridge.isActor(entity);
    }
}
