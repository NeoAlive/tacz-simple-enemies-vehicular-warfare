package com.neoalive.tacz_sewv.entity.ai.support;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import javax.annotation.Nullable;

import com.atsuishio.superbwarfare.entity.vehicle.base.VehicleEntity;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.tags.FluidTags;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.nekoyuni.SimpleEnemyMod.entity.ai.orders.OrderType;
import net.nekoyuni.SimpleEnemyMod.entity.unit.PmcUnitEntity;

import com.neoalive.tacz_sewv.bridge.IPmcDowned;
import com.neoalive.tacz_sewv.config.SewvConfig;
import com.neoalive.tacz_sewv.entity.ai.core.HullFacts;
import com.neoalive.tacz_sewv.entity.ai.core.VehicleWeapons;
import com.neoalive.tacz_sewv.entity.ai.formation.AutoFormationRules;
import com.neoalive.tacz_sewv.entity.ai.formation.DrivableGround;
import com.neoalive.tacz_sewv.entity.ai.formation.FormationFrame;
import com.neoalive.tacz_sewv.entity.ai.sensor.ThreatBearing;
import com.neoalive.tacz_sewv.util.LoadedTerrain;

/**
 * Auto formation: owned PMCs the player flagged as a group re-form on their own. Two triggers, sharing one
 * cooldown per group so the formation does not churn: a member picks up an enemy of a kind the group has not
 * formed against yet, and an order reaches the group, which rolls {@code autoFormationOrderChance} for a random
 * Width x Breadth. Either way the layout faces the nearest known enemy and shrinks until it fits the ground.
 * The leader keeps its order; the formation is a UNIT one laid on it.
 */
public final class AutoFormation {

    /** Persistent: the auto group id this unit belongs to. */
    public static final String TAG = "sewv:auto_form";

    /** How far apart one group's members may be and still be found together. */
    private static final double MEMBER_RADIUS = 128.0;

    /** The last re-form of a group, kept for the cooldown, the enemy-kind edge and the wire debug view. */
    public record State(long formedAt, @Nullable AutoFormationRules.Enemy enemy, Vec3 anchor, float yaw,
                        AutoFormationRules.Fit fit) {}

    // ponytail: groups are never pruned but on toggle-off and server stop; a group is a few longs.
    private static final Map<Long, State> STATE = new HashMap<>();
    private static long nextGroup = 1L;

    private AutoFormation() {}

    public static long groupOf(PmcUnitEntity pmc) {
        return pmc.getPersistentData().getLong(TAG);
    }

    public static boolean flagged(PmcUnitEntity pmc) {
        return groupOf(pmc) != 0L;
    }

    /** Flags {@code units} as one new group, or clears them all when every one is already flagged. */
    public static boolean toggle(List<PmcUnitEntity> units, long gameTime) {
        boolean allOn = !units.isEmpty();
        for (PmcUnitEntity pmc : units) allOn &= flagged(pmc);
        if (allOn) {
            for (PmcUnitEntity pmc : units) {
                STATE.remove(groupOf(pmc));
                pmc.getPersistentData().remove(TAG);
            }
            return false;
        }
        long group = (gameTime << 16) ^ nextGroup++;
        for (PmcUnitEntity pmc : units) pmc.getPersistentData().putLong(TAG, group);
        return true;
    }

    public static Map<Long, State> states() {
        return STATE;
    }

    public static void reset() {
        STATE.clear();
    }

    /** A member acquired {@code target} (rising edge). */
    public static void onContact(PmcUnitEntity pmc, LivingEntity target) {
        if (!flagged(pmc) || !SewvConfig.AUTO_FORMATION_ENABLED.get()) return;
        if (!(pmc.level() instanceof ServerLevel level)) return;
        long group = groupOf(pmc);
        AutoFormationRules.Enemy enemy = enemyOf(target);
        State s = STATE.get(group);
        if (s != null && s.enemy() == enemy) return;
        if (coolingDown(s, level)) return;
        ServerPlayer owner = owner(level, pmc);
        if (owner == null) return;
        List<PmcUnitEntity> units = members(level, pmc, group);
        int followers = Math.max(1, FormationSubjects.holdersOf(units).size() - 1);
        form(owner, level, group, units, AutoFormationRules.forEnemy(enemy, followers), enemy, target.position());
    }

    /** An order reached {@code pmc}; called before the order is routed. */
    static void onOrder(ServerPlayer sender, PmcUnitEntity pmc, OrderType order, @Nullable Vec3 targetPos) {
        if (!flagged(pmc) || !SewvConfig.AUTO_FORMATION_ENABLED.get()) return;
        if (order == OrderType.FORM_WEDGE || order == OrderType.FORM_COLUMN) return;
        if (!(pmc.level() instanceof ServerLevel level)) return;
        long group = groupOf(pmc);
        State s = STATE.get(group);
        if (coolingDown(s, level)) return;
        // One roll per group per tick: SEM sends an order as one packet per unit.
        long seed = group * 31L + level.getGameTime();
        if (!AutoFormationRules.roll(seed, SewvConfig.AUTO_FORMATION_ORDER_CHANCE.get())) return;
        List<PmcUnitEntity> units = members(level, pmc, group);
        int followers = Math.max(1, FormationSubjects.holdersOf(units).size() - 1);
        form(sender, level, group, units, AutoFormationRules.randomGrid(seed, followers),
                s != null ? s.enemy() : null, targetPos);
    }

    /** One formation around the commander or an elected leader, with no group to keep it. Returns who is in it. */
    public static List<PmcUnitEntity> formOnce(ServerPlayer owner, ServerLevel level, List<PmcUnitEntity> units) {
        long group = -1L - level.getGameTime();
        int followers = Math.max(1, FormationSubjects.holdersOf(units).size() - 1);
        form(owner, level, group, units, AutoFormationRules.forEnemy(AutoFormationRules.Enemy.INFANTRY, followers), null, null);
        STATE.remove(group);
        return units.stream().filter(u -> ((com.neoalive.tacz_sewv.bridge.IFormationMember) u).sewv$getFormationGroup() != 0L
                || ((com.neoalive.tacz_sewv.bridge.IFormationMember) u).sewv$getFormationLeads() != 0L).toList();
    }

    private static void form(ServerPlayer owner, ServerLevel level, long group, List<PmcUnitEntity> units,
                             AutoFormationRules.Layout want, @Nullable AutoFormationRules.Enemy enemy,
                             @Nullable Vec3 lookAt) {
        FormationComposition.Kind kind = FormationComposition.resolve(units);
        if (kind == null) return;
        List<PmcUnitEntity> holders = FormationSubjects.holdersOf(units);
        if (holders.size() < 2) return;
        PmcUnitEntity leader = currentLeader(holders);
        if (leader == null) leader = FormationSubjects.elect(holders, units, (int) group);
        Vec3 anchor = leader.getRootVehicle().position();

        float yaw = yawFor(level, leader, anchor, lookAt);
        Vec3 fwd = VehicleFormation.forwardOfYaw(yaw);
        FormationFrame frame = FormationFrame.facing(anchor.x, anchor.y, anchor.z, fwd.x, fwd.z);
        double spacing = FormationComposition.baselineSpacing(kind);
        AutoFormationRules.Fit fit = AutoFormationRules.fit(want, frame, spacing, holders.size() - 1,
                column(level, kind, anchor.y));
        AutoFormationRules.Layout l = fit.layout();

        // A leader taken out of a player formation still holds a FORM_* order, which would walk it to the
        // player: that one posts up instead of keeping its order.
        boolean postUp = leader.getOrder() == OrderType.FORM_WEDGE || leader.getOrder() == OrderType.FORM_COLUMN;
        FormationSubjects.assignLed(owner, units, l.shape(), Direction.fromYRot(yaw), yaw, l.rowSize(), l.width(),
                l.length(), kind, leader, postUp);
        STATE.put(group, new State(level.getGameTime(), enemy, anchor, yaw, fit));
    }

    private static boolean coolingDown(@Nullable State s, ServerLevel level) {
        return s != null && level.getGameTime() - s.formedAt() < SewvConfig.AUTO_FORMATION_COOLDOWN_TICKS.get();
    }

    /** Faces the nearest known enemy, else {@code lookAt}, else the leader's own heading. */
    private static float yawFor(ServerLevel level, PmcUnitEntity leader, Vec3 anchor, @Nullable Vec3 lookAt) {
        Vec3 threat = ThreatBearing.nearest(level, leader, anchor, SewvConfig.MINEFIELD_THREAT_RADIUS.get());
        Vec3 to = threat != null ? threat : lookAt;
        float yaw = to != null ? FormationOrderPolicy.bearingYaw(anchor.x, anchor.z, to.x, to.z) : Float.NaN;
        return Float.isFinite(yaw) ? yaw : FormationOrderPolicy.snapYaw(leader.getRootVehicle().getYRot());
    }

    private static AutoFormationRules.Column column(ServerLevel level, FormationComposition.Kind kind,
                                                    double anchorY) {
        return switch (kind) {
            case GROUND -> (x, z) -> LoadedTerrain.loadedAt(level, Mth.floor(x), Mth.floor(z))
                    && DrivableGround.drivable(level, Mth.floor(x), Mth.floor(z));
            // ponytail: ships are not probed, open water is rarely the narrow part; add a water test if it is.
            case SHIP -> (x, z) -> true;
            case INFANTRY -> (x, z) -> {
                int bx = Mth.floor(x);
                int bz = Mth.floor(z);
                if (!LoadedTerrain.loadedAt(level, bx, bz)) return false;
                int top = level.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, bx, bz);
                if (Math.abs(top - anchorY) > 6) return false;
                return !level.getFluidState(new net.minecraft.core.BlockPos(bx, top - 1, bz)).is(FluidTags.WATER)
                        && !level.getFluidState(new net.minecraft.core.BlockPos(bx, top - 1, bz)).is(FluidTags.LAVA);
            };
        };
    }

    @Nullable
    private static PmcUnitEntity currentLeader(List<PmcUnitEntity> holders) {
        for (PmcUnitEntity h : holders) {
            if (FormationSubjects.roleOf(h) == FormationOrderPolicy.Role.LEADER) return h;
        }
        return null;
    }

    private static List<PmcUnitEntity> members(ServerLevel level, PmcUnitEntity anyone, long group) {
        AABB box = anyone.getBoundingBox().inflate(MEMBER_RADIUS);
        List<PmcUnitEntity> out = new ArrayList<>();
        for (PmcUnitEntity p : level.getEntitiesOfClass(PmcUnitEntity.class, box,
                p -> p.isAlive() && groupOf(p) == group && !(p instanceof IPmcDowned d && d.sewv$isDowned()))) {
            out.add(p);
        }
        return out;
    }

    @Nullable
    private static ServerPlayer owner(ServerLevel level, PmcUnitEntity pmc) {
        return pmc.getOwnerUUID() == null ? null : level.getServer().getPlayerList().getPlayer(pmc.getOwnerUUID());
    }

    static AutoFormationRules.Enemy enemyOf(LivingEntity target) {
        Entity mount = target.getVehicle();
        if (mount instanceof VehicleEntity hull && (HullFacts.isHelicopterHull(hull) || HullFacts.isPlaneHull(hull))) {
            return AutoFormationRules.Enemy.AIR;
        }
        return VehicleWeapons.classifyTarget(target) == VehicleWeapons.TargetCategory.VEHICLE
                ? AutoFormationRules.Enemy.ARMOUR : AutoFormationRules.Enemy.INFANTRY;
    }
}
