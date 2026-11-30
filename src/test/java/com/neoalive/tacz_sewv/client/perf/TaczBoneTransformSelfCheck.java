package com.neoalive.tacz_sewv.client.perf;

import java.util.Random;

import com.mojang.blaze3d.vertex.PoseStack;
import com.tacz.guns.client.model.bedrock.BedrockPart;
import org.joml.Matrix3f;
import org.joml.Matrix4f;
import org.joml.Quaternionf;

/**
 * Pins {@link BoneTransform} to TaCZ's own {@code translateAndRotateAndScale}: same pose and normal
 * matrices within float noise relative to the matrix, including bones with some rotations at zero.
 * A mirrored scale makes vanilla blow the normal matrix up in both paths, hence the relative bound.
 */
public final class TaczBoneTransformSelfCheck {

    private static final float TOLERANCE = 1.0E-4F;

    public static void main(String[] args) {
        Random random = new Random(424242L);
        for (int i = 0; i < 2000; i++) {
            BedrockPart part = new BedrockPart("bone" + i);
            part.offsetX = range(random, 2.0F);
            part.offsetY = range(random, 2.0F);
            part.offsetZ = range(random, 2.0F);
            part.x = range(random, 24.0F);
            part.y = range(random, 24.0F);
            part.z = range(random, 24.0F);
            part.xRot = zeroOr(random, range(random, 3.2F));
            part.yRot = zeroOr(random, range(random, 3.2F));
            part.zRot = zeroOr(random, range(random, 3.2F));
            part.additionalQuaternion = i % 3 == 0 ? new Quaternionf()
                    : new Quaternionf().rotateXYZ(range(random, 1.0F), range(random, 1.0F), range(random, 1.0F));
            part.xScale = i % 4 == 0 ? 1.0F : 0.5F + random.nextFloat();
            part.yScale = i % 4 == 0 ? 1.0F : 0.5F + random.nextFloat();
            part.zScale = i % 5 == 0 ? -1.0F : 0.5F + random.nextFloat();

            PoseStack reference = seeded(random.nextLong());
            part.translateAndRotateAndScale(reference);
            PoseStack fast = seeded(lastSeed);
            BoneTransform.apply(fast, part.offsetX, part.offsetY, part.offsetZ, part.x, part.y, part.z,
                    part.xRot, part.yRot, part.zRot, part.additionalQuaternion, part.xScale, part.yScale, part.zScale);

            compare("pose " + i, reference.last().pose(), fast.last().pose());
            compare("normal " + i, reference.last().normal(), fast.last().normal());
        }
        System.out.println("TaczBoneTransformSelfCheck OK");
    }

    private static long lastSeed;

    /** A parent pose like a gun layer's, so the bone composes onto something non-trivial. */
    private static PoseStack seeded(long seed) {
        lastSeed = seed;
        Random random = new Random(seed);
        PoseStack stack = new PoseStack();
        stack.translate(range(random, 5.0F), range(random, 5.0F), range(random, 5.0F));
        stack.mulPose(new Quaternionf().rotateYXZ(range(random, 3.0F), range(random, 3.0F), range(random, 3.0F)));
        stack.scale(1.0F, -1.0F, -1.0F);
        return stack;
    }

    private static float range(Random random, float half) {
        return (random.nextFloat() * 2.0F - 1.0F) * half;
    }

    private static float zeroOr(Random random, float value) {
        return random.nextInt(3) == 0 ? 0.0F : value;
    }

    private static void compare(String what, Matrix4f expected, Matrix4f got) {
        float scale = 1.0F;
        for (int c = 0; c < 4; c++) {
            for (int r = 0; r < 4; r++) scale = Math.max(scale, Math.abs(expected.get(c, r)));
        }
        for (int c = 0; c < 4; c++) {
            for (int r = 0; r < 4; r++) {
                if (Math.abs(expected.get(c, r) - got.get(c, r)) > TOLERANCE * scale) {
                    throw new AssertionError(what + " differs at " + c + "," + r + ": " + expected + " vs " + got);
                }
            }
        }
    }

    private static void compare(String what, Matrix3f expected, Matrix3f got) {
        float scale = 1.0F;
        for (int c = 0; c < 3; c++) {
            for (int r = 0; r < 3; r++) scale = Math.max(scale, Math.abs(expected.get(c, r)));
        }
        for (int c = 0; c < 3; c++) {
            for (int r = 0; r < 3; r++) {
                if (Math.abs(expected.get(c, r) - got.get(c, r)) > TOLERANCE * scale) {
                    throw new AssertionError(what + " differs at " + c + "," + r + ": " + expected + " vs " + got);
                }
            }
        }
    }

    private TaczBoneTransformSelfCheck() {}
}
