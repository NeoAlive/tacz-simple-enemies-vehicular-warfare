package com.neoalive.tacz_sewv.client;

import java.io.InputStreamReader;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.Objects;

import com.neoalive.tacz_sewv.client.fpas.BedrockClip;

/** Run with {@code ./gradlew selfCheckPushPose}. The four shove clips, no world. */
public final class PushPoseSelfCheck {

    private PushPoseSelfCheck() {}

    public static void main(String[] args) throws Exception {
        boolean ea = false;
        assert ea = true;
        if (!ea) throw new IllegalStateException("run with -ea");

        Map<String, BedrockClip> clips;
        try (Reader r = new InputStreamReader(Objects.requireNonNull(PushPoseSelfCheck.class.getResourceAsStream(
                "/assets/tacz_sewv/animations/push.animation.json")), StandardCharsets.UTF_8)) {
            clips = BedrockClip.parse(r);
        }
        BedrockClip rifle = clips.get("push_rifle");
        BedrockClip pistol = clips.get("push_pistol");
        BedrockClip idle = clips.get("push_idle");
        BedrockClip minigun = clips.get("push_minigun");
        assert rifle != null && pistol != null && idle != null && minigun != null : clips.keySet();

        // length is the last key, not animation_length
        assert near(rifle.length(), 1.25F, 1e-3F) : rifle.length();
        assert near(pistol.length(), 1.0417F, 1e-3F) : pistol.length();
        assert near(idle.length(), 0.7917F, 1e-3F) : idle.length();
        assert near(minigun.length(), 1.1667F, 1e-3F) : minigun.length();

        assert vec(rifle, "body", BedrockClip.Channel.ROTATION, 0.4167F, 10, -56, 0);
        assert vec(rifle, "rightArm", BedrockClip.Channel.POSITION, 0.4167F, -0.8F, 0, -5.4F);
        assert vec(rifle, "rightLeg", BedrockClip.Channel.ROTATION, 0.1667F, -46, -4, 0);
        assert vec(rifle, "body", BedrockClip.Channel.ROTATION, 1.25F, 0, 0, 0);

        assert vec(pistol, "rightArm", BedrockClip.Channel.ROTATION, 0.0F, 0, -6.9F, 2.3F);
        assert vec(pistol, "leftArm", BedrockClip.Channel.ROTATION, 1.0417F, 0, 6.9F, -2.3F);
        assert vec(pistol, "unit", BedrockClip.Channel.ROTATION, 0.4583F, 0, -85, 0);
        assert vec(pistol, "rightLeg", BedrockClip.Channel.ROTATION, 0.4583F, -22, 0, 90);

        assert vec(idle, "body", BedrockClip.Channel.ROTATION, 0.3333F, -26, 0, 0);
        assert vec(idle, "rightLeg", BedrockClip.Channel.POSITION, 0.3333F, -1.1F, 1.4F, -5.1F);
        assert vec(idle, "unit", BedrockClip.Channel.POSITION, 0.3333F, 0, 0, -2.6F);
        assert vec(idle, "rightArm", BedrockClip.Channel.ROTATION, 0.0F, 50.1F, -19.9F, -14.7F);
        assert vec(idle, "rightArm", BedrockClip.Channel.ROTATION, 0.7917F, 50.1F, -19.9F, -14.7F);

        assert vec(minigun, "rightArm", BedrockClip.Channel.ROTATION, 0.0F, 84.8F, -2.9F, 6.9F);
        assert vec(minigun, "leftArm", BedrockClip.Channel.ROTATION, 1.1667F, 14.9F, 6.9F, -14.3F);
        assert vec(minigun, "unit", BedrockClip.Channel.ROTATION, 0.5F, 0, 50, 0);
        assert vec(minigun, "unit", BedrockClip.Channel.POSITION, 0.5F, 0, 0, -3.6F);
    }

    private static boolean vec(BedrockClip clip, String bone, BedrockClip.Channel channel, float t,
                               float x, float y, float z) {
        float[] v = clip.sample(bone, channel, t);
        if (v == null || !near(v[0], x, 1e-3F) || !near(v[1], y, 1e-3F) || !near(v[2], z, 1e-3F)) {
            throw new AssertionError(bone + " " + channel + " @" + t + " " + (v == null ? "null"
                    : v[0] + "," + v[1] + "," + v[2]));
        }
        return true;
    }

    private static boolean near(float a, float b, float eps) {
        return Math.abs(a - b) <= eps;
    }
}
