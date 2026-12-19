package com.neoalive.tacz_sewv.client;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/** Headless pins for {@code /sewv spawn} tab-completion order. */
public final class SpawnSuggestionOrderSelfCheck {

    public static void main(String[] args) {
        check(SpawnSuggestionOrder.applies("/sewv spawn us"), "faction completion is a spawn command");
        check(SpawnSuggestionOrder.applies("/sewv spawn us ground "), "role completion is a spawn command");
        check(!SpawnSuggestionOrder.applies("/sewv pool"), "other commands stay vanilla");

        List<String> faction = sorted(List.of(
                "tow", "combatengineer", "ground", "medic", "surface", "mortar", "plane", "rotor", "engineer"));
        check(faction.equals(List.of(
                "ground", "surface", "rotor", "plane", "mortar", "tow", "medic", "engineer", "combatengineer")),
                "faction completion lists vehicle types before support units");

        List<String> ground = sorted(List.of(
                "superbwarfare:t_90a", "tank", "technical", "ifv", "~ ~ ~", "unarmed", "fcp:m1a2", "carrier"));
        check(ground.subList(0, 5).equals(List.of("tank", "ifv", "carrier", "technical", "unarmed")),
                "every role stays above coordinates and vehicle ids");
        check(ground.get(5).equals("~ ~ ~"), "coordinates sit between roles and ids");

        System.out.println("SpawnSuggestionOrderSelfCheck OK");
    }

    private static List<String> sorted(List<String> in) {
        List<String> out = new ArrayList<>(in);
        out.sort(Comparator
                .comparingInt(SpawnSuggestionOrder::group)
                .thenComparingInt(s -> {
                    int i = SpawnSuggestionOrder.index(s);
                    return i < 0 ? Integer.MAX_VALUE : i;
                })
                .thenComparing(String.CASE_INSENSITIVE_ORDER));
        return out;
    }

    private static void check(boolean ok, String msg) {
        if (!ok) throw new AssertionError(msg);
    }
}
