package com.neoalive.tacz_sewv.util;

import java.util.List;

import javax.annotation.Nullable;

import com.atsuishio.superbwarfare.data.gun.AmmoConsumer;

/** The round a consumer loads. SBW lists every source a shot drains, and the first is the one in the magazine. */
public final class AmmoIds {

    private AmmoIds() {}

    public static String of(@Nullable AmmoConsumer consumer) {
        List<String> sources = consumer == null ? null : consumer.getAmmo();
        String first = sources == null || sources.isEmpty() ? null : sources.get(0);
        return first == null ? "" : first;
    }
}
