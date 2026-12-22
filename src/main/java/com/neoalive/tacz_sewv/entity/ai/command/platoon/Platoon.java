package com.neoalive.tacz_sewv.entity.ai.command.platoon;

import java.awt.Color;
import java.util.Arrays;
import java.util.HashSet;
import java.util.Set;
import java.util.UUID;

import com.neoalive.tacz_sewv.entity.ai.command.platoon.PlatoonRules.Domain;

/**
 * One commander's platoon as it stands this scan. {@link PlatoonRegistry} refills it every pass; the object
 * itself lives as long as the commander keeps leading, so the group id is stable.
 *
 * <p>A player-made platoon is read off {@link PlatoonRoster}. An auto one is whoever is near.
 */
public final class Platoon {

    private final int groupId;
    private final int commanderId;
    private final int colorRgb;
    private Domain domain = Domain.LAND;
    private boolean playerMade;
    private int[] memberIds = new int[0];

    /** Drivers on their way back to the commander ({@link PlatoonCohesion}). */
    final Set<Integer> rallying = new HashSet<>();

    /** Coloured by the commander's persistent UUID, so he leads the same colour after a reload. */
    Platoon(int groupId, int commanderId, UUID commanderUuid) {
        this.groupId = groupId;
        this.commanderId = commanderId;
        this.colorRgb = colorOf(commanderUuid);
    }

    void fill(Domain domain, boolean playerMade, int[] memberIds) {
        this.domain = domain;
        this.playerMade = playerMade;
        this.memberIds = memberIds;
        Arrays.sort(this.memberIds);
    }

    public int groupId() {
        return this.groupId;
    }

    public int commanderId() {
        return this.commanderId;
    }

    public int colorRgb() {
        return this.colorRgb;
    }

    public Domain domain() {
        return this.domain;
    }

    public boolean playerMade() {
        return this.playerMade;
    }

    /** Loaded members, the commander included, ascending. Do not modify. */
    public int[] memberIds() {
        return this.memberIds;
    }

    public int size() {
        return this.memberIds.length;
    }

    private static int colorOf(UUID seed) {
        float hue = (seed.getMostSignificantBits() & 0xFFFFFFFFL) / (float) 0xFFFFFFFFL;
        return Color.HSBtoRGB(hue, 0.65f, 0.95f) & 0xFFFFFF;
    }

    @Override
    public String toString() {
        return "Platoon{" + this.groupId + " " + this.domain + (this.playerMade ? " made" : " auto")
                + " commander=" + this.commanderId + " members=" + Arrays.toString(this.memberIds) + "}";
    }
}
