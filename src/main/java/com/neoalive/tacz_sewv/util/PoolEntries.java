package com.neoalive.tacz_sewv.util;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

public final class PoolEntries {

    private PoolEntries() {}

    public static boolean contains(List<String> entries, String id) {
        return entries.stream().anyMatch(id::equalsIgnoreCase);
    }

    public static List<String> combine(List<String> global, List<String> local) {
        if (global.isEmpty()) return local;
        List<String> result = new ArrayList<>(global);
        Set<String> locked = new HashSet<>();
        global.forEach(id -> locked.add(id.toLowerCase(Locale.ROOT)));
        for (String id : local) {
            if (!locked.contains(id.toLowerCase(Locale.ROOT))) result.add(id);
        }
        return result;
    }

    public static List<String> saveLocal(List<String> global, List<String> previous, List<String> edited) {
        if (global.isEmpty()) return edited;
        List<String> result = new ArrayList<>();
        edited.stream().filter(id -> !contains(global, id)).forEach(result::add);
        previous.stream().filter(id -> contains(global, id)).forEach(result::add);
        return result;
    }
}
