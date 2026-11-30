package com.neoalive.tacz_sewv.compat.embeddium;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.tacz.guns.client.model.bedrock.BedrockPolygon;
import com.tacz.guns.client.model.bedrock.BedrockVertex;
import me.jellysquid.mods.sodium.client.render.SodiumWorldRenderer;
import net.caffeinemc.mods.sodium.api.util.ColorABGR;
import net.caffeinemc.mods.sodium.api.util.NormI8;
import net.caffeinemc.mods.sodium.api.vertex.buffer.VertexBufferWriter;
import net.caffeinemc.mods.sodium.api.vertex.format.common.ModelVertex;
import net.minecraft.world.entity.Entity;
import org.embeddedt.embeddium.render.matrix_stack.CachingPoseStack;
import org.joml.Matrix3f;
import org.joml.Matrix4f;
import org.joml.Vector3f;
import org.joml.Vector4f;
import org.lwjgl.system.MemoryStack;

import com.neoalive.tacz_sewv.client.perf.TaczCubeEmitter;

/** Everything that names an Embeddium type. Reached only through {@link EmbeddiumCompat}. */
final class EmbeddiumHooks {

    private static final Vector3f NORMAL = new Vector3f();
    private static final Vector4f POSITION = new Vector4f();

    private EmbeddiumHooks() {}

    static boolean entityVisible(Entity entity) {
        SodiumWorldRenderer renderer = SodiumWorldRenderer.instanceNullable();
        return renderer == null || renderer.isEntityVisible(entity);
    }

    static void poseCaching(PoseStack stack, boolean enabled) {
        if (stack instanceof CachingPoseStack caching) {
            caching.embeddium$setCachingEnabled(enabled);
        }
    }

    static boolean emitQuads(BedrockPolygon[] polygons, PoseStack.Pose pose, VertexConsumer consumer,
                             int light, int overlay, float red, float green, float blue, float alpha) {
        VertexBufferWriter writer = VertexBufferWriter.tryOf(consumer);
        if (writer == null) return false;
        Matrix4f matrix4f = pose.pose();
        Matrix3f matrix3f = pose.normal();
        int color = ColorABGR.pack(red, green, blue, alpha);
        try (MemoryStack stack = MemoryStack.stackPush()) {
            long buffer = stack.nmalloc(4 * ModelVertex.STRIDE);
            for (BedrockPolygon polygon : polygons) {
                BedrockVertex[] vertices = polygon.vertices;
                if (TaczCubeEmitter.isEmptyFace(vertices)) continue;
                NORMAL.set(polygon.normal).mul(matrix3f);
                if (vertices.length != 4) {
                    for (BedrockVertex vertex : vertices) {
                        POSITION.set(vertex.pos.x() / 16.0F, vertex.pos.y() / 16.0F, vertex.pos.z() / 16.0F, 1.0F)
                                .mul(matrix4f);
                        consumer.vertex(POSITION.x(), POSITION.y(), POSITION.z(), red, green, blue, alpha,
                                vertex.u, vertex.v, overlay, light, NORMAL.x(), NORMAL.y(), NORMAL.z());
                    }
                    continue;
                }
                int normal = NormI8.pack(NORMAL);
                long ptr = buffer;
                for (BedrockVertex vertex : vertices) {
                    POSITION.set(vertex.pos.x() / 16.0F, vertex.pos.y() / 16.0F, vertex.pos.z() / 16.0F, 1.0F)
                            .mul(matrix4f);
                    // Entity vertex layout: overlay comes before light.
                    ModelVertex.write(ptr, POSITION.x(), POSITION.y(), POSITION.z(), color, vertex.u, vertex.v,
                            overlay, light, normal);
                    ptr += ModelVertex.STRIDE;
                }
                writer.push(stack, buffer, 4, ModelVertex.FORMAT);
            }
        }
        return true;
    }
}
