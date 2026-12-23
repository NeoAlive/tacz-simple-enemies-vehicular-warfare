package com.neoalive.tacz_sewv.fob;

import java.io.Reader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.Set;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;

import com.neoalive.tacz_sewv.client.fpas.BedrockClip;
import com.neoalive.tacz_sewv.client.fpas.BedrockClip.Channel;

public final class FobCampSelfCheck {
    private static final String[] BONES = {
            "unit", "head", "body", "rightArm", "leftArm", "rightLeg", "leftLeg", "rifle", "sidearm"};

    public static void main(String[] args) throws Exception {
        Map<String, BedrockClip> clips;
        try (Reader r = Files.newBufferedReader(
                Path.of("src/main/resources/assets/tacz_sewv/animations/camp.animation.json"))) {
            clips = BedrockClip.parse(r);
        }
        assert clips.size() == FobCampRules.CLIPS.length : clips.keySet();
        for (String name : FobCampRules.CLIPS) {
            BedrockClip c = clips.get(name);
            assert c != null : name;
            // Shares the sound and drag times of the standing smoke, which runs 80 ticks.
            assert name.equals("camp_smoke") ? Math.abs(c.length() - 4) < 0.01 : c.length() > 1 : name;
            for (String bone : BONES) {
                for (Channel ch : new Channel[] {Channel.ROTATION, Channel.POSITION}) {
                    float[] a = c.sample(bone, ch, 0), b = c.sample(bone, ch, c.length());
                    for (int i = 0; a != null && i < 3; i++) assert Math.abs(a[i] - b[i]) < 0.02 : name + " jumps at " + bone;
                }
            }
            assert c.sample("rifle", Channel.POSITION, 0) != null && c.sample("sidearm", Channel.POSITION, 0) != null : name;
            assert !name.endsWith("sleep") || c.sample("zzz", Channel.POSITION, 0) != null : name;
        }

        for (int k = 0; k < FobCampRules.FIRE_SPOTS; k++) {
            double[] a = FobCampRules.ring(k, FobCampRules.FIRE_SPOTS, FobCampRules.FIRE_RADIUS);
            double[] b = FobCampRules.ring(k + 1, FobCampRules.FIRE_SPOTS, FobCampRules.FIRE_RADIUS);
            assert Math.hypot(a[0] - b[0], a[1] - b[1]) > 1.5;
        }
        for (Direction d : Direction.Plane.HORIZONTAL) {
            float off = FobCampRules.yaw(d.getStepX(), d.getStepZ()) - d.toYRot();
            assert Math.abs(Math.IEEEremainder(off, 360)) < 0.01 : d;
        }

        BlockPos a = new BlockPos(3, 64, -7);
        assert FobCampRules.partner(a, Set.of(a)) == null;
        assert FobCampRules.partner(a, Set.of(a, a.above(), a.offset(1, 0, 1))) == null;
        assert FobCampRules.partner(a, Set.of(a, a.east())) == Direction.EAST;
        assert FobCampRules.partner(a, Set.of(a, a.north())) == Direction.NORTH;
        // A row of three is a bench and a square is a floor.
        Set<BlockPos> row = Set.of(a, a.east(), a.east(2));
        assert FobCampRules.partner(a, row) == null && FobCampRules.partner(a.east(), row) == null;
        assert FobCampRules.usable(a, Set.of(a)) && FobCampRules.usable(a.east(), row);
        assert !FobCampRules.usable(a, Set.of(a, a.east(), a.south(), a.east().south()));
        assert FobCampRules.groups(0) == 1 && FobCampRules.groups(7) == 3 && FobCampRules.groups(99) == FobCampRules.MAX_GROUPS;
        System.out.println("fob camp ok");
    }
}
