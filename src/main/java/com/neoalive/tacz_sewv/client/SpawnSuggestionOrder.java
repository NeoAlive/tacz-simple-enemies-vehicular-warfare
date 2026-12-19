package com.neoalive.tacz_sewv.client;

import java.util.List;
import java.util.Locale;

/**
 * Tab-completion order for {@code /sewv spawn}. Brigadier merges suggestions alphabetically, so
 * {@code tank} and {@code technical} sort after {@code superbwarfare:} ids, and support units sort
 * ahead of the vehicle types. Literals stay first, in this order.
 */
public final class SpawnSuggestionOrder {

    private static final List<String> LITERALS = List.of(
            "ru", "us", "pmc",
            "ground", "surface", "rotor", "plane", "mortar", "tow",
            "tank", "ifv", "carrier", "technical", "anti_air", "artillery",
            "missile_system", "amphibious", "unarmed", "special",
            "commander", "medic", "engineer", "combatengineer");

    private SpawnSuggestionOrder() {}

    public static boolean applies(String command) {
        if (command == null) return false;
        String text = command.startsWith("/") ? command.substring(1) : command;
        text = text.stripLeading().toLowerCase(Locale.ROOT);
        return text.equals("sewv spawn") || text.startsWith("sewv spawn ");
    }

    /** 0 = spawn literal, 1 = coordinate, 2 = anything else (vehicle ids). */
    public static int group(String text) {
        if (text == null || text.isEmpty()) return 2;
        if (index(text) >= 0) return 0;
        char c = text.charAt(0);
        if (c == '~' || c == '-' || (c >= '0' && c <= '9')) return 1;
        return 2;
    }

    public static int index(String text) {
        if (text == null) return -1;
        return LITERALS.indexOf(text.toLowerCase(Locale.ROOT));
    }
}
