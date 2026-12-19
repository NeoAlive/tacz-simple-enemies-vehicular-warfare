package com.neoalive.tacz_sewv.entity.ai.support;

import javax.annotation.Nullable;

/**
 * How an artillery-class hull is laid and fired. Pure: the id table names no Minecraft type, so
 * {@code ./gradlew selfCheckArtillery} reads it headless.
 *
 * <ul>
 *   <li>{@link #TUBE}: SBW {@code ArtilleryEntity} gun (PLZ-05, coastal guns). Single rounds,
 *       reduced charge allowed.</li>
 *   <li>{@link #ROCKET_SALVO}: rocket launcher on an {@code ArtilleryEntity} (FCP Grad, Hilux pod).
 *       Full charge only, ripple at the weapon's RPM, then displace.</li>
 *   <li>{@link #GUIDED_COORD}: FCP HIMARS. Not an {@code ArtilleryEntity}: the hull lays itself in
 *       coordinate mode and fires once the launcher is on, then displace.</li>
 * </ul>
 */
public enum ArtilleryProcedure {
    TUBE,
    ROCKET_SALVO,
    GUIDED_COORD;

    public static final String FCP_GRAD = "fcp:ural_grad";
    public static final String FCP_HILUX_POD = "fcp:toyota_hilux_rocket_pod";
    public static final String FCP_HIMARS = "fcp:himars";
    public static final String DR_M270 = "dragonrise_reforge:m270";

    /** Registry id to procedure. Unknown or null ids are {@link #TUBE}. */
    public static ArtilleryProcedure ofId(@Nullable String id) {
        if (id == null) return TUBE;
        return switch (id) {
            case FCP_GRAD, FCP_HILUX_POD, DR_M270 -> ROCKET_SALVO;
            case FCP_HIMARS -> GUIDED_COORD;
            default -> TUBE;
        };
    }

    public static boolean m270(@Nullable String id) {
        return DR_M270.equals(id);
    }

    /** Fires a magazine as one salvo and then displaces. */
    public boolean salvo() {
        return this != TUBE;
    }

    /** Solved from the gun's own ballistics (as opposed to a self-laying hull). */
    public boolean ballistic() {
        return this != GUIDED_COORD;
    }
}
