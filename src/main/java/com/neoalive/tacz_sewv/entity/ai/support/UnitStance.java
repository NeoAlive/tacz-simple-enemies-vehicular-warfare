package com.neoalive.tacz_sewv.entity.ai.support;

import java.util.UUID;

import javax.annotation.Nullable;

import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.syncher.EntityDataAccessor;
import net.minecraft.network.syncher.EntityDataSerializers;
import net.minecraft.network.syncher.SynchedEntityData;
import net.minecraft.world.entity.EntityDimensions;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.attributes.AttributeInstance;
import net.minecraft.world.entity.ai.attributes.AttributeModifier;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.pathfinder.Node;
import net.minecraft.world.level.pathfinder.Path;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.nekoyuni.SimpleEnemyMod.entity.ai.goals.TacticalManeuverGoal;
import net.nekoyuni.SimpleEnemyMod.entity.unit.AbstractUnit;
import net.nekoyuni.SimpleEnemyMod.entity.unit.PmcUnitEntity;
import net.nekoyuni.SimpleEnemyMod.entity.unit.RUunitEntity;
import net.nekoyuni.SimpleEnemyMod.entity.unit.USunitEntity;
import net.nekoyuni.SimpleEnemyMod.entity.unit.util.SoldierState;

import com.neoalive.tacz_sewv.block.EmplacementBlock;
import com.neoalive.tacz_sewv.block.TrenchNetworks;
import com.neoalive.tacz_sewv.bridge.IEntrenched;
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
    /** From a knee the drop starts part way into the clip, not from standing. */
    private static final int KNEEL_TO_PRONE_SKIP = 7;
    /** Settled pose, not counting the in or out clip. */
    private static final int HOLD_MIN = 40;
    private static final int HOLD_MAX = 200;
    private static final int COOLDOWN_MIN = 40;
    private static final int COOLDOWN_MAX = 100;
    private static final int STAND_WAIT_MIN = 20;
    private static final int STAND_WAIT_MAX = 60;

    /** Holds a unit in place while it is down or getting up. Its path survives, so it walks once it stands. */
    private static final AttributeModifier ROOT = new AttributeModifier(
            UUID.fromString("5b1f0c6e-9a34-4f0d-8c55-2e7d41b9a603"), "sewv_stance_root",
            -1.0D, AttributeModifier.Operation.MULTIPLY_TOTAL);

    private Commit commit;
    /** A goal owns the pose while set, and the unit may still walk. Null is automatic. */
    @Nullable
    private Kind ordered;
    private int body = -1;

    public interface Holder {
        UnitStance sewv$stance();
    }

    private static UnitStance of(AbstractUnit unit) {
        return ((Holder) unit).sewv$stance();
    }

    /** This pose until told otherwise, null hands the pose back to the automatic roll. */
    public static void order(AbstractUnit unit, @Nullable Kind kind) {
        UnitStance own = of(unit);
        if (own.ordered == kind) return;
        own.ordered = kind;
        own.commit = null;
    }

    /** Both sides. The box follows the synced pose, and a turn while down updates the shift. */
    public static void applyBody(AbstractUnit unit) {
        int key = bodyKey(unit);
        UnitStance own = of(unit);
        if (own.body != key) {
            own.body = key;
            unit.refreshDimensions();
            return;
        }
        if (key <= 1) return;
        EntityDimensions dims = unit.getDimensions(unit.getPose());
        AABB shifted = shiftBox(unit, dims.makeBoundingBox(unit.position()));
        if (shifted != null) unit.setBoundingBox(shifted);
    }

    public static void tick(AbstractUnit unit) {
        if (unit.level().isClientSide()) return;
        UnitStance own = of(unit);
        boolean moving = moving(unit);
        own.step(unit, moving);
        root(unit, state(unit) != STANDING && (own.ordered == null || moving));
    }

    private static void root(AbstractUnit unit, boolean hold) {
        AttributeInstance speed = unit.getAttribute(Attributes.MOVEMENT_SPEED);
        if (speed == null || hold == (speed.getModifier(ROOT.getId()) != null)) return;
        if (hold) speed.addTransientModifier(ROOT);
        else speed.removeModifier(ROOT.getId());
    }

    /**
     * On its way somewhere. A path that ends in the unit's own column is a goal asking again after arrival, and
     * SEM's combat sidestep is only filler: the unit drops it to take a stance.
     */
    private static boolean moving(AbstractUnit unit) {
        Path path = unit.getNavigation().getPath();
        if (path == null || path.isDone()) return false;
        Node end = path.getEndNode();
        if (end == null || end.x == unit.getBlockX() && end.z == unit.getBlockZ()) return false;
        return unit.getSoldierState() != SoldierState.ENGAGE || unit.goalSelector.getRunningGoals()
                .noneMatch(goal -> goal.getGoal() instanceof TacticalManeuverGoal);
    }

    private void step(AbstractUnit unit, boolean moving) {
        long now = unit.level().getGameTime();
        UnitStance own = this;
        if (!footed(unit)) {
            own.commit = null;
            if (state(unit) != STANDING) begin(unit, STANDING, now);
            return;
        }
        if (TacticalRun.of(unit).urgent() || TacticalRun.active(unit)) {
            own.settle(now);
            if (state(unit) != STANDING) begin(unit, STANDING, now);
            return;
        }
        advance(unit, now);

        byte state = state(unit);
        if (state != STANDING) {
            if (own.ordered == null && !moving) unit.getNavigation().stop();
            // Drop SEM's hurt-anim trigger so it cannot fire once the unit stands back up.
            if (unit.getEntityData().get(AbstractUnit.DAMAGE_ANIMATION_TICKS) > 0) {
                unit.getEntityData().set(AbstractUnit.DAMAGE_ANIMATION_TICKS, 0);
            }
        }

        if (!eligible(unit)) {
            own.commit = null;
            beginExit(unit, now);
            return;
        }

        if (moving) {
            own.settle(now);
            // Halfway down turns round at the same height instead of finishing the drop first.
            long down = now - started(unit);
            if (state(unit) == KNEEL_IN) {
                begin(unit, KNEEL_OUT, now - KNEEL_OUT_TICKS * (KNEEL_IN_TICKS - down) / KNEEL_IN_TICKS);
            } else if (state(unit) == PRONE_IN) {
                begin(unit, PRONE_OUT, now - PRONE_OUT_TICKS * (PRONE_IN_TICKS - down) / PRONE_IN_TICKS);
            } else {
                beginExit(unit, now);
            }
            return;
        }

        if (own.ordered != null) {
            if (own.ordered == kind(unit)) return;
            if (own.ordered == Kind.PRONE && state == KNEEL) begin(unit, PRONE_IN, now - KNEEL_TO_PRONE_SKIP);
            else if (state != STANDING) beginExit(unit, now);
            else begin(unit, own.ordered == Kind.PRONE ? PRONE_IN : KNEEL_IN, now);
            return;
        }

        Commit commit = own.commit;
        if (state == KNEEL || state == PRONE) {
            if (commit == null) {
                commit = new Commit();
                commit.holdUntil = now + between(unit, HOLD_MIN, HOLD_MAX);
                own.commit = commit;
            }
            if (now >= commit.holdUntil) {
                beginExit(unit, now);
                commit.holdUntil = Long.MAX_VALUE;
                commit.cooldownUntil = now + between(unit, COOLDOWN_MIN, COOLDOWN_MAX);
            }
            return;
        }
        if (state != STANDING) return;

        LivingEntity target = unit.getTarget();
        if (target == null || !target.isAlive()) return;
        if (commit != null && now < commit.cooldownUntil) return;

        double distance = Math.sqrt(unit.distanceToSqr(target));
        float personality = (unit.getUUID().getLeastSignificantBits() & 1023L) / 1023.0F;
        float sample = personality * 0.55F + unit.getRandom().nextFloat() * 0.45F;
        Kind chosen = choose(distance, sample);
        if (commit == null) {
            commit = new Commit();
            own.commit = commit;
        }
        if (chosen == Kind.STAND) {
            commit.cooldownUntil = now + between(unit, STAND_WAIT_MIN, STAND_WAIT_MAX);
            return;
        }
        unit.getNavigation().stop();
        begin(unit, chosen == Kind.KNEEL ? KNEEL_IN : PRONE_IN, now);
        int entry = chosen == Kind.KNEEL ? KNEEL_IN_TICKS : PRONE_IN_TICKS;
        commit.holdUntil = now + entry + between(unit, HOLD_MIN, HOLD_MAX);
    }

    private static boolean eligible(AbstractUnit unit) {
        if (!unit.isAlive() || unit.getVehicle() != null || unit.getEntityData().get(PushSupport.CLIP) != PushSupport.NONE) {
            return false;
        }
        if (!footed(unit)) return false;
        if (DroneControl.isLocked(unit)) return false;
        if (unit instanceof IPmcDowned downed && downed.sewv$isDownedSynced()) return false;
        if (inTrench(unit) || TrenchAnim.busy(unit) || WallCover.active(unit)) return false;
        if (unit instanceof PmcUnitEntity pmc) return autoEnabled(pmc);
        return unit instanceof RUunitEntity || unit instanceof USunitEntity;
    }

    /** Standing on dry ground. Air, a rope and water refuse a pose. A canopy closes on the ground. */
    public static boolean footed(LivingEntity unit) {
        if (!unit.onGround() || unit.isInWaterOrBubble() || unit.isSwimming() || unit.isFallFlying()) {
            return false;
        }
        return !RappelSupport.sliding(unit);
    }

    /** Entrenched, or standing in a trench, foxhole, emplacement or sandbag cell. */
    public static boolean inTrench(AbstractUnit unit) {
        if (unit instanceof IEntrenched e && e.sewv$isEntrenched()) return true;
        BlockPos feet = unit.blockPosition();
        return trenchCell(unit.level().getBlockState(feet))
                || trenchCell(unit.level().getBlockState(feet.below()))
                || trenchCell(unit.level().getBlockState(feet.above()));
    }

    private static boolean trenchCell(BlockState state) {
        return TrenchNetworks.isTrackedCell(state) || state.getBlock() instanceof EmplacementBlock
                || SandbagSupport.isSandbag(state);
    }

    /**
     * Distance only biases the roll. {@code sample} is 0..1 and already mixes a per-unit lean
     * with a fresh roll, so a squad at one range does not all pick the same pose.
     */
    static Kind choose(double distance, float sample) {
        float standCut = distance < 16.0 ? 0.72F : distance < 32.0 ? 0.42F : distance < 56.0 ? 0.22F : 0.10F;
        // Prone starts further along the sample so a drop is a little more likely to kneel.
        float kneelSpan = distance < 16.0 ? 0.24F : distance < 24.0 ? 0.32F
                : distance < 56.0 ? 0.44F : 0.34F;
        if (sample < standCut) return Kind.STAND;
        if (sample < standCut + kneelSpan) return Kind.KNEEL;
        return Kind.PRONE;
    }

    private static int between(AbstractUnit unit, int min, int max) {
        return min + unit.getRandom().nextInt(max - min + 1);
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

    /** No new stance for a moment after a walk, so the gap between two legs does not read as a halt. */
    private void settle(long now) {
        long until = Math.max(now + STAND_WAIT_MIN, this.commit == null ? 0 : this.commit.cooldownUntil);
        this.commit = new Commit();
        this.commit.cooldownUntil = until;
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

    /** Missing tag is on, so a PMC kneels and goes prone until the player turns it off. */
    public static boolean autoEnabled(PmcUnitEntity pmc) {
        CompoundTag tag = pmc.getPersistentData();
        return !tag.contains(TAG_AUTO) || tag.getBoolean(TAG_AUTO);
    }

    public static void setAuto(PmcUnitEntity pmc, boolean enabled) {
        pmc.getPersistentData().putBoolean(TAG_AUTO, enabled);
        if (!enabled) of(pmc).commit = null;
    }

    /** Null keeps the type box. A seat stays standing even if the pose byte has not caught up. */
    @Nullable
    public static EntityDimensions dimensions(AbstractUnit unit, EntityDimensions standing) {
        if (state(unit) == STANDING || unit.getVehicle() != null || !footed(unit)) return null;
        float scale = switch (kind(unit)) {
            case KNEEL -> 0.65F;
            case PRONE -> 0.30F;
            case STAND -> 0.0F;
        };
        if (scale == 0.0F) return null;
        return EntityDimensions.scalable(standing.width, standing.height * scale);
    }

    /** Null leaves the box where vanilla put it. The shift is the body folding forward of the feet. */
    @Nullable
    public static AABB shiftBox(AbstractUnit unit, AABB box) {
        double lead = lead(unit);
        if (lead == 0.0) return null;
        double yaw = unit.getYRot() * (Math.PI / 180.0);
        return box.move(-Math.sin(yaw) * lead, 0.0, Math.cos(yaw) * lead);
    }

    /** Same shift as the box, so a shot leaves the head end rather than the feet. */
    @Nullable
    public static Vec3 shiftEye(AbstractUnit unit, Vec3 eye) {
        double lead = lead(unit);
        if (lead == 0.0) return null;
        double yaw = unit.getYRot() * (Math.PI / 180.0);
        return eye.add(-Math.sin(yaw) * lead, 0.0, Math.cos(yaw) * lead);
    }

    private static double lead(AbstractUnit unit) {
        if (state(unit) == STANDING || unit.getVehicle() != null || !footed(unit)) return 0.0;
        return switch (kind(unit)) {
            case KNEEL -> 0.15;
            case PRONE -> 0.35;
            case STAND -> 0.0;
        };
    }

    private static int bodyKey(AbstractUnit unit) {
        if (state(unit) == STANDING || unit.getVehicle() != null || !footed(unit)) return 0;
        return switch (kind(unit)) {
            case KNEEL -> 2;
            case PRONE -> 3;
            case STAND -> 1;
        };
    }

    private static final class Commit {
        long holdUntil;
        long cooldownUntil;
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
