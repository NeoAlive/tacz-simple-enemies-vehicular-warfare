package com.neoalive.tacz_sewv.procedural.events;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.nekoyuni.SimpleEnemyMod.procedural.events.system.DynamicEvent;

import com.neoalive.tacz_sewv.config.EasyMode;
import com.neoalive.tacz_sewv.config.SewvConfig;
import com.neoalive.tacz_sewv.spawn.TankSpawner;
import com.neoalive.tacz_sewv.util.VehicleTags;
import com.neoalive.tacz_sewv.util.WorldVehiclePools;

/**
 * A soft column already under fire: three unarmed hulls with a technical at each end, and two or
 * three enemy tanks in a parallel screen a few blocks off the flank.
 *
 * <p>The roles are required, not preferred. A missing unarmed, technical or tank declines the roll
 * rather than dealing whatever the pool has, which would turn this into a second large combat.
 * Sides are a coin flip among the pairings that can actually field both halves.
 */
public final class ColumnAmbushEvent extends DynamicEvent {

    public static final String ID = "column_ambush";

    private static final int COLUMN = 5;
    private static final int COLUMN_SPACING = 16;
    /** Clear of a truck's beam, close enough that the tanks are already on the column. */
    private static final int SCREEN_OFFSET = 12;
    private static final int TANK_MIN = 2;
    private static final int TANK_VARIANCE = 2;

    public ColumnAmbushEvent() {
        super(ID);
    }

    @Override
    public double getBaseChance() {
        return SewvConfig.COLUMN_AMBUSH_BASE_CHANCE.get();
    }

    @Override
    public double getFailureMultiplier() {
        return EasyMode.failureMultiplier(SewvConfig.COLUMN_AMBUSH_FAILURE_MULTIPLIER.get());
    }

    @Override
    public int getMinDistance() {
        return 90;
    }

    @Override
    public int getMaxDistance() {
        return 150;
    }

    @Override
    public boolean canExecute(ServerLevel level, ServerPlayer player) {
        return SewvConfig.COLUMN_AMBUSH_EVENTS_ENABLED.get();
    }

    @Override
    public boolean execute(ServerLevel level, ServerPlayer player, BlockPos centerPos) {
        if (!EventSpawns.placeable(level, centerPos)) return false;

        TankSpawner.TankFaction column = pickColumnFaction(level);
        if (column == null) return false;
        TankSpawner.TankFaction ambush = EventSpawns.opposite(column);

        boolean alongX = EventSpawns.acrossX(player, centerPos);
        int screen = level.random.nextBoolean() ? SCREEN_OFFSET : -SCREEN_OFFSET;
        int spawnedColumn = 0;
        int spawnedTanks = 0;

        for (int i = 0; i < COLUMN; i++) {
            int along = (i - COLUMN / 2) * COLUMN_SPACING;
            BlockPos pos = alongX ? centerPos.offset(along, 0, 0) : centerPos.offset(0, 0, along);
            VehicleTags.Tag role = (i == 0 || i == COLUMN - 1) ? VehicleTags.Tag.TECHNICAL : VehicleTags.Tag.UNARMED;
            if (TankSpawner.spawnFromPoolRole(level, TankSpawner.adjustHeight(level, pos), column,
                    WorldVehiclePools.Category.GROUND, role) != null) {
                spawnedColumn++;
            }
        }

        int tanks = TANK_MIN + level.random.nextInt(TANK_VARIANCE);
        for (int i = 0; i < tanks; i++) {
            int along = (i - tanks / 2) * COLUMN_SPACING;
            BlockPos pos = alongX
                    ? centerPos.offset(along, 0, screen)
                    : centerPos.offset(screen, 0, along);
            if (TankSpawner.spawnFromPoolRole(level, TankSpawner.adjustHeight(level, pos), ambush,
                    WorldVehiclePools.Category.GROUND, VehicleTags.Tag.TANK) != null) {
                spawnedTanks++;
            }
        }

        return spawnedColumn > 0 && spawnedTanks > 0;
    }

    /** Column faction: one that can field unarmed and technical hulls against the other's tanks. */
    private static TankSpawner.TankFaction pickColumnFaction(ServerLevel level) {
        boolean ruCol = fieldsColumn(level, TankSpawner.TankFaction.RU);
        boolean usCol = fieldsColumn(level, TankSpawner.TankFaction.US);
        boolean ruTank = fieldsTanks(level, TankSpawner.TankFaction.RU);
        boolean usTank = fieldsTanks(level, TankSpawner.TankFaction.US);
        boolean ruVsUs = ruCol && usTank;
        boolean usVsRu = usCol && ruTank;
        if (ruVsUs && usVsRu) {
            return level.random.nextBoolean() ? TankSpawner.TankFaction.RU : TankSpawner.TankFaction.US;
        }
        if (ruVsUs) return TankSpawner.TankFaction.RU;
        if (usVsRu) return TankSpawner.TankFaction.US;
        return null;
    }

    private static boolean fieldsColumn(ServerLevel level, TankSpawner.TankFaction faction) {
        return TankSpawner.groundEventsAllowed(level, faction)
                && TankSpawner.hasSpawnableRole(level, faction, WorldVehiclePools.Category.GROUND, VehicleTags.Tag.UNARMED)
                && TankSpawner.hasSpawnableRole(level, faction, WorldVehiclePools.Category.GROUND, VehicleTags.Tag.TECHNICAL);
    }

    private static boolean fieldsTanks(ServerLevel level, TankSpawner.TankFaction faction) {
        return TankSpawner.groundEventsAllowed(level, faction)
                && TankSpawner.hasSpawnableRole(level, faction, WorldVehiclePools.Category.GROUND, VehicleTags.Tag.TANK);
    }
}
