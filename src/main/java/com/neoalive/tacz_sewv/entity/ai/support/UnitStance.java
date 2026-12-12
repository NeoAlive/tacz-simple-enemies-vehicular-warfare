package com.neoalive.tacz_sewv.entity.ai.support;

import java.util.Map;
import java.util.WeakHashMap;

import javax.annotation.Nullable;

import net.minecraft.network.syncher.EntityDataAccessor;
import net.minecraft.network.syncher.EntityDataSerializers;
import net.minecraft.network.syncher.SynchedEntityData;
import net.minecraft.world.entity.LivingEntity;
import net.nekoyuni.SimpleEnemyMod.entity.unit.AbstractUnit;
import net.nekoyuni.SimpleEnemyMod.entity.unit.PmcUnitEntity;
import net.nekoyuni.SimpleEnemyMod.entity.unit.RUunitEntity;
import net.nekoyuni.SimpleEnemyMod.entity.unit.USunitEntity;

import com.neoalive.tacz_sewv.bridge.IPmcDowned;

/** Autonomous on-foot kneeling and prone stance state. */
public final class UnitStance {

    public enum Kind { STAND, KNEEL, PRONE }

    public static final byte STANDING = 0;
    public static final byte KNEEL_IN = 1;
    public static final byte KNEEL = 2;
    public static final byte KNEEL_OUT = 3;
    public static final byte PRONE_IN = 4;
    public static final byte PRONE = 5;
    public static final byte PRONE_OUT = 6;

    public static final EntityDataAccessor<Byte> STATE =
            SynchedEntityData.defineId(AbstractUnit.class, EntityDataSerializers.BYTE);
    public static final EntityDataAccessor<Integer> STARTED =
            SynchedEntityData.defineId(AbstractUnit.class, EntityDataSerializers.INT);

    private static final String TAG_AUTO = "sewv:auto_stance";
    private static final int KNEEL_IN_TICKS = 14;
    private static final int KNEEL_OUT_TICKS = 12;
    private static final int PRONE_IN_TICKS = 19;
    private static final int PRONE_OUT_TICKS = 27;
    private static final Map<AbstractUnit, Integer> TARGETS = new WeakHashMap<>();

    private UnitStance() {}

    public static void tick(AbstractUnit unit) {
        if (unit.level().isClientSide()) return;
        long now = unit.level().getGameTime();
        advance(unit, now);

        byte state = state(unit);
        if (state != STANDING) {
            unit.getNavigation().stop();
            // Drop SEM's hurt-anim trigger so it cannot fire once the unit stands back up.
            if (unit.getEntityData().get(AbstractUnit.DAMAGE_ANIMATION_TICKS) > 0) {
                unit.getEntityData().set(AbstractUnit.DAMAGE_ANIMATION_TICKS, 0);
            }
        }

        LivingEntity target = unit.getTarget();
        if (!eligible(unit) || target == null || !target.isAlive()) {
            TARGETS.remove(unit);
            beginExit(unit, now);
            return;
        }
        if (state != STANDING || TARGETS.getOrDefault(unit, -1) == target.getId()) return;

        TARGETS.put(unit, target.getId());
        double distance = Math.sqrt(unit.distanceToSqr(target));
        Kind chosen = choose(distance, unit.getRandom().nextFloat(), unit.getRandom().nextFloat());
        if (chosen == Kind.KNEEL) begin(unit, KNEEL_IN, now);
        if (chosen == Kind.PRONE) begin(unit, PRONE_IN, now);
    }

    private static boolean eligible(AbstractUnit unit) {
        if (!unit.isAlive() || unit.getVehicle() != null || unit.getEntityData().get(PushSupport.CLIP) != PushSupport.NONE) {
            return false;
        }
        if (DroneControl.isLocked(unit)) return false;
        if (unit instanceof IPmcDowned downed && downed.sewv$isDownedSynced()) return false;
        if (unit instanceof PmcUnitEntity pmc) return autoEnabled(pmc);
        return unit instanceof RUunitEntity || unit instanceof USunitEntity;
    }

    static Kind choose(double distance, float distanceGate, float overrideGate) {
        if (overrideGate < 0.10F) return distance > 48.0 ? Kind.PRONE : Kind.KNEEL;
        if (distanceGate >= 0.50F || distance < 24.0) return Kind.STAND;
        return distance > 48.0 ? Kind.PRONE : Kind.KNEEL;
    }

    private static void advance(AbstractUnit unit, long now) {
        byte state = state(unit);
        long elapsed = now - started(unit);
        if (state == KNEEL_IN && elapsed >= KNEEL_IN_TICKS) begin(unit, KNEEL, now);
        else if (state == PRONE_IN && elapsed >= PRONE_IN_TICKS) begin(unit, PRONE, now);
        else if ((state == KNEEL_OUT && elapsed >= KNEEL_OUT_TICKS)
                || (state == PRONE_OUT && elapsed >= PRONE_OUT_TICKS)) {
            begin(unit, STANDING, now);
        }
    }

    private static void beginExit(AbstractUnit unit, long now) {
        byte state = state(unit);
        if (state == KNEEL) begin(unit, KNEEL_OUT, now);
        else if (state == PRONE) begin(unit, PRONE_OUT, now);
    }

    private static void begin(AbstractUnit unit, byte state, long now) {
        unit.getEntityData().set(STATE, state);
        unit.getEntityData().set(STARTED, (int) now);
    }

    public static byte state(AbstractUnit unit) {
        return unit.getEntityData().get(STATE);
    }

    public static long started(AbstractUnit unit) {
        return unit.getEntityData().get(STARTED) & 0xFFFFFFFFL;
    }

    public static Kind kind(AbstractUnit unit) {
        return switch (state(unit)) {
            case KNEEL_IN, KNEEL, KNEEL_OUT -> Kind.KNEEL;
            case PRONE_IN, PRONE, PRONE_OUT -> Kind.PRONE;
            default -> Kind.STAND;
        };
    }

    public static boolean autoEnabled(PmcUnitEntity pmc) {
        return pmc.getPersistentData().getBoolean(TAG_AUTO);
    }

    public static void setAuto(PmcUnitEntity pmc, boolean enabled) {
        pmc.getPersistentData().putBoolean(TAG_AUTO, enabled);
        if (!enabled) TARGETS.remove(pmc);
    }

    @Nullable
    public static String clip(byte state) {
        return switch (state) {
            case KNEEL_IN, KNEEL -> "kneel_in";
            case KNEEL_OUT -> "kneel_out";
            case PRONE_IN, PRONE -> "prone_in";
            case PRONE_OUT -> "prone_out";
            default -> null;
        };
    }

    public static float poseSeconds(AbstractUnit unit, float partialTick) {
        byte state = state(unit);
        return switch (state) {
            case KNEEL -> KNEEL_IN_TICKS / 20.0F;
            case PRONE -> PRONE_IN_TICKS / 20.0F;
            default -> Math.max(0.0F, (unit.level().getGameTime() - started(unit) + partialTick) / 20.0F);
        };
    }

    public static float spreadScale(AbstractUnit unit) {
        return switch (kind(unit)) {
            case KNEEL -> 1.0F / 1.2F;
            case PRONE -> 0.5F;
            case STAND -> 1.0F;
        };
    }

    public static float cooldownScale(AbstractUnit unit) {
        return switch (kind(unit)) {
            case KNEEL -> 1.2F;
            case PRONE -> 1.5F;
            case STAND -> 1.0F;
        };
    }
}
