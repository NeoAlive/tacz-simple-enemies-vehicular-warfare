package com.neoalive.tacz_sewv.entity.ai.command.commander;

import javax.annotation.Nullable;

/** Every order a commander can give by himself. The table decides when. The level here is only its default. */
public enum CommanderOrder {
    PATROL("patrol", CommanderLevel.ROUTINE),
    SEARCH("search", CommanderLevel.ROUTINE),
    SCAVENGE("scavenge", CommanderLevel.ROUTINE),
    DIG_IN("dig_in", CommanderLevel.ROUTINE),
    ESCORT_ARMOUR("escort_armour", CommanderLevel.ROUTINE),
    FORM_UP("form_up", CommanderLevel.ROUTINE),
    /** Back into the hull he ordered them out of. */
    MOUNT_UP("mount_up", CommanderLevel.ROUTINE),

    TAKE_COVER("take_cover", CommanderLevel.COMBAT),
    SUPPRESS("suppress", CommanderLevel.COMBAT),
    FOCUS_FIRE("focus_fire", CommanderLevel.COMBAT),
    FALL_BACK("fall_back", CommanderLevel.COMBAT),
    DISMOUNT("dismount", CommanderLevel.COMBAT),
    HOLD_FIRE("hold_fire", CommanderLevel.COMBAT),

    ARTILLERY("artillery", CommanderLevel.FULL),
    AIR_STRIKE("air_strike", CommanderLevel.FULL),
    LAY_MINES("lay_mines", CommanderLevel.FULL),
    SANDBAGS("sandbags", CommanderLevel.FULL),
    EMPLACEMENT("emplacement", CommanderLevel.FULL),
    /** Into a room with a known enemy in it. */
    BREACH("breach", CommanderLevel.COMBAT);

    public static final CommanderOrder[] VALUES = values();

    public final String key;
    public final CommanderLevel level;

    CommanderOrder(String key, CommanderLevel level) {
        this.key = key;
        this.level = level;
    }

    @Nullable
    public static CommanderOrder byKey(String key) {
        for (CommanderOrder o : VALUES) {
            if (o.key.equals(key)) return o;
        }
        return null;
    }
}
