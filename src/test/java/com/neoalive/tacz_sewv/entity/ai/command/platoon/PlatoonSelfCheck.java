package com.neoalive.tacz_sewv.entity.ai.command.platoon;

import java.util.Arrays;
import java.util.List;
import java.util.UUID;

import com.neoalive.tacz_sewv.entity.ai.command.platoon.PlatoonRules.Domain;
import com.neoalive.tacz_sewv.entity.ai.command.platoon.PlatoonRules.Element;
import com.neoalive.tacz_sewv.entity.ai.command.platoon.PlatoonRules.Leader;

/** Headless check of who an auto platoon takes and keeps, and of the leash. */
public final class PlatoonSelfCheck {

    private static final UUID ME = new UUID(0, 1);
    private static final UUID OTHER = new UUID(0, 2);
    private static final double R = 30.0;

    public static void main(String[] args) {
        boolean on = false;
        assert on = true;
        if (!on) throw new IllegalStateException("run with -ea, or this checks nothing");

        Leader a = new Leader(1, ME, Domain.LAND, 0, 0);
        Leader b = new Leader(2, ME, Domain.LAND, 40, 0);

        same(deal(8, List.of(a), man(10, 5, -1), new Element(11, OTHER, Domain.LAND, 5, 0, false, -1),
                new Element(12, ME, Domain.SURFACE, 5, 0, false, -1)), 0, -1, -1);
        same(deal(8, List.of(a, b), man(10, 15, -1), man(11, 25, -1)), 0, 1);
        // The commander takes a slot, the nearest get the rest.
        same(deal(3, List.of(a), man(10, 20, -1), man(11, 5, -1), man(12, 10, -1)), -1, 0, 0);
        // A member is kept past the leash and ahead of a nearer newcomer, until it is too far.
        same(deal(8, List.of(a), man(10, 50, 1), man(11, 40, -1), man(12, 70, 1)), 0, -1, -1);
        same(deal(2, List.of(a), man(10, 28, 1), man(11, 3, -1)), 0, -1);
        same(deal(8, List.of(a, b), man(10, 25, 1)), 0);
        // A helicopter joins like anyone but is kept much further out.
        same(deal(8, List.of(a), heli(10, 100, 1), heli(11, 100, -1), heli(12, 200, 1)), 0, -1, -1);

        // Two scans in a row agree: nobody flaps between two full commanders.
        Element[] crowd = new Element[8];
        for (int i = 0; i < crowd.length; i++) crowd[i] = man(10 + i, 5 * i, -1);
        int[] first = deal(4, List.of(a, b), crowd);
        for (int i = 0; i < crowd.length; i++) crowd[i] = man(10 + i, 5 * i, first[i] < 0 ? -1 : first[i] + 1);
        same(deal(4, List.of(a, b), crowd), first);

        assert !PlatoonRules.rally(false, 29, R) && PlatoonRules.rally(false, 31, R) : "starts past the leash";
        assert PlatoonRules.rally(true, 16, R) && !PlatoonRules.rally(true, 14, R) : "stops halfway in";

        System.out.println("platoon self-check: OK");
    }

    private static Element man(int id, double x, int previous) {
        return new Element(id, ME, Domain.LAND, x, 0, false, previous);
    }

    private static Element heli(int id, double x, int previous) {
        return new Element(id, ME, Domain.LAND, x, 0, true, previous);
    }

    private static int[] deal(int slots, List<Leader> leaders, Element... elements) {
        return PlatoonRules.deal(leaders, List.of(elements), R, slots);
    }

    private static void same(int[] got, int... want) {
        assert Arrays.equals(got, want) : Arrays.toString(got) + " want " + Arrays.toString(want);
    }
}
