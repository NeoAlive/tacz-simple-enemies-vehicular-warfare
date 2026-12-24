package com.neoalive.tacz_sewv.entity.ai.command.commander;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Predicate;
import java.util.function.Supplier;

import javax.annotation.Nullable;

import com.atsuishio.superbwarfare.entity.vehicle.base.VehicleEntity;
import com.tacz.guns.api.item.IGun;
import net.minecraft.core.BlockPos;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.items.IItemHandlerModifiable;
import net.nekoyuni.SimpleEnemyMod.entity.ai.orders.OrderType;
import net.nekoyuni.SimpleEnemyMod.entity.unit.AbstractUnit;
import net.nekoyuni.SimpleEnemyMod.entity.unit.PmcUnitEntity;

import com.neoalive.tacz_sewv.bridge.IEscort;
import com.neoalive.tacz_sewv.command.quick.MinefieldTracker;
import com.neoalive.tacz_sewv.command.quick.QuickCommandPipeline;
import com.neoalive.tacz_sewv.command.quick.QuickCommandRegistry;
import com.neoalive.tacz_sewv.command.quick.QuickCoverHoldPipeline;
import com.neoalive.tacz_sewv.command.quick.QuickMinefieldPipeline;
import com.neoalive.tacz_sewv.command.quick.scavenge.ScavengeTracker;
import com.neoalive.tacz_sewv.config.EasyMode;
import com.neoalive.tacz_sewv.crew.CrewFacts;
import com.neoalive.tacz_sewv.entity.ai.breach.BreachMethod;
import com.neoalive.tacz_sewv.entity.ai.breach.BreachOrders;
import com.neoalive.tacz_sewv.entity.ai.breach.BreachRules;
import com.neoalive.tacz_sewv.entity.ai.breach.DoorSite;
import com.neoalive.tacz_sewv.entity.ai.command.commander.CommanderFacts.Enemy;
import com.neoalive.tacz_sewv.entity.ai.command.commander.CommanderFacts.Group;
import com.neoalive.tacz_sewv.entity.ai.command.commander.CommanderOrderTable.Spec;
import com.neoalive.tacz_sewv.entity.ai.core.HullFacts;
import com.neoalive.tacz_sewv.entity.ai.support.AutoFormation;
import com.neoalive.tacz_sewv.entity.ai.support.BoardOrders;
import com.neoalive.tacz_sewv.entity.ai.support.EntrenchSupport;
import com.neoalive.tacz_sewv.entity.ai.support.EquipmentDeploy;
import com.neoalive.tacz_sewv.entity.ai.support.FireMissionSupport;
import com.neoalive.tacz_sewv.entity.ai.support.OrderStandDown;
import com.neoalive.tacz_sewv.entity.ai.support.PatrolSupport;
import com.neoalive.tacz_sewv.entity.ai.support.RoleKit;
import com.neoalive.tacz_sewv.entity.ai.support.SandbagDeploy;
import com.neoalive.tacz_sewv.entity.ai.support.SupportRole;
import com.neoalive.tacz_sewv.entity.ai.support.SuppressOrders;
import com.neoalive.tacz_sewv.entity.ai.support.SuppressiveFire;
import com.neoalive.tacz_sewv.entity.ai.support.UnloadOrders;
import com.neoalive.tacz_sewv.entity.ai.support.mines.MinefieldPlanner;
import com.neoalive.tacz_sewv.entity.ai.targeting.AssignedTargets;
import com.neoalive.tacz_sewv.entity.ai.targeting.TargetStack;
import com.neoalive.tacz_sewv.order.FireStance;
import com.neoalive.tacz_sewv.order.OrderReport;

/**
 * Turns an order into who does what, or into null when it cannot be done now. Each one goes through the same code as
 * the player's order of that name, so it has the same limits and the same friendly fire checks.
 */
final class CommanderPlans {

    /** Nobody of ours may be this close to a spot he calls fire on. */
    private static final double SHELL_SAFETY = 20.0;
    private static final double AIR_SAFETY = 32.0;

    /**
     * @param units   who would take it
     * @param seconds how long it stays his, 0 when it is done the moment it is given
     * @param issue   gives it, and answers who really took it
     */
    record Plan(List<PmcUnitEntity> units, int seconds, Supplier<List<PmcUnitEntity>> issue) {}

    private final CommanderFacts f;
    private final CommanderOrder order;
    private final Spec spec;

    private CommanderPlans(CommanderFacts f, CommanderOrder order, Spec spec) {
        this.f = f;
        this.order = order;
        this.spec = spec;
    }

    @Nullable
    static Plan of(CommanderFacts f, CommanderOrder order, Spec spec) {
        CommanderPlans p = new CommanderPlans(f, order, spec);
        Plan plan = switch (order) {
            case PATROL, SEARCH -> p.area();
            case SCAVENGE -> p.scavenge();
            case DIG_IN -> p.digIn();
            case ESCORT_ARMOUR -> p.escort();
            case FORM_UP -> p.formUp();
            case MOUNT_UP -> p.mountUp();
            case TAKE_COVER -> p.takeCover();
            case SUPPRESS -> p.suppress();
            case FOCUS_FIRE -> p.focusFire();
            case FALL_BACK -> p.fallBack();
            case DISMOUNT -> p.dismount();
            case HOLD_FIRE -> p.holdFire();
            case ARTILLERY -> p.fireMission(f.artillery, f.densest, SHELL_SAFETY);
            case AIR_STRIKE -> p.fireMission(f.aircraft, p.airTarget(), AIR_SAFETY);
            case LAY_MINES -> p.layMines();
            case SANDBAGS -> p.sandbags();
            case EMPLACEMENT -> p.emplacement();
            case BREACH -> p.breach();
        };
        return plan == null || CommanderFacts.bodiesOf(plan.units()) < spec.minUnits() ? null : plan;
    }

    // --- who -----------------------------------------------------------------------------------------------------

    /** Members on foot he may order, himself never. */
    private List<PmcUnitEntity> foot(Predicate<PmcUnitEntity> test) {
        return takers(m -> m.getVehicle() == null && test.test(m));
    }

    /** Drivers of ground hulls he may order. The hull he rides stays where he is. */
    private List<PmcUnitEntity> ground(Predicate<VehicleEntity> test) {
        return takers(m -> m.getVehicle() instanceof VehicleEntity hull && hull.getFirstPassenger() == m
                && HullFacts.isGroundMobileHull(hull) && test.test(hull));
    }

    private List<PmcUnitEntity> takers(Predicate<PmcUnitEntity> test) {
        List<PmcUnitEntity> out = new ArrayList<>();
        for (PmcUnitEntity m : this.f.members) {
            if (m.getRootVehicle() == this.f.commander.getRootVehicle()) continue;
            if (test.test(m) && CommanderLease.open(m, this.order, this.spec.level(), this.f.now)) out.add(m);
        }
        return out;
    }

    private static boolean rifleman(PmcUnitEntity m) {
        return IGun.getIGunOrNull(m.getMainHandItem()) != null && !SupportRole.isSupportPmc(m) && !FireStance.held(m);
    }

    private double radius(double fallback, boolean foot) {
        double r = this.spec.radius() > 0 ? this.spec.radius() : fallback;
        return !foot ? r : this.spec.footRadius() > 0 ? this.spec.footRadius() : r * 0.5;
    }

    private int seconds(int fallback) {
        return this.spec.seconds() > 0 ? this.spec.seconds() : fallback;
    }

    /** Ends whatever he had them on, so the new order starts clean. */
    private static void ready(List<PmcUnitEntity> units) {
        for (PmcUnitEntity u : units) {
            OrderStandDown.clearForNewOrder(u, "Commander");
            OrderStandDown.toIdle(u);
        }
    }

    /** Runs one of the player's own orders for him, on these units only and without its chat lines. */
    private void asPlayer(String id, List<PmcUnitEntity> units, @Nullable BlockPos at) {
        QuickCommandPipeline pipeline = QuickCommandRegistry.get(id);
        if (pipeline == null) return;
        OrderReport.quietly(() -> pipeline.execute(this.f.owner, new QuickCommandPipeline.QuickCommandContext(
                units.stream().map(Entity::getId).toList(), true, at)));
    }

    // --- routine -------------------------------------------------------------------------------------------------

    private Plan area() {
        List<PmcUnitEntity> units = takers(m -> {
            if (m.getVehicle() == null) return true;
            return m.getVehicle() instanceof VehicleEntity hull && hull.getFirstPassenger() == m
                    && !HullFacts.isPlaneHull(hull) && !(HullFacts.isHelicopterHull(hull) && hull.onGround());
        });
        if (units.isEmpty()) return null;
        boolean search = this.order == CommanderOrder.SEARCH;
        BlockPos origin = this.f.commander.blockPosition();
        Vec3 last = this.f.commander.memory.lastContact;
        if (search && last != null && last.distanceTo(this.f.centre) < 128) origin = BlockPos.containing(last);
        BlockPos at = origin;
        return new Plan(units, seconds(50), () -> {
            ready(units);
            for (int i = 0; i < units.size(); i++) {
                // Units on an area task refuse targets outside it, so it is never small.
                int radius = (int) Math.max(32, radius(48, units.get(i).getVehicle() == null));
                if (search) {
                    PatrolSupport.beginSearch(units.get(i), at, radius, i, units.size());
                } else {
                    PatrolSupport.beginPatrol(units.get(i), at, radius);
                }
            }
            return units;
        });
    }

    private Plan scavenge() {
        // One run per player: he never takes over yours.
        if (ScavengeTracker.isActive(this.f.owner.getUUID())) return null;
        List<PmcUnitEntity> units = foot(m -> true);
        if (units.isEmpty()) return null;
        return new Plan(units, seconds(90), () -> {
            ScavengeTracker.withoutStockpile(() -> asPlayer(QuickCommandRegistry.ID_QUICK_SCAVENGE, units, null));
            return units.stream().filter(ScavengeTracker::isScavenging).toList();
        });
    }

    private Plan digIn() {
        BlockPos spot = this.f.digSpot;
        List<PmcUnitEntity> units = foot(m -> !EntrenchSupport.isEntrenched(m));
        if (spot == null || units.isEmpty()) return null;
        return new Plan(units, seconds(120), () -> {
            EntrenchSupport.assign(this.f.level, new ArrayList<AbstractUnit>(units), spot);
            return units.stream().filter(u -> EntrenchSupport.currentCell(u) != null).toList();
        });
    }

    private Plan escort() {
        List<PmcUnitEntity> units = foot(m -> true);
        VehicleEntity hull = null;
        double best = 48.0 * 48.0;
        for (PmcUnitEntity m : this.f.members) {
            if (!(m.getVehicle() instanceof VehicleEntity v) || !HullFacts.isGroundMobileHull(v)
                    || v == this.f.commander.getVehicle() || v.getDeltaMovement().horizontalDistance() <= 0.08) continue;
            double d = v.position().distanceToSqr(this.f.centre);
            if (d < best) {
                best = d;
                hull = v;
            }
        }
        if (hull == null || units.isEmpty()) return null;
        int id = hull.getId();
        return new Plan(units, seconds(60), () -> {
            ready(units);
            for (PmcUnitEntity u : units) ((IEscort) u).tacz_sewv$setEscortTargetId(id);
            return units;
        });
    }

    private Plan formUp() {
        // A formation is one kind of unit: whichever there is more of.
        List<PmcUnitEntity> men = foot(m -> true);
        List<PmcUnitEntity> hulls = ground(h -> true);
        List<PmcUnitEntity> units = men.size() >= hulls.size() ? men : hulls;
        if (units.size() < 2 || units.stream().anyMatch(AutoFormation::flagged)) return null;
        return new Plan(units, seconds(60), () -> AutoFormation.formOnce(this.f.owner, this.f.level, units));
    }

    private Plan mountUp() {
        Map<Integer, Integer> out = this.f.commander.memory.dismounted;
        List<PmcUnitEntity> units = foot(m -> out.containsKey(m.getId())
                && this.f.level.getEntity(out.get(m.getId())) instanceof VehicleEntity hull
                && hull.getPassengers().size() < hull.getMaxPassengers() && hull.distanceToSqr(m) < 64 * 64);
        if (units.isEmpty()) return null;
        return new Plan(units, seconds(45), () -> {
            for (PmcUnitEntity u : units) {
                BoardOrders.issueCleared(u, out.remove(u.getId()), true);
            }
            return units;
        });
    }

    // --- combat --------------------------------------------------------------------------------------------------

    private Vec3 threat() {
        if (!this.f.enemies.isEmpty()) return this.f.enemies.get(0).body().position();
        return this.f.commander.memory.lastContact;
    }

    private Plan takeCover() {
        Vec3 threat = threat();
        List<PmcUnitEntity> men = foot(m -> true);
        List<PmcUnitEntity> hulls = ground(h -> true);
        if (threat == null || men.isEmpty() && hulls.isEmpty()) return null;
        List<PmcUnitEntity> all = new ArrayList<>(men);
        all.addAll(hulls);
        int hold = seconds(20);
        // The walk to the spot is not part of the hold.
        return new Plan(all, hold + 15, () -> {
            Vec3 at = middle(all);
            QuickCoverHoldPipeline.order(this.f.level, null, men, hulls, at, threat.add(0, 1.6, 0), hold * 20L);
            return all;
        });
    }

    private Plan breach() {
        DoorSite site = this.f.door;
        if (site == null) return null;
        Vec3 door = Vec3.atBottomCenterOf(site.cells().get(0));
        List<PmcUnitEntity> units = foot(m -> rifleman(m) && m.position().distanceTo(door) < 48);
        if (units.isEmpty()) return null;
        BreachMethod method = units.stream().anyMatch(BreachOrders::carriesFrag) ? BreachMethod.FRAG : BreachMethod.KICK;
        return new Plan(units, seconds(45), () -> {
            BreachOrders.stack(this.f.level, null, units, site, BreachRules.Side.AUTO, method, true);
            return units.stream().filter(BreachOrders::has).toList();
        });
    }

    private Plan suppress() {
        if (!SuppressiveFire.enabled()) return null;
        Vec3 at = null;
        for (Enemy e : this.f.enemies) {
            if (e.group() != Group.INFANTRY && e.group() != Group.ARTILLERY && e.group() != Group.MONSTER) continue;
            at = e.body().position();
            break;
        }
        if (at == null && this.f.enemies.isEmpty() && this.f.raw(CommanderSignal.CONTACT_LOST) < 300) {
            at = this.f.commander.memory.lastContact;
        }
        if (at == null) return null;
        Vec3 point = at;
        List<PmcUnitEntity> units = foot(m -> rifleman(m) && m.position().distanceTo(point) < 96);
        units.addAll(ground(h -> SuppressiveFire.machineGunSeat(h) >= 0 && !FireStance.held((PmcUnitEntity) h.getFirstPassenger())
                && h.position().distanceTo(point) < 128));
        if (units.isEmpty()) return null;
        return new Plan(units, seconds(15), () -> {
            ready(units);
            SuppressOrders.assign(units, BlockPos.containing(point), null, this.f.now,
                    this.f.owner.server.getTickCount());
            return units;
        });
    }

    private Plan focusFire() {
        // What is most worth killing together, nearest first among equals.
        Enemy pick = this.f.enemies.stream().filter(e -> e.dist() < 128)
                .min(Comparator.comparingInt((Enemy e) -> switch (e.group()) {
                    case HEAVY_CREATURE -> 0;
                    case ARMOUR -> 1;
                    case HELICOPTER, SHIP, ARTILLERY -> 2;
                    case LIGHT_ARMOUR -> 3;
                    default -> 4;
                }).thenComparingDouble(Enemy::dist)).orElse(null);
        if (pick == null) return null;
        LivingEntity target = pick.living();
        List<PmcUnitEntity> units = foot(m -> rifleman(m) && m.getTarget() != target && TargetStack.canHurt(m, target));
        units.addAll(ground(h -> !FireStance.held((PmcUnitEntity) h.getFirstPassenger())
                && TargetStack.canHurt((PmcUnitEntity) h.getFirstPassenger(), target)));
        if (units.isEmpty()) return null;
        return new Plan(units, Math.min(10, seconds(10)), () -> {
            for (PmcUnitEntity u : units) {
                u.setTarget(target);
                if (u.getTarget() == target) AssignedTargets.stamp(u);
            }
            return units.stream().filter(u -> u.getTarget() == target).toList();
        });
    }

    /** Away from the threat, in line abreast. He goes with them, or his men would be drawn back to him. */
    private Plan fallBack() {
        Vec3 threat = threat();
        if (threat == null) return null;
        List<PmcUnitEntity> units = foot(m -> true);
        units.addAll(ground(h -> true));
        if (units.isEmpty()) return null;
        PmcUnitEntity ride = this.f.commander.getVehicle() instanceof VehicleEntity hull
                ? hull.getFirstPassenger() instanceof PmcUnitEntity d && HullFacts.isGroundMobileHull(hull) ? d : null
                : this.f.commander;
        if (ride != null && CommanderLease.open(ride, this.order, this.spec.level(), this.f.now)) units.add(ride);

        double dx = this.f.centre.x - threat.x;
        double dz = this.f.centre.z - threat.z;
        double len = Math.max(1.0E-3, Math.hypot(dx, dz));
        // With hulls along, everybody goes as far as they do.
        double back = radius(48, units.stream().allMatch(u -> u.getVehicle() == null));
        double bx = dx / len;
        double bz = dz / len;
        double x = this.f.centre.x + bx * back;
        double z = this.f.centre.z + bz * back;
        List<Vec3> spots = new ArrayList<>();
        for (int i = 0; i < units.size(); i++) {
            double side = (i - (units.size() - 1) / 2.0) * (units.get(i).getVehicle() == null ? 3.0 : 9.0);
            BlockPos ground = PatrolSupport.drivableColumn(this.f.level, Mth.floor(x - bz * side), Mth.floor(z + bx * side));
            spots.add(ground == null ? null : Vec3.atBottomCenterOf(ground));
        }
        if (spots.stream().noneMatch(s -> s != null)) return null;
        return new Plan(units, seconds(30), () -> {
            List<PmcUnitEntity> took = new ArrayList<>();
            for (int i = 0; i < units.size(); i++) {
                if (spots.get(i) == null) continue;
                PmcUnitEntity u = units.get(i);
                OrderStandDown.clearForNewOrder(u, "Commander");
                u.setOrder(OrderType.MOVE_TO_POSITION);
                u.setMoveToTarget(spots.get(i));
                took.add(u);
            }
            return took;
        });
    }

    private Plan dismount() {
        List<PmcUnitEntity> drivers = ground(h -> !h.isInWater() && !this.f.cargoOf(h).isEmpty());
        if (drivers.isEmpty()) return null;
        return new Plan(drivers, 0, () -> {
            for (PmcUnitEntity d : drivers) {
                VehicleEntity hull = (VehicleEntity) d.getVehicle();
                for (PmcUnitEntity man : this.f.cargoOf(hull)) {
                    this.f.commander.memory.dismounted.put(man.getId(), hull.getId());
                }
                UnloadOrders.request(hull);
            }
            return drivers;
        });
    }

    private Plan holdFire() {
        List<PmcUnitEntity> units = foot(m -> !FireStance.held(m));
        units.addAll(ground(h -> !FireStance.held((PmcUnitEntity) h.getFirstPassenger())));
        // One rifle going off gives everybody away.
        long others = this.f.members.stream().filter(m -> m.getRootVehicle() != this.f.commander.getRootVehicle() && !FireStance.held(m))
                .map(Entity::getRootVehicle).distinct().count();
        if (units.isEmpty() || CommanderFacts.bodiesOf(units) < others) return null;
        return new Plan(units, seconds(15), () -> {
            for (PmcUnitEntity u : units) FireStance.set(u, true);
            return units;
        });
    }

    // --- resources -----------------------------------------------------------------------------------------------

    @Nullable
    private Enemy airTarget() {
        return this.f.enemies.stream().filter(e -> e.group() == Group.ARMOUR || e.group() == Group.SHIP
                || e.group() == Group.ARTILLERY || e.group() == Group.LIGHT_ARMOUR)
                .min(Comparator.comparing((Enemy e) -> e.group() != Group.ARMOUR).thenComparingDouble(Enemy::dist))
                .orElse(null);
    }

    private Plan fireMission(List<PmcUnitEntity> crews, @Nullable Enemy at, double safety) {
        if (at == null || crews.isEmpty() || friendsNear(at.body().position(), safety)) return null;
        Set<PmcUnitEntity> open = new HashSet<>(crews);
        return new Plan(crews, seconds(45), () -> {
            FireMissionSupport.callFireMission(this.f.level, CrewFacts.Faction.PMC, this.f.owner.getUUID(),
                    this.f.commander.position(), EasyMode.mortarRadioRange(), at.living(), FireMissionSupport.ANY,
                    open::contains);
            return crews.stream().filter(c -> c.getOrder() == OrderType.ATTACK_THAT_TARGET).toList();
        });
    }

    private boolean friendsNear(Vec3 at, double safety) {
        if (this.f.owner.position().distanceTo(at) < safety) return true;
        return !this.f.level.getEntitiesOfClass(PmcUnitEntity.class,
                net.minecraft.world.phys.AABB.ofSize(at, safety * 2, safety * 2, safety * 2),
                u -> this.f.owner.getUUID().equals(u.getOwnerUUID()) && u.position().distanceTo(at) < safety).isEmpty();
    }

    private Plan layMines() {
        if (MinefieldTracker.isActive(this.f.owner.getUUID()) || this.f.raw(CommanderSignal.MINES) <= 0) return null;
        List<PmcUnitEntity> units = foot(m -> SupportRole.of(m) == SupportRole.COMBAT_ENGINEER);
        if (units.isEmpty()) return null;
        String id = QuickMinefieldPipeline.id(MinefieldPlanner.ShapeChoice.AUTO.ordinal(), QuickMinefieldPipeline.AUTO);
        return new Plan(units, seconds(120), () -> {
            asPlayer(id, units, null);
            return units.stream().filter(MinefieldTracker::isLaying).toList();
        });
    }

    private Plan sandbags() {
        List<PmcUnitEntity> units = foot(m -> SupportRole.of(m) == SupportRole.COMBAT_ENGINEER
                && SandbagDeploy.ready(m, this.f.now));
        if (units.isEmpty()) return null;
        return new Plan(units, seconds(20), () -> {
            asPlayer(QuickCommandRegistry.ID_QUICK_DEPLOY_SANDBAG, units, null);
            return units.stream().filter(SandbagDeploy::ordered).toList();
        });
    }

    private Plan emplacement() {
        for (PmcUnitEntity m : foot(x -> true)) {
            IItemHandlerModifiable pockets = RoleKit.inventory(m);
            if (pockets == null || EquipmentDeploy.find(this.f.level, pockets) == null) continue;
            List<PmcUnitEntity> one = List.of(m);
            // He keeps manning it: the claim is his order's result, not a task to take back.
            return new Plan(one, 0, () -> {
                int before = stock(pockets);
                asPlayer(QuickCommandRegistry.deployEquipmentId(true), one, null);
                return stock(pockets) < before ? one : List.of();
            });
        }
        return null;
    }

    private static int stock(IItemHandlerModifiable inv) {
        int n = 0;
        for (int i = 0; i < inv.getSlots(); i++) n += inv.getStackInSlot(i).getCount();
        return n;
    }

    private static Vec3 middle(List<PmcUnitEntity> units) {
        Vec3 sum = Vec3.ZERO;
        for (PmcUnitEntity u : units) sum = sum.add(u.getRootVehicle().position());
        return sum.scale(1.0 / units.size());
    }
}
