package com.neoalive.tacz_sewv.client.perf;

import com.mojang.blaze3d.vertex.PoseStack;
import org.joml.Quaternionf;

/**
 * TaCZ's bone transform without its per-bone allocations. TaCZ applies Axis ZP, YP, XP rotations as
 * three quaternions; one rotateZYX on the pose and normal matrices is the same rotation with no
 * objects created. Translates, the extra quaternion and the scale run as TaCZ runs them.
 */
public final class BoneTransform {

    private BoneTransform() {}

    public static void apply(PoseStack stack, float offsetX, float offsetY, float offsetZ, float x, float y,
                             float z, float xRot, float yRot, float zRot, Quaternionf additional, float xScale,
                             float yScale, float zScale) {
        stack.translate(offsetX, offsetY, offsetZ);
        stack.translate(x / 16.0F, y / 16.0F, z / 16.0F);
        if (zRot != 0.0F || yRot != 0.0F || xRot != 0.0F) {
            PoseStack.Pose last = stack.last();
            last.pose().rotateZYX(zRot, yRot, xRot);
            last.normal().rotateZYX(zRot, yRot, xRot);
        }
        stack.mulPose(additional);
        stack.scale(xScale, yScale, zScale);
    }
}
