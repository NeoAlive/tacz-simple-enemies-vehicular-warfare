package com.neoalive.tacz_sewv.entity.ai.support;

/**
 * Clip table of the downed sets in {@code animations/downed.animation.json}: 1 on the back, 2 curled
 * on the side, 3 face down. No registry use, so the self check can load it.
 */
public final class DownedClips {
    public static final byte NONE = 0, FACE_DOWN = 3;
    public static final int COUNT = 3;
    public static final int IN = 28, OUT = 40;
    /** Ticks the pose keeps fading back to SEM's after the get up clip. */
    public static final int TAIL = 4;
    /** A prone unit is already on the ground, so it joins the face down fall as it lands. */
    public static final int PRONE_SKIP = 19;

    private DownedClips() {}

    public static String prefix(byte clip) {
        return "downed_" + clip;
    }

    /** True while the unit is down or still getting up. {@code risen} is -1 until it is revived. */
    public static boolean active(byte clip, long risen, long now) {
        return clip != NONE && (risen < 0 || now - risen < OUT + TAIL);
    }
}
