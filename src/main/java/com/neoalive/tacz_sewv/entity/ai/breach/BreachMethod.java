package com.neoalive.tacz_sewv.entity.ai.breach;

/** How a stacked team opens the door. */
public enum BreachMethod {
    KICK("kick"),
    /** Kick, then a frag before anybody goes in. */
    FRAG("frag"),
    QUIET("quiet");

    public final String key;

    BreachMethod(String key) {
        this.key = key;
    }
}
