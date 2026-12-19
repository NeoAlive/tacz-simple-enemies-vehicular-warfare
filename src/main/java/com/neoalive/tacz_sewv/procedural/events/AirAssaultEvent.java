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
 * Helicopters lifting onto a position that already has air defence: three to five rotors of one
 * faction, one or two enemy anti-air hulls on the ground.
 *
 * <p>A carrier rotor is preferred so extra seats fill and the drop can run; a pool with none
 * still deals whatever rotor it has. Anti-air is required: without it this is just helicopters
 * in a field. Sides are a coin flip among the pairings that can field both halves.
 */
public final class AirAssaultEvent extends DynamicEvent {

    public static final String ID = "air_assault";

    private static final int ROTOR_MIN = 3;
    private static final int ROTOR_VARIANCE = 3;
    private static final int ROTOR_SPACING = 16;
    /** Rotors start this far off the AA so they lift, then close. */
    private static final int APPROACH = 40;
    private static final int AA_MIN = 1;
    private static final int AA_VARIANCE = 2;
    private static final int AA_SPACING = 16;

    public AirAssaultEvent() {
        super(ID);
    }

    @Override
    public double getBaseChance() {
        return SewvConfig.AIR_ASSAULT_BASE_CHANCE.get();
    }

    @Override
    public double getFailureMultiplier() {
        return EasyMode.failureMultiplier(SewvConfig.AIR_ASSAULT_FAILURE_MULTIPLIER.get());
    }

    @Override
    public int getMinDistance() {
        return 90;
    }

    @Override
    public int getMaxDistance() {
        return 160;
    }

    @Override
    public boolean canExecute(ServerLevel level, ServerPlayer player) {
        return SewvConfig.AIR_ASSAULT_EVENTS_ENABLED.get();
    }

    @Override
    public boolean execute(ServerLevel level, ServerPlayer player, BlockPos centerPos) {
        if (!EventSpawns.placeable(level, centerPos)) return false;

        TankSpawner.TankFaction air = pickAirFaction(level);
        if (air == null) return false;
        TankSpawner.TankFaction defence = EventSpawns.opposite(air);

        boolean alongX = EventSpawns.acrossX(player, centerPos);
        int approach = level.random.nextBoolean() ? APPROACH : -APPROACH;
        int spawnedAa = 0;
        int spawnedRotors = 0;

        int aa = AA_MIN + level.random.nextInt(AA_VARIANCE);
        for (int i = 0; i < aa; i++) {
            int along = (i - aa / 2) * AA_SPACING;
            BlockPos pos = alongX ? centerPos.offset(0, 0, along) : centerPos.offset(along, 0, 0);
            if (TankSpawner.spawnFromPoolRole(level, TankSpawner.adjustHeight(level, pos), defence,
                    WorldVehiclePools.Category.GROUND, VehicleTags.Tag.ANTI_AIR) != null) {
                spawnedAa++;
            }
        }

        int rotors = ROTOR_MIN + level.random.nextInt(ROTOR_VARIANCE);
        for (int i = 0; i < rotors; i++) {
            int along = (i - rotors / 2) * ROTOR_SPACING;
            BlockPos pos = alongX
                    ? centerPos.offset(approach, 0, along)
                    : centerPos.offset(along, 0, approach);
            if (TankSpawner.spawnFromPool(level, TankSpawner.adjustHeight(level, pos), air,
                    WorldVehiclePools.Category.ROTOR, null, null, VehicleTags.Tag.CARRIER) != null) {
                spawnedRotors++;
            }
        }

        return spawnedAa > 0 && spawnedRotors > 0;
    }

    /** Air faction: one that can field rotors against the other's anti-air. */
    private static TankSpawner.TankFaction pickAirFaction(ServerLevel level) {
        boolean ruAir = TankSpawner.rotorEventsAllowed(level, TankSpawner.TankFaction.RU);
        boolean usAir = TankSpawner.rotorEventsAllowed(level, TankSpawner.TankFaction.US);
        boolean ruAa = fieldsAa(level, TankSpawner.TankFaction.RU);
        boolean usAa = fieldsAa(level, TankSpawner.TankFaction.US);
        boolean ruVsUs = ruAir && usAa;
        boolean usVsRu = usAir && ruAa;
        if (ruVsUs && usVsRu) {
            return level.random.nextBoolean() ? TankSpawner.TankFaction.RU : TankSpawner.TankFaction.US;
        }
        if (ruVsUs) return TankSpawner.TankFaction.RU;
        if (usVsRu) return TankSpawner.TankFaction.US;
        return null;
    }

    private static boolean fieldsAa(ServerLevel level, TankSpawner.TankFaction faction) {
        return TankSpawner.groundEventsAllowed(level, faction)
                && TankSpawner.hasSpawnableRole(level, faction, WorldVehiclePools.Category.GROUND, VehicleTags.Tag.ANTI_AIR);
    }
}
