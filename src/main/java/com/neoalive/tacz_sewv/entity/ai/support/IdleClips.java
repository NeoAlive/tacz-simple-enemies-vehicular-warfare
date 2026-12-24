package com.neoalive.tacz_sewv.entity.ai.support;

/** Clip table and odds of the calm idles. No registry use, so the self check can load it. */
public final class IdleClips {
    public static final byte FIRST = 12;
    public static final byte RIFLE_CHECK = 12, RIFLE_SHOULDER = 13, RIFLE_KNEE = 14, DRINK = 15, STRETCH = 16;

    public static final String[] NAMES = {"idle_rifle_3", "idle_rifle_4", "idle_rifle_5", "idle_drink", "idle_stretch"};
    private static final int[] IN = {20, 24, 22, 36, 26};
    private static final int[] OUT = {16, 18, 18, 28, 20};
    private static final int[] REVERSE = {12, 12, 12, 14, 14};
    /** Length of the weapon check loop. */
    public static final int CHECK_LOOP = 120;
    /** Length of the drink and stretch loops. */
    public static final int LONG_LOOP = 160;

    private IdleClips() {}

    static boolean has(byte clip) {
        return clip >= FIRST && clip < FIRST + NAMES.length;
    }

    static String name(byte clip) {
        return NAMES[clip - FIRST];
    }

    public static int in(byte clip) {
        return IN[clip - FIRST];
    }

    public static int out(byte clip) {
        return OUT[clip - FIRST];
    }

    static int reverse(byte clip) {
        return REVERSE[clip - FIRST];
    }

    /** Works with either gun: a pistol is holstered, a rifle goes on its sling. */
    public static boolean anyGun(byte clip) {
        return clip == DRINK || clip == STRETCH;
    }

    public static byte pick(boolean pistol, float roll) {
        if (pistol) return roll < 0.5F ? IdleAnim.PISTOL : roll < 0.75F ? DRINK : STRETCH;
        if (roll < 0.30F) return IdleAnim.RIFLE_LOW;
        if (roll < 0.45F) return IdleAnim.RIFLE_SMOKE;
        if (roll < 0.60F) return RIFLE_SHOULDER;
        if (roll < 0.70F) return RIFLE_CHECK;
        if (roll < 0.80F) return RIFLE_KNEE;
        return roll < 0.90F ? DRINK : STRETCH;
    }

    /** Ticks in the loop. A drink or a stretch ends with its loop, after one or two of them. */
    public static int hold(byte clip, float roll) {
        return anyGun(clip) ? roll < 0.5F ? LONG_LOOP : 2 * LONG_LOOP : 200 + (int) (roll * 401);
    }
}
