package com.neoalive.tacz_sewv.client;

import java.io.InputStreamReader;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Map;
import java.util.Objects;

import org.joml.Matrix4f;
import org.joml.Vector3f;

import com.neoalive.tacz_sewv.client.fpas.BedrockClip;
import com.neoalive.tacz_sewv.entity.ai.support.DownedClips;
import com.neoalive.tacz_sewv.entity.ai.support.IdleAnim;
import com.neoalive.tacz_sewv.entity.ai.support.IdleClips;
import com.neoalive.tacz_sewv.entity.ai.support.WallCover;

/** Run with {@code ./gradlew selfCheckPushPose}. Shove and stance clips, no world. */
public final class PushPoseSelfCheck {

    private PushPoseSelfCheck() {}

    public static void main(String[] args) throws Exception {
        boolean ea = false;
        assert ea = true;
        if (!ea) throw new IllegalStateException("run with -ea");

        try (Reader r = new InputStreamReader(Objects.requireNonNull(PushPoseSelfCheck.class.getResourceAsStream(
                "/assets/tacz_sewv/animations/wall_cover.animation.json")), StandardCharsets.UTF_8)) {
            Map<String, BedrockClip> cover = BedrockClip.parse(r);
            for (String name : new String[]{"wall_cover_rifle", "wall_cover_pistol"}) {
                BedrockClip in = Objects.requireNonNull(cover.get(name + "_in"));
                BedrockClip mid = Objects.requireNonNull(cover.get(name + "_mid"));
                BedrockClip out = Objects.requireNonNull(cover.get(name + "_out"));
                assert near(in.length() * 20, WallCover.IN, 0.001F);
                assert near(out.length() * 20, WallCover.OUT, 0.001F);
                String gun = name.endsWith("rifle") ? "rifle" : "sidearm";
                assert mid.sample(gun, BedrockClip.Channel.POSITION, 0) != null;
                assert mid.sample(gun, BedrockClip.Channel.ROTATION, 0) != null;
                checkJoin(name, in, mid);
                checkJoin(name, mid, mid);
                checkJoin(name, mid, out);
                checkJoin(name, out, in);
            }
        }

        try (Reader r = new InputStreamReader(Objects.requireNonNull(PushPoseSelfCheck.class.getResourceAsStream(
                "/assets/tacz_sewv/animations/commander.animation.json")), StandardCharsets.UTF_8)) {
            checkCommander(BedrockClip.parse(r));
        }
        try (Reader r = new InputStreamReader(Objects.requireNonNull(PushPoseSelfCheck.class.getResourceAsStream(
                "/assets/tacz_sewv/animations/idle.animation.json")), StandardCharsets.UTF_8)) {
            checkIdles(BedrockClip.parse(r));
        }
        try (Reader r = new InputStreamReader(Objects.requireNonNull(PushPoseSelfCheck.class.getResourceAsStream(
                "/assets/tacz_sewv/animations/downed.animation.json")), StandardCharsets.UTF_8)) {
            checkDowned(BedrockClip.parse(r));
        }

        Map<String, BedrockClip> clips;
        try (Reader r = new InputStreamReader(Objects.requireNonNull(PushPoseSelfCheck.class.getResourceAsStream(
                "/assets/tacz_sewv/animations/push.animation.json")), StandardCharsets.UTF_8)) {
            clips = BedrockClip.parse(r);
        }
        try (Reader r = new InputStreamReader(Objects.requireNonNull(PushPoseSelfCheck.class.getResourceAsStream(
                "/assets/tacz_sewv/animations/run.animation.json")), StandardCharsets.UTF_8)) {
            Map<String, BedrockClip> runs = BedrockClip.parse(r);
            for (String name : new String[]{"run_rifle", "run_pistol"}) {
                BedrockClip run = Objects.requireNonNull(runs.get(name), name);
                checkJoin(name, run, run);
                BedrockClip.Channel rotation = BedrockClip.Channel.ROTATION;
                assert near(run.length(), 0.6F, 0.001F) : name;
                for (int frame = 0; frame < 24; frame++) {
                    float time = run.length() * frame / 24;
                    float lean = 5.002F + run.sample("unit", rotation, time)[0];
                    float head = lean - 0.602F + run.sample("head", rotation, time)[0];
                    assert lean > 9 && lean < 15 : name;
                    assert Math.abs(head) < 4 : name;
                    if (frame % 12 == 0) {
                        float right = lean + 7.5F + run.sample("rightLeg", rotation, time)[0];
                        float left = lean - 9.998F + run.sample("leftLeg", rotation, time)[0];
                        float front = frame == 0 ? right : left;
                        float rear = frame == 0 ? left : right;
                        assert front < -15 && rear > 30 && rear > -front : name;
                    }
                }
            }
        }
        BedrockClip rifle = clips.get("push_rifle");
        BedrockClip pistol = clips.get("push_pistol");
        BedrockClip idle = clips.get("push_idle");
        BedrockClip minigun = clips.get("push_minigun");
        assert rifle != null && pistol != null && idle != null && minigun != null : clips.keySet();

        clips.forEach((name, clip) -> checkJoin(name, clip, clip));

        assert near(rifle.length(), 1.25F, 1e-3F) : rifle.length();
        assert near(pistol.length(), 1.0417F, 1e-3F) : pistol.length();
        assert near(idle.length(), 0.7917F, 1e-3F) : idle.length();
        assert near(minigun.length(), 1.1458F, 1e-3F) : minigun.length();

        assert vec(rifle, "body", BedrockClip.Channel.ROTATION, 0.4167F, 3, -4, 0);
        assert vec(rifle, "rightArm", BedrockClip.Channel.POSITION, 0.4167F, 0, 0, -4);
        assert vec(rifle, "leftLeg", BedrockClip.Channel.ROTATION, 0.4167F, -47, 0, 0);
        assert vec(rifle, "body", BedrockClip.Channel.ROTATION, 1.25F, 0, 0, 0);

        assert vec(pistol, "rightArm", BedrockClip.Channel.ROTATION, 0.0F, 0, -6.9F, 2.3F);
        assert vec(pistol, "leftArm", BedrockClip.Channel.ROTATION, 1.0417F, 0, 6.9F, -2.3F);
        assert vec(pistol, "unit", BedrockClip.Channel.ROTATION, 0.4583F, -13, 0, 0);
        assert vec(pistol, "rightLeg", BedrockClip.Channel.ROTATION, 0.4583F, -92, 0, 0);

        assert vec(idle, "body", BedrockClip.Channel.ROTATION, 0.3333F, 4, 0, 0);
        assert vec(idle, "rightArm", BedrockClip.Channel.POSITION, 0.3333F, 0, 0, -3.5F);
        assert vec(idle, "unit", BedrockClip.Channel.POSITION, 0.3333F, 0, -2.014F, -5.188F);
        assert vec(idle, "rightArm", BedrockClip.Channel.ROTATION, 0.0F, 0, 0, 0);
        assert vec(idle, "rightArm", BedrockClip.Channel.ROTATION, 0.7917F, 0, 0, 0);

        assert vec(minigun, "rightArm", BedrockClip.Channel.ROTATION, 0.0F, 57.3F, -8.6F, 6.9F);
        assert vec(minigun, "leftArm", BedrockClip.Channel.ROTATION, 1.1458F, 18.9F, 25.8F, -14.3F);
        assert vec(minigun, "unit", BedrockClip.Channel.ROTATION, 0.5F, 10, 40, 0);
        assert vec(minigun, "unit", BedrockClip.Channel.POSITION, 0.5F, -3.985F, -0.858F, -2.254F);

        try (Reader r = new InputStreamReader(Objects.requireNonNull(PushPoseSelfCheck.class.getResourceAsStream(
                "/assets/tacz_sewv/animations/stance.animation.json")), StandardCharsets.UTF_8)) {
            clips = BedrockClip.parse(r);
        }
        BedrockClip kneelIn = clips.get("kneel_in");
        BedrockClip kneelOut = clips.get("kneel_out");
        BedrockClip proneIn = clips.get("prone_in");
        BedrockClip proneOut = clips.get("prone_out");
        assert kneelIn != null && kneelOut != null && proneIn != null && proneOut != null : clips.keySet();
        checkJoin("kneel", kneelIn, kneelOut);
        checkJoin("stand", kneelOut, kneelIn);
        assert near(kneelIn.length(), 0.65F, 1e-3F);
        assert near(kneelOut.length(), 0.6F, 1e-3F);
        assert near(proneIn.length(), 0.9167F, 1e-3F);
        assert near(proneOut.length(), 1.3333F, 1e-3F);
        assert vec(kneelIn, "unit", BedrockClip.Channel.POSITION, 0.65F, 0, -5.6F, 0.4F);
        assert vec(kneelOut, "unit", BedrockClip.Channel.POSITION, 0.0F, 0, -5.6F, 0.4F);
        assert vec(proneIn, "unit", BedrockClip.Channel.ROTATION, 0.9167F, 75, 35.75F, 0);
        assert vec(proneOut, "unit", BedrockClip.Channel.ROTATION, 0.0F, 75, 35.75F, 0);
        assert kneelIn.sample("rightArm", BedrockClip.Channel.ROTATION, 0.6F) == null;
        assert kneelOut.sample("leftArm", BedrockClip.Channel.ROTATION, 0.0F) == null;

        try (Reader r = new InputStreamReader(Objects.requireNonNull(PushPoseSelfCheck.class.getResourceAsStream(
                "/assets/tacz_sewv/animations/grenade.animation.json")), StandardCharsets.UTF_8)) {
            BedrockClip toss = BedrockClip.parse(r).get("grenade_toss");
            assert near(toss.length(), 1.4667F, 1e-3F);
            assert vec(toss, "leftArm", BedrockClip.Channel.ROTATION, 1.0933F, -43, -0.75F, 0);
            checkJoin("grenade_toss", toss, toss);
        }

        try (Reader r = new InputStreamReader(Objects.requireNonNull(PushPoseSelfCheck.class.getResourceAsStream(
                "/assets/tacz_sewv/animations/drone.animation.json")), StandardCharsets.UTF_8)) {
            clips = BedrockClip.parse(r);
        }
        BedrockClip deploy = clips.get("drone_in");
        BedrockClip rise = clips.get("drone_out");
        assert deploy != null && rise != null : clips.keySet();
        assert near(deploy.length(), 2.2F, 1e-4F);
        assert near(rise.length(), 1.6F, 1e-4F);
        checkJoin("drone seated", deploy, rise);
        checkJoin("drone standing", rise, deploy);
        assert vec(deploy, "unit", BedrockClip.Channel.POSITION, 0, 0, 0, 0);
        assert vec(deploy, "monitor", BedrockClip.Channel.POSITION, 0.9F, -1.345F, -3.588F, 6.715F);
        assert vec(deploy, "monitor", BedrockClip.Channel.POSITION, 2.2F, 0, 0.039F, -7.25F);
        assert vec(deploy, "sidearm", BedrockClip.Channel.POSITION, 2.2F, -6.25F, -4.85F, 0.3F);
        assert vec(deploy, "unit", BedrockClip.Channel.POSITION, 2.2F, 0, -10.144F, 4.219F);
        assert vec(deploy, "sidearm", BedrockClip.Channel.POSITION, 1, -5.8F, -5.35F, 1.65F);
        assert vec(deploy, "sidearm", BedrockClip.Channel.ROTATION, 1, 84, 0, 0);
        assert vec(deploy, "sidearm", BedrockClip.Channel.ROTATION, 2.2F, -6, 13, 0);

        try (Reader r = new InputStreamReader(Objects.requireNonNull(PushPoseSelfCheck.class.getResourceAsStream(
                "/assets/tacz_sewv/animations/healing.animation.json")), StandardCharsets.UTF_8)) {
            clips = BedrockClip.parse(r);
        }
        BedrockClip reach = clips.get("healing_in");
        BedrockClip work = clips.get("healing_mid");
        BedrockClip withdraw = clips.get("healing_out");
        assert reach != null && work != null && withdraw != null : clips.keySet();
        assert near(reach.length(), 0.6F, 1e-4F);
        assert near(work.length(), 1.2F, 1e-4F);
        assert near(withdraw.length(), 0.55F, 1e-4F);
        checkJoin("reach", reach, work);
        checkJoin("repeat", work, work);
        checkJoin("withdraw", work, withdraw);
        checkJoin("idle", withdraw, reach);
        assert vec(work, "rightArm", BedrockClip.Channel.ROTATION, 0.3F, 22.939F, -18.862F, 3.214F);
        assert vec(work, "leftArm", BedrockClip.Channel.ROTATION, 0.6F, -5.51F, -14.769F, -9.076F);
    }

    /** Tick table matches the clips, the loops close, and every clip is reachable. */
    private static void checkIdles(Map<String, BedrockClip> clips) {
        BedrockClip low = clips.get("idle_rifle_1_in");
        for (byte clip = IdleClips.FIRST; clip < IdleClips.FIRST + IdleClips.NAMES.length; clip++) {
            String name = IdleClips.NAMES[clip - IdleClips.FIRST];
            BedrockClip in = Objects.requireNonNull(clips.get(name + "_in"), name);
            BedrockClip mid = Objects.requireNonNull(clips.get(name + "_mid"), name);
            BedrockClip out = Objects.requireNonNull(clips.get(name + "_out"), name);
            assert near(in.length() * 20, IdleClips.in(clip), 0.001F) : name;
            assert near(out.length() * 20, IdleClips.out(clip), 0.001F) : name;
            checkMeets(name + " in", in, in.length(), mid, 0);
            checkMeets(name + " loop", mid, mid.length(), mid, 0);
            checkMeets(name + " out", mid, 0, out, 0);
            checkMeets(name + " end", out, out.length(), low, 0);
            checkMeets(name + " start", in, 0, low, 0);
            assert mid.sample("rifle", BedrockClip.Channel.POSITION, 0) != null : name;
            if (IdleClips.anyGun(clip)) {
                assert mid.sample("sidearm", BedrockClip.Channel.POSITION, 0) != null : name;
                assert IdleClips.hold(clip, 0) % Math.round(mid.length() * 20) == 0 : name;
                assert IdleClips.hold(clip, 0.9F) % Math.round(mid.length() * 20) == 0 : name;
            }
            boolean rifle = false, pistol = false;
            for (int i = 0; i < 100; i++) {
                rifle |= IdleClips.pick(false, i / 100.0F) == clip;
                pistol |= IdleClips.pick(true, i / 100.0F) == clip;
            }
            assert rifle && pistol == IdleClips.anyGun(clip) : name;
        }
    }

    /** The falls start and the get ups end on the calm stance, the loops close, and the gun lies still. */
    private static void checkDowned(Map<String, BedrockClip> clips) {
        BedrockClip first = clips.get("downed_1_in");
        for (byte i = 1; i <= DownedClips.COUNT; i++) {
            String name = DownedClips.prefix(i);
            BedrockClip in = Objects.requireNonNull(clips.get(name + "_in"), name);
            BedrockClip mid = Objects.requireNonNull(clips.get(name + "_mid"), name);
            BedrockClip out = Objects.requireNonNull(clips.get(name + "_out"), name);
            assert near(in.length() * 20, DownedClips.IN, 0.001F) : name;
            assert near(out.length() * 20, DownedClips.OUT, 0.001F) : name;
            checkMeets(name + " start", in, 0, first, 0);
            checkMeets(name + " in", in, in.length(), mid, 0);
            checkMeets(name + " loop", mid, mid.length(), mid, 0);
            checkMeets(name + " out", mid, 0, out, 0);
            checkMeets(name + " end", out, out.length(), first, 0);
            // Breathing lifts the hips, and the gun has to give exactly that back.
            for (float t = 0; t < mid.length(); t += 0.25F) {
                float lift = moved(mid, "unit", BedrockClip.Channel.POSITION, t);
                for (String bone : new String[]{"unit", "rifle", "sidearm"}) {
                    assert near(moved(mid, bone, BedrockClip.Channel.ROTATION, t), 0, 0.05F) : name + " " + bone;
                    assert near(moved(mid, bone, BedrockClip.Channel.POSITION, t), lift, 0.1F) : name + " " + bone;
                }
            }
        }
        for (String bone : new String[]{"unit", "body", "head", "rightLeg", "leftLeg"}) {
            for (float v : Objects.requireNonNullElse(first.sample(bone, BedrockClip.Channel.ROTATION, 0), new float[3])) {
                assert near(v, 0, 0.05F) : bone + " " + v;
            }
        }
        assert !DownedClips.active(DownedClips.NONE, -1, 100);
        assert DownedClips.active((byte) 1, -1, 100) && DownedClips.active((byte) 1, 100, 100);
        assert !DownedClips.active((byte) 1, 100, 100 + DownedClips.OUT + DownedClips.TAIL);
    }

    private static float moved(BedrockClip clip, String bone, BedrockClip.Channel channel, float seconds) {
        float[] a = Objects.requireNonNull(clip.sample(bone, channel, 0), bone);
        float[] b = clip.sample(bone, channel, seconds);
        return (float) Math.sqrt((a[0] - b[0]) * (a[0] - b[0]) + (a[1] - b[1]) * (a[1] - b[1])
                + (a[2] - b[2]) * (a[2] - b[2]));
    }

    /** Tick constants match the clips, and every clip meets the hands behind the back pose. */
    private static void checkCommander(Map<String, BedrockClip> clips) {
        for (String name : new String[]{"commander_idle_pistol", "commander_idle_rifle"}) {
            boolean pistol = name.endsWith("pistol");
            BedrockClip in = Objects.requireNonNull(clips.get(name + "_in"), name);
            BedrockClip mid = Objects.requireNonNull(clips.get(name + "_mid"), name);
            BedrockClip out = Objects.requireNonNull(clips.get(name + "_out"), name);
            assert near(in.length() * 20, pistol ? IdleAnim.PISTOL_IN : IdleAnim.RIFLE_IN, 0.001F) : name;
            assert near(out.length() * 20, pistol ? IdleAnim.PISTOL_OUT : IdleAnim.RIFLE_OUT, 0.001F) : name;
            checkMeets(name, in, in.length(), mid, 0);
            checkMeets(name, mid, mid.length(), mid, 0);
            checkMeets(name, mid, 0, out, 0);
            checkMeets(name, out, out.length(), in, 0);
            for (int i = 1; i <= 2; i++) {
                BedrockClip order = Objects.requireNonNull(clips.get("commander_dispatch_" + i));
                checkMeets("dispatch", mid, 0, order, 0);
                checkMeets("dispatch", mid, 0, order, order.length());
            }
        }
        // The gun may not slide in the palm while it is held.
        BedrockClip draw = clips.get("commander_idle_pistol_in"), ready = clips.get("commander_idle_pistol_out");
        Vector3f grip = grip(draw, 0);
        for (float t = 0; t <= 0.42F; t += 0.02F) assert grip(draw, t).distance(grip) < 0.3F : "in " + t;
        for (float t = 0.34F; t <= 0.9F; t += 0.02F) assert grip(ready, t).distance(grip) < 0.3F : "out " + t;
        BedrockClip radio = clips.get("commander_dispatch_2");
        assert radio.sampleStep("radio", BedrockClip.Channel.SCALE, 0.1F)[0] < 0.5F;
        assert radio.sampleStep("radio", BedrockClip.Channel.SCALE, 1.5F)[0] > 0.5F;
        assert radio.sampleStep("radio", BedrockClip.Channel.SCALE, 3.2F)[0] < 0.5F;
    }

    /** Sidearm track seen from the right arm, both in unit space. */
    private static Vector3f grip(BedrockClip clip, float t) {
        float[] r = clip.sample("rightArm", BedrockClip.Channel.ROTATION, t);
        float[] p = clip.sample("rightArm", BedrockClip.Channel.POSITION, t);
        float[] g = clip.sample("sidearm", BedrockClip.Channel.POSITION, t);
        float d = (float) (Math.PI / 180);
        // Arm rest pose of the dummy, flipped to game axes like the clip.
        Matrix4f arm = new Matrix4f().translate(-3 + p[0], -(2.9089F + p[1]), 3.4377F + p[2])
                .rotateZYX((-3.214F + r[2]) * d, (-0.138F + r[1]) * d, (-96.939F + r[0]) * d);
        return arm.invert().transformPosition(new Vector3f(g[0], -g[1], g[2]));
    }

    private static Matrix4f turn(float[] r) {
        float d = (float) (Math.PI / 180);
        return new Matrix4f().rotateZYX(r[2] * d, r[1] * d, r[0] * d);
    }

    private static void checkMeets(String name, BedrockClip a, float ta, BedrockClip b, float tb) {
        for (String bone : new String[]{"unit", "body", "head", "rightArm", "leftArm", "rightLeg", "leftLeg", "sidearm", "rifle", "canteen"}) {
            for (BedrockClip.Channel channel : new BedrockClip.Channel[]{
                    BedrockClip.Channel.ROTATION, BedrockClip.Channel.POSITION}) {
                float[] x = a.sample(bone, channel, ta), y = b.sample(bone, channel, tb);
                if (x == null || y == null) continue;
                // Guns are never blended, so two spellings of one orientation meet.
                if (channel == BedrockClip.Channel.ROTATION && (bone.equals("rifle") || bone.equals("sidearm"))) {
                    assert turn(x).equals(turn(y), 0.002F) : name + " " + bone;
                    continue;
                }
                for (int i = 0; i < 3; i++) {
                    float d = Math.abs(x[i] - y[i]) % 360;
                    assert Math.min(d, 360 - d) < 0.05F : name + " " + bone + " " + channel + " " + d;
                }
            }
        }
    }

    private static void checkJoin(String name, BedrockClip from, BedrockClip to) {
        for (String bone : new String[]{"unit", "body", "head", "rightArm", "leftArm", "rightLeg", "leftLeg",
                "monitor", "sidearm", "rifle"}) {
            for (BedrockClip.Channel channel : BedrockClip.Channel.values()) {
                assert Arrays.equals(from.sample(bone, channel, from.length()), to.sample(bone, channel, 0))
                        : name + " " + bone + " " + channel;
            }
        }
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
