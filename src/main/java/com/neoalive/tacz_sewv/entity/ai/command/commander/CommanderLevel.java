package com.neoalive.tacz_sewv.entity.ai.command.commander;

import javax.annotation.Nullable;

/** How much a commander may do on his own. Each level includes the ones before it. Ordinals are saved: append only. */
public enum CommanderLevel {
    OFF("off"),
    /** Idle work. */
    ROUTINE("routine"),
    /** Orders during a fight. */
    COMBAT("combat"),
    /** Fire support, and what his men carry. */
    FULL("full");

    public final String key;

    CommanderLevel(String key) {
        this.key = key;
    }

    public boolean allows(CommanderLevel needed) {
        return this != OFF && this.ordinal() >= needed.ordinal();
    }

    @Nullable
    public static CommanderLevel byKey(String key) {
        for (CommanderLevel l : values()) {
            if (l.key.equals(key)) return l;
        }
        return null;
    }
}
