package com.neoalive.tacz_sewv.compat.embeddium;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.tacz.guns.client.model.bedrock.BedrockPolygon;
import net.minecraft.world.entity.Entity;
import net.minecraftforge.fml.ModList;

/**
 * Soft-compat facade for Embeddium. Shared code calls only this class, which names no Embeddium
 * type: every method is {@code present() && EmbeddiumHooks.x(...)}, so {@link EmbeddiumHooks} is
 * resolved only when Embeddium is installed. Client render thread only.
 */
public final class EmbeddiumCompat {

    public static final String MODID = "embeddium";

    private static Boolean present;

    private EmbeddiumCompat() {}

    public static boolean present() {
        Boolean p = present;
        if (p == null) {
            p = ModList.get() != null && ModList.get().isLoaded(MODID);
            present = p;
        }
        return p;
    }

    /** False only when Embeddium's section graph says the entity's culling box cannot be seen. */
    public static boolean entityVisible(Entity entity) {
        return !present() || EmbeddiumHooks.entityVisible(entity);
    }

    /**
     * Writes the cube through Embeddium's vertex writer. False when Embeddium is absent or the
     * consumer does not take it (a shader pack buffer), and the caller then emits as usual.
     */
    public static boolean emitQuads(BedrockPolygon[] polygons, PoseStack.Pose pose, VertexConsumer consumer,
                                    int light, int overlay, float red, float green, float blue, float alpha) {
        return present()
                && EmbeddiumHooks.emitQuads(polygons, pose, consumer, light, overlay, red, green, blue, alpha);
    }

    /** Counts nested enables; every true must be matched by a false. */
    public static void poseCaching(PoseStack stack, boolean enabled) {
        if (present()) EmbeddiumHooks.poseCaching(stack, enabled);
    }
}
