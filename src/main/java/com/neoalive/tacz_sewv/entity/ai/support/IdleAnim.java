package com.neoalive.tacz_sewv.entity.ai.support;

import com.tacz.guns.api.item.IGun;
import net.minecraft.network.syncher.EntityDataAccessor;
import net.minecraft.network.syncher.EntityDataSerializers;
import net.minecraft.network.syncher.SynchedEntityData;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.item.ItemStack;
import net.nekoyuni.SimpleEnemyMod.entity.unit.AbstractUnit;

import com.neoalive.tacz_sewv.bridge.IPmcDowned;

/**
 * Calm on-foot idles (holstered pistol, rifle held low, slung rifle with a cigarette). The server
 * owns the timeline in four synced fields; {@code IdlePose} and {@code IdleProps} replay it.
 * Tick lengths must match {@code animations/idle.animation.json}.
 */
public final class IdleAnim {
    public static final EntityDataAccessor<Byte> CLIP =
            SynchedEntityData.defineId(AbstractUnit.class, EntityDataSerializers.BYTE);
    public static final EntityDataAccessor<Long> STARTED =
            SynchedEntityData.defineId(AbstractUnit.class, EntityDataSerializers.LONG);
    public static final EntityDataAccessor<Long> STOPPED =
            SynchedEntityData.defineId(AbstractUnit.class, EntityDataSerializers.LONG);
    public static final EntityDataAccessor<Byte> EXIT =
            SynchedEntityData.defineId(AbstractUnit.class, EntityDataSerializers.BYTE);

    public static final byte NONE = 0, PISTOL = 1, RIFLE_LOW = 2, RIFLE_SMOKE = 3;
    public static final byte EXIT_NONE = 0, EXIT_CALM = 1, EXIT_FAST = 2, EXIT_REVERSE = 3;
    /** Ticks the pose keeps fading back to SEM's after the exit clip ends. */
    public static final int TAIL_TICKS = 4;
    public static final int MID_TICKS = 80;

    private static final String NEXT_TRY = "sewv:idle_next";
    private static final String TOUCHED = "sewv:idle_touch";

    private IdleAnim() {}

    public static void define(SynchedEntityData data) {
        data.define(CLIP, NONE);
        data.define(STARTED, -1L);
        data.define(STOPPED, -1L);
        data.define(EXIT, EXIT_NONE);
    }

    public static String prefix(byte clip) {
        return switch (clip) {
            case PISTOL -> "idle_pistol";
            case RIFLE_LOW -> "idle_rifle_1";
            case RIFLE_SMOKE -> "idle_rifle_2";
            default -> null;
        };
    }

    public static int inTicks(byte clip) {
        return switch (clip) {
            case PISTOL -> 24;
            case RIFLE_LOW -> 20;
            default -> 118;
        };
    }

    public static int outTicks(byte clip) {
        return switch (clip) {
            case PISTOL -> 16;
            case RIFLE_LOW -> 15;
            default -> 40;
        };
    }

    /** Before this point of the in clip an interrupt rewinds it instead of playing the out clip. */
    static int reverseLimit(byte clip) {
        return switch (clip) {
            case PISTOL -> 14;
            case RIFLE_LOW -> 20;
            default -> 36;
        };
    }

    public static byte clip(Entity unit) {
        return unit instanceof AbstractUnit u ? u.getEntityData().get(CLIP) : NONE;
    }

    public static boolean playing(Entity unit) {
        return clip(unit) != NONE;
    }

    /** SEM's rifle stays down from the first frame until the gun is back up. */
    public static boolean blocksFire(Entity unit) {
        return playing(unit);
    }

    public static boolean exiting(AbstractUnit unit) {
        return unit.getEntityData().get(STOPPED) >= 0;
    }

    /** Drops the idle at once. Used when the unit is no longer on dry ground. */
    public static void abort(AbstractUnit unit) {
        SynchedEntityData d = unit.getEntityData();
        if (d.get(CLIP) == NONE) return;
        d.set(CLIP, NONE);
        d.set(STARTED, -1L);
        d.set(STOPPED, -1L);
        d.set(EXIT, EXIT_NONE);
    }

    /** Ticks the exit takes, start to end, at its own speed. */
    public static int exitTicks(AbstractUnit unit) {
        SynchedEntityData d = unit.getEntityData();
        byte clip = d.get(CLIP);
        byte exit = d.get(EXIT);
        if (exit == EXIT_REVERSE) return (int) Math.ceil((d.get(STOPPED) - d.get(STARTED)) / 2.0);
        return exit == EXIT_FAST ? (outTicks(clip) + 1) / 2 : outTicks(clip);
    }

    public static boolean pistol(ItemStack stack) {
        return RoleKit.isPistol(stack);
    }

    /** On foot, standing, nothing else posing the body, and a TaCZ gun SEM draws normally. */
    public static boolean eligible(AbstractUnit unit) {
        if (!unit.isAlive() || unit.isPassenger() || !UnitStance.footed(unit) || unit.isSprinting()) {
            return false;
        }
        if (unit instanceof IPmcDowned downed && downed.sewv$isDownedSynced()) return false;
        if (UnitStance.kind(unit) != UnitStance.Kind.STAND) return false;
        SynchedEntityData d = unit.getEntityData();
        if (d.get(PushSupport.CLIP) != PushSupport.NONE || d.get(UnitHolster.THROWING_GRENADE)
                || d.get(UnitHolster.MANNING_MORTAR)) {
            return false;
        }
        if (DroneControl.isLocked(unit) || MedicControl.playingHeal(unit) || MedicControl.isTreating(unit)) return false;
        if (TrenchAnim.busy(unit) || WallCover.active(unit)) return false;
        if (SupportRole.of(unit) != SupportRole.NONE) return false;
        ItemStack main = unit.getMainHandItem();
        IGun gun = IGun.getIGunOrNull(main);
        if (gun == null) return false;
        ResourceLocation id = gun.getGunId(main);
        return id == null || !id.getPath().contains("minigun");
    }

    public static boolean calm(AbstractUnit unit) {
        return unit.getTarget() == null && !unit.isInCombat() && unit.hurtTime == 0
                && unit.tickCount - unit.getLastHurtByMobTimestamp() > 200;
    }

    public static long nextTry(AbstractUnit unit) {
        return unit.getPersistentData().getLong(NEXT_TRY);
    }

    /** Read by {@link #tick} to catch an idle whose goal was dropped without stop(). */
    public static void touch(AbstractUnit unit) {
        unit.getPersistentData().putLong(TOUCHED, unit.level().getGameTime());
    }

    public static void start(AbstractUnit unit, byte clip) {
        SynchedEntityData d = unit.getEntityData();
        d.set(CLIP, clip);
        d.set(STARTED, unit.level().getGameTime());
        d.set(STOPPED, -1L);
        d.set(EXIT, EXIT_NONE);
        touch(unit);
    }

    /** Begins the way out, or speeds a calm exit already under way. */
    public static void stop(AbstractUnit unit, boolean fast) {
        SynchedEntityData d = unit.getEntityData();
        byte clip = d.get(CLIP);
        if (clip == NONE) return;
        long now = unit.level().getGameTime();
        long stopped = d.get(STOPPED);
        if (stopped >= 0) {
            if (fast && d.get(EXIT) == EXIT_CALM) {
                // Same out frame now, twice the speed from here on.
                d.set(STOPPED, now - (now - stopped) / 2);
                d.set(EXIT, EXIT_FAST);
            }
            return;
        }
        long elapsed = now - d.get(STARTED);
        byte exit;
        if (elapsed < inTicks(clip)) {
            exit = elapsed < reverseLimit(clip) ? EXIT_REVERSE : EXIT_FAST;
        } else {
            exit = fast ? EXIT_FAST : EXIT_CALM;
        }
        d.set(EXIT, exit);
        d.set(STOPPED, now);
    }

    /** Server tick: clears a finished exit, and exits any idle whose goal stopped driving it. */
    public static void tick(AbstractUnit unit) {
        if (unit.level().isClientSide) return;
        SynchedEntityData d = unit.getEntityData();
        byte clip = d.get(CLIP);
        if (clip == NONE) return;
        if (!UnitStance.footed(unit)) {
            abort(unit);
            return;
        }
        long now = unit.level().getGameTime();
        long stopped = d.get(STOPPED);
        if (stopped < 0) {
            long touched = unit.getPersistentData().getLong(TOUCHED);
            if (now - touched > 10 || !eligible(unit)) stop(unit, true);
            return;
        }
        if (now - stopped >= exitTicks(unit) + TAIL_TICKS) {
            boolean calm = d.get(EXIT) == EXIT_CALM;
            d.set(CLIP, NONE);
            d.set(STARTED, -1L);
            d.set(STOPPED, -1L);
            d.set(EXIT, EXIT_NONE);
            int rest = calm ? 60 + unit.getRandom().nextInt(100) : 100;
            unit.getPersistentData().putLong(NEXT_TRY, now + rest);
        }
    }
}
