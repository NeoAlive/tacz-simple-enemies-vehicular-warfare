package com.neoalive.tacz_sewv.util;

import java.util.Map;

import javax.annotation.Nullable;

/**
 * Reads SBW's raw json blobs. They are kotlinx objects, which are plain maps to Java, and a
 * primitive in them prints as itself with a string in quotes.
 */
public final class SbwJson {

    private SbwJson() {}

    public static double number(@Nullable Map<?, ?> json, String key, double fallback) {
        String raw = primitive(json, key);
        if (raw == null) return fallback;
        try {
            return Double.parseDouble(raw);
        } catch (NumberFormatException e) {
            return fallback;
        }
    }

    public static boolean flag(@Nullable Map<?, ?> json, String key, boolean fallback) {
        String raw = primitive(json, key);
        return raw == null ? fallback : Boolean.parseBoolean(raw);
    }

    public static String text(@Nullable Map<?, ?> json, String key, String fallback) {
        String raw = primitive(json, key);
        return raw == null ? fallback : raw;
    }

    @Nullable
    private static String primitive(@Nullable Map<?, ?> json, String key) {
        Object value = json == null ? null : json.get(key);
        if (value == null || value instanceof Map || value instanceof Iterable) return null;
        String raw = value.toString();
        if ("null".equals(raw)) return null;
        return raw.length() > 1 && raw.startsWith("\"") ? raw.substring(1, raw.length() - 1) : raw;
    }
}
