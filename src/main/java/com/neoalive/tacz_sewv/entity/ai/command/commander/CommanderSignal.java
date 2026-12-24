package com.neoalive.tacz_sewv.entity.ai.command.commander;

import javax.annotation.Nullable;

/**
 * What a commander can see, as the raw number {@code CommanderFacts} reads. The two numbers are the default scale:
 * where the signal starts to count and where it is at full strength. A scale may run downwards, so a distance or an
 * age counts for more as it shrinks. The table can replace any of them.
 *
 * <p>Enemies are only those his side has on the contact board. Ages are game ticks, and infinite when the thing never
 * happened.
 */
public enum CommanderSignal {
    /** Always 1. */
    BASE("base", 0, 1),

    // Enemy, as counts unless noted.
    ENEMY_INFANTRY("enemyInfantry", 0, 6),
    ENEMY_LIGHT_ARMOUR("enemyLightArmour", 0, 3),
    ENEMY_ARMOUR("enemyArmour", 0, 3),
    ENEMY_HELICOPTER("enemyHelicopter", 0, 2),
    ENEMY_PLANE("enemyPlane", 0, 2),
    ENEMY_SHIP("enemyShip", 0, 2),
    /** Mortars, artillery and rocket launchers. */
    ENEMY_ARTILLERY("enemyArtillery", 0, 2),
    ENEMY_ANTI_TANK("enemyAntiTank", 0, 2),
    MONSTERS("monsters", 0, 8),
    HEAVY_CREATURE("heavyCreature", 0, 1),
    /** Blocks to the nearest enemy, twice: near is one situation, far another. */
    ENEMY_CLOSE("enemyClose", 64, 12),
    ENEMY_FAR("enemyFar", 48, 120),
    /** Blocks per second the nearest enemy gains on the platoon. */
    ENEMY_CLOSING("enemyClosing", 0, 6),
    /** Degrees between the nearest enemy and the main body of them, seen from the platoon. */
    ENEMY_ON_FLANK("enemyOnFlank", 45, 120),
    /** Most enemies within 12 blocks of one another. */
    ENEMY_CLUSTERED("enemyClustered", 1, 5),
    /** Longest time an enemy has not moved. */
    ENEMY_STATIONARY("enemyStationary", 100, 600),
    /** Share of the enemies that target nobody on his side. */
    UNNOTICED("unnoticed", 0, 1),

    // Balance.
    /** Enemies per own unit. */
    OUTNUMBERED("outnumbered", 1, 3),
    /** Share of the enemy armour nobody in the platoon can hurt. */
    OUTGUNNED("outgunned", 0, 1),
    /** 1 with enemy aircraft about and nothing to shoot at them. */
    NO_AIR_DEFENCE("noAirDefence", 0, 1),

    // Platoon.
    /** Mean share of health lost. */
    PLATOON_HURT("platoonHurt", 0.1, 0.6),
    WORST_HURT("worstHurt", 0.4, 0.9),
    DOWNED("downed", 0, 2),
    /** Share of the platoon lost in the last minute. */
    LOSSES("losses", 0, 0.5),
    PLATOON_SIZE("platoonSize", 1, 8),
    /** Share of the platoon he could order right now. */
    FREE_UNITS("freeUnits", 0, 1),
    /** Mean distance to him, in blocks. */
    SPREAD("spread", 16, 64),
    /** Mean share of small arms ammunition missing. */
    LOW_AMMO("lowAmmo", 0.5, 0.9),
    VETERANCY("veterancy", 0, 3),
    /** Men on foot. */
    INFANTRY("infantry", 0, 4),
    VEHICLES("vehicles", 0, 3),

    // Vehicles.
    VEHICLES_HURT("vehiclesHurt", 0.1, 0.7),
    /** Hulls with a broken engine, track or turret. */
    VEHICLE_DISABLED("vehicleDisabled", 0, 1),
    VEHICLE_LOW_AMMO("vehicleLowAmmo", 0.5, 0.9),
    VEHICLE_LOW_ENERGY("vehicleLowEnergy", 0.5, 0.9),
    MOVING_VEHICLE("movingVehicle", 0, 1),

    // Abilities.
    MACHINE_GUNS("machineGuns", 0, 3),
    ANTI_TANK("antiTank", 0, 2),
    ENGINEERS("engineers", 0, 2),
    MINES("mines", 0, 6),
    SANDBAGS("sandbags", 0, 2),
    /** Mortars or launchers carried in a pocket. */
    EMPLACEMENTS("emplacements", 0, 1),
    TROOPS_ABOARD("troopsAboard", 0, 4),
    /** Men still outside a hull he ordered them out of. */
    DISMOUNTED("dismounted", 0, 3),
    RADIO("radio", 0, 1),
    ARTILLERY_READY("artilleryReady", 0, 1),
    AIR_SUPPORT_READY("airSupportReady", 0, 1),

    // Time.
    IN_CONTACT("inContact", 0, 1),
    QUIET_TIME("quietTime", 200, 2400),
    RECENTLY_ATTACKED("recentlyAttacked", 200, 20),
    NO_CONTACT_TIME("noContactTime", 200, 2400),
    /** Age of the last contact once there is none. */
    CONTACT_LOST("contactLost", 900, 100),
    IDLE_TIME("idleTime", 200, 1200),
    SINCE_ORDER("sinceOrder", 100, 1200),

    // Place.
    /** Free trench or sandbag places in reach. */
    TRENCH_NEAR("trenchNear", 0, 3),
    IN_OPEN("inOpen", 0, 1),
    FOREST("forest", 0, 1),
    URBAN("urban", 0, 1),
    NIGHT("night", 0, 1),
    STORM("storm", 0, 1),
    AT_FOB("atFob", 0, 1),
    /** Blocks to the owner. */
    PLAYER_NEAR("playerNear", 96, 24),
    PLAYER_ATTACKED("playerAttacked", 200, 20),
    /** 1 with an enemy on foot in a room behind a shut door his men can reach. */
    ENEMY_INDOORS("enemyIndoors", 0, 1);

    public static final CommanderSignal[] VALUES = values();

    public final String key;
    public final double from;
    public final double full;

    CommanderSignal(String key, double from, double full) {
        this.key = key;
        this.from = from;
        this.full = full;
    }

    /** The short reason he gives when this is what tipped it. */
    public String reason() {
        return switch (this) {
            case ENEMY_INFANTRY, ENEMY_CLUSTERED, ENEMY_STATIONARY, ENEMY_CLOSE, ENEMY_FAR, ENEMY_CLOSING, ENEMY_ON_FLANK,
                    IN_CONTACT, ENEMY_INDOORS -> "enemy";
            case ENEMY_LIGHT_ARMOUR, ENEMY_ARMOUR, ENEMY_ANTI_TANK, ENEMY_ARTILLERY, ENEMY_SHIP -> "armour";
            case ENEMY_HELICOPTER, ENEMY_PLANE, NO_AIR_DEFENCE -> "aircraft";
            case MONSTERS, HEAVY_CREATURE -> "creatures";
            case UNNOTICED -> "unnoticed";
            case OUTNUMBERED, OUTGUNNED -> "outmatched";
            case PLATOON_HURT, WORST_HURT, DOWNED, LOSSES, VEHICLES_HURT, VEHICLE_DISABLED -> "losses";
            case LOW_AMMO, VEHICLE_LOW_AMMO, VEHICLE_LOW_ENERGY -> "supplies";
            case RECENTLY_ATTACKED, PLAYER_ATTACKED -> "under_fire";
            case CONTACT_LOST -> "contact_lost";
            case QUIET_TIME, NO_CONTACT_TIME, IDLE_TIME, SINCE_ORDER, DISMOUNTED -> "quiet";
            case SPREAD -> "spread";
            default -> "position";
        };
    }

    @Nullable
    public static CommanderSignal byKey(String key) {
        for (CommanderSignal s : VALUES) {
            if (s.key.equals(key)) return s;
        }
        return null;
    }
}
