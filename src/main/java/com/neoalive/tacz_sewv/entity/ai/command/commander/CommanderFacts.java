package com.neoalive.tacz_sewv.entity.ai.command.commander;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

import javax.annotation.Nullable;

import com.atsuishio.superbwarfare.data.vehicle.subdata.EngineType;
import com.atsuishio.superbwarfare.entity.vehicle.TowEntity;
import com.atsuishio.superbwarfare.entity.vehicle.base.VehicleEntity;
import com.tacz.guns.api.TimelessAPI;
import com.tacz.guns.api.item.IGun;
import com.tacz.guns.resource.index.CommonGunIndex;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.items.IItemHandlerModifiable;
import net.minecraftforge.registries.ForgeRegistries;
import net.nekoyuni.SimpleEnemyMod.entity.unit.AbstractUnit;
import net.nekoyuni.SimpleEnemyMod.entity.unit.PmcUnitEntity;

import com.neoalive.tacz_sewv.block.TrenchNetworks;
import com.neoalive.tacz_sewv.bridge.IPmcDowned;
import com.neoalive.tacz_sewv.command.quick.scavenge.ScavengeAccess;
import com.neoalive.tacz_sewv.compat.lv.LvCompat;
import com.neoalive.tacz_sewv.config.EasyMode;
import com.neoalive.tacz_sewv.config.SewvConfig;
import com.neoalive.tacz_sewv.crew.CrewFacts;
import com.neoalive.tacz_sewv.crew.Veterancy;
import com.neoalive.tacz_sewv.entity.ai.breach.BreachOrders;
import com.neoalive.tacz_sewv.entity.ai.breach.DoorSite;
import com.neoalive.tacz_sewv.entity.ai.command.platoon.Platoon;
import com.neoalive.tacz_sewv.entity.ai.core.HullFacts;
import com.neoalive.tacz_sewv.entity.ai.core.VehicleTargeting;
import com.neoalive.tacz_sewv.entity.ai.core.gunnery.PenetrationCard;
import com.neoalive.tacz_sewv.entity.ai.core.gunnery.TargetClass;
import com.neoalive.tacz_sewv.entity.ai.sensor.ContactBoard;
import com.neoalive.tacz_sewv.entity.ai.support.EquipmentDeploy;
import com.neoalive.tacz_sewv.entity.ai.support.FireMissionSupport;
import com.neoalive.tacz_sewv.entity.ai.support.MortarSupport;
import com.neoalive.tacz_sewv.entity.ai.support.RappelSupport;
import com.neoalive.tacz_sewv.entity.ai.support.RoleKit;
import com.neoalive.tacz_sewv.entity.ai.support.SandbagDeploy;
import com.neoalive.tacz_sewv.entity.ai.support.SandbagSupport;
import com.neoalive.tacz_sewv.entity.ai.support.SmallArmsSupport;
import com.neoalive.tacz_sewv.entity.ai.support.SupportRole;
import com.neoalive.tacz_sewv.entity.ai.support.SuppressiveFire;
import com.neoalive.tacz_sewv.entity.ai.support.mines.MineKinds;
import com.neoalive.tacz_sewv.entity.ai.targeting.StackEntry;
import com.neoalive.tacz_sewv.entity.ai.targeting.TargetStack;
import com.neoalive.tacz_sewv.entity.ai.utility.Facts;
import com.neoalive.tacz_sewv.entity.unit.PmcCommanderEntity;
import com.neoalive.tacz_sewv.fob.FobInstance;
import com.neoalive.tacz_sewv.fob.FobManager;
import com.neoalive.tacz_sewv.fob.FobSupport;
import com.neoalive.tacz_sewv.item.HandheldRadioItem;
import com.neoalive.tacz_sewv.util.LoadedClip;

/**
 * One reading of a commander's situation, taken per decision. Gathers and never decides. Enemies are only what his
 * side already knows: the contact board and his men's own targets. It scans no area for entities.
 */
final class CommanderFacts {

    /** How far from the platoon a known enemy still concerns him. */
    private static final double REACH = 192.0;
    private static final double CLUSTER = 12.0;
    /** An ordinary monster further than this from every member is no concern of his. */
    private static final double MONSTER_REACH = 32.0;
    private static final int TRENCH_REACH = 32;
    /** Enemies checked for a room to breach, how far off, and how far their door may be. */
    private static final int INDOORS_CHECKED = 2;
    private static final double INDOORS_REACH = 32.0;
    private static final int DOOR_REACH = 6;
    /** Armour checked against every member's weapons. More changes nothing he would do. */
    private static final int ARMOUR_CHECKED = 8;

    enum Group { INFANTRY, LIGHT_ARMOUR, ARMOUR, HELICOPTER, PLANE, SHIP, ARTILLERY, MONSTER, HEAVY_CREATURE }

    record Enemy(LivingEntity living, Entity body, double dist, Group group) {}

    final ServerLevel level;
    final ServerPlayer owner;
    final PmcCommanderEntity commander;
    final CommanderLevel allowed;
    final long now;
    /** Loaded, alive, the commander included. */
    final List<PmcUnitEntity> members = new ArrayList<>();
    /** Nearest first. */
    final List<Enemy> enemies = new ArrayList<>();
    final List<PmcUnitEntity> artillery = new ArrayList<>();
    final List<PmcUnitEntity> aircraft = new ArrayList<>();
    Vec3 centre = Vec3.ZERO;
    /** The enemy with the most others around it. */
    @Nullable Enemy densest;
    /** A free trench cell or sandbag. */
    @Nullable BlockPos digSpot;
    /** The shut door of the room an enemy is in. */
    @Nullable DoorSite door;

    final double[] raw;
    final double[] strength;

    CommanderFacts(ServerLevel level, ServerPlayer owner, PmcCommanderEntity commander, Platoon platoon,
                   CommanderOrderTable table) {
        this.level = level;
        this.owner = owner;
        this.commander = commander;
        this.allowed = commander.commanderLevel();
        this.now = level.getGameTime();
        this.raw = new double[table.signalCount()];
        this.strength = new double[table.signalCount()];
        for (int id : platoon.memberIds()) {
            if (level.getEntity(id) instanceof PmcUnitEntity pmc && pmc.isAlive()) this.members.add(pmc);
        }
        double x = 0;
        double y = 0;
        double z = 0;
        for (PmcUnitEntity m : this.members) {
            x += m.getX();
            y += m.getY();
            z += m.getZ();
        }
        int n = Math.max(1, this.members.size());
        this.centre = new Vec3(x / n, y / n, z / n);

        CommanderMemory memory = commander.memory;
        readEnemies(memory);
        readPlatoon(memory);
        readTime(memory);
        readPlace();
        readDoor();
        readWatches(table);
        table.normalise(this.raw, this.strength);
    }

    double raw(CommanderSignal s) {
        return this.raw[s.ordinal()];
    }

    private void set(CommanderSignal s, double value) {
        this.raw[s.ordinal()] = value;
    }

    private void add(CommanderSignal s, double value) {
        this.raw[s.ordinal()] += value;
    }

    // --- enemies -------------------------------------------------------------------------------------------------

    private void readEnemies(CommanderMemory memory) {
        Set<LivingEntity> known = new LinkedHashSet<>(
                ContactBoard.contactsFor(this.commander, ContactBoard.Source.PROXIMITY));
        for (PmcUnitEntity m : this.members) {
            if (m.getTarget() != null) known.add(m.getTarget());
        }
        Set<Entity> bodies = new LinkedHashSet<>();
        int antiTank = 0;
        for (LivingEntity e : known) {
            if (!e.isAlive() || e.level() != this.level || VehicleTargeting.isNonHostile(this.commander, e)) continue;
            Entity body = e.getRootVehicle();
            double dist = body.position().distanceTo(this.centre);
            if (dist > REACH || !bodies.add(body)) continue;
            Group group = groupOf(e, body);
            if (group == Group.MONSTER && this.members.stream()
                    .noneMatch(m -> m.distanceToSqr(body) <= MONSTER_REACH * MONSTER_REACH)) continue;
            this.enemies.add(new Enemy(e, body, dist, group));
            add(signalOf(group), 1);
            if (body instanceof TowEntity || body == e && SmallArmsSupport.holdsAntiArmor(e)) antiTank++;
        }
        set(CommanderSignal.ENEMY_ANTI_TANK, antiTank);
        this.enemies.sort(Comparator.comparingDouble(Enemy::dist));

        boolean contact = !this.enemies.isEmpty();
        set(CommanderSignal.IN_CONTACT, contact ? 1 : 0);
        set(CommanderSignal.ENEMY_CLOSE, contact ? this.enemies.get(0).dist() : Double.POSITIVE_INFINITY);
        set(CommanderSignal.ENEMY_FAR, contact ? this.enemies.get(0).dist() : 0);
        if (contact) {
            memory.contactAt = this.now;
            memory.lastContact = this.enemies.get(0).body().position();
        }

        int unnoticed = 0;
        double longest = 0;
        int densest = 0;
        var seen = new java.util.HashMap<Integer, CommanderMemory.Track>();
        for (Enemy e : this.enemies) {
            if (!noticedUs(e.living())) unnoticed++;
            int around = 0;
            for (Enemy o : this.enemies) {
                if (o.body().distanceToSqr(e.body()) <= CLUSTER * CLUSTER) around++;
            }
            if (around > densest) {
                densest = around;
                this.densest = e;
            }
            CommanderMemory.Track old = memory.tracks.get(e.body().getId());
            boolean still = old != null && Math.hypot(e.body().getX() - old.x(), e.body().getZ() - old.z()) < 2.0;
            long since = still ? old.since() : this.now;
            longest = Math.max(longest, this.now - since);
            if (old != null && e == this.enemies.get(0) && this.now > old.seenAt()) {
                set(CommanderSignal.ENEMY_CLOSING, (old.dist() - e.dist()) * 20.0 / (this.now - old.seenAt()));
            }
            seen.put(e.body().getId(), new CommanderMemory.Track(still ? old.x() : e.body().getX(),
                    still ? old.z() : e.body().getZ(), since, e.dist(), this.now));
        }
        memory.tracks.clear();
        memory.tracks.putAll(seen);
        if (contact) set(CommanderSignal.UNNOTICED, unnoticed / (double) this.enemies.size());
        set(CommanderSignal.ENEMY_STATIONARY, longest);
        set(CommanderSignal.ENEMY_CLUSTERED, densest);
        set(CommanderSignal.ENEMY_ON_FLANK, flankAngle());
        set(CommanderSignal.OUTNUMBERED, this.enemies.size() / (double) Math.max(1, bodiesOf(this.members)));

        int armour = 0;
        int unanswered = 0;
        for (Enemy e : this.enemies) {
            if (e.group() != Group.ARMOUR && e.group() != Group.LIGHT_ARMOUR || armour >= ARMOUR_CHECKED) continue;
            armour++;
            if (this.members.stream().noneMatch(m -> TargetStack.canHurt(m, e.living()))) unanswered++;
        }
        if (armour > 0) set(CommanderSignal.OUTGUNNED, unanswered / (double) armour);
    }

    private boolean noticedUs(LivingEntity e) {
        if (!(e instanceof Mob mob)) return true;
        LivingEntity t = mob.getTarget();
        return t == this.owner || t instanceof PmcUnitEntity pmc && this.owner.getUUID().equals(pmc.getOwnerUUID());
    }

    /** Degrees between the nearest enemy and the middle of the rest, seen from the platoon. */
    private double flankAngle() {
        if (this.enemies.size() < 2) return 0;
        double x = 0;
        double z = 0;
        for (int i = 1; i < this.enemies.size(); i++) {
            x += this.enemies.get(i).body().getX() - this.centre.x;
            z += this.enemies.get(i).body().getZ() - this.centre.z;
        }
        Entity near = this.enemies.get(0).body();
        double nx = near.getX() - this.centre.x;
        double nz = near.getZ() - this.centre.z;
        double len = Math.hypot(x, z) * Math.hypot(nx, nz);
        return len < 1.0E-4 ? 0 : Math.toDegrees(Math.acos(Math.max(-1, Math.min(1, (x * nx + z * nz) / len))));
    }

    private static CommanderSignal signalOf(Group g) {
        return switch (g) {
            case INFANTRY -> CommanderSignal.ENEMY_INFANTRY;
            case LIGHT_ARMOUR -> CommanderSignal.ENEMY_LIGHT_ARMOUR;
            case ARMOUR -> CommanderSignal.ENEMY_ARMOUR;
            case HELICOPTER -> CommanderSignal.ENEMY_HELICOPTER;
            case PLANE -> CommanderSignal.ENEMY_PLANE;
            case SHIP -> CommanderSignal.ENEMY_SHIP;
            case ARTILLERY -> CommanderSignal.ENEMY_ARTILLERY;
            case MONSTER -> CommanderSignal.MONSTERS;
            case HEAVY_CREATURE -> CommanderSignal.HEAVY_CREATURE;
        };
    }

    private Group groupOf(LivingEntity e, Entity body) {
        if (body instanceof VehicleEntity hull) {
            EngineType engine = HullFacts.engineType(hull);
            if (engine == EngineType.HELICOPTER) return Group.HELICOPTER;
            if (engine == EngineType.AIRCRAFT) return Group.PLANE;
            if (engine == EngineType.SHIP) return Group.SHIP;
            if (HullFacts.isArtilleryHull(hull) || HullFacts.isMissileSystemHull(hull)) return Group.ARTILLERY;
            return TargetClass.ofHull(PenetrationCard.referenceFraction(hull), true) == TargetClass.HARD_ARMOUR
                    ? Group.ARMOUR : Group.LIGHT_ARMOUR;
        }
        if (body != e && LvCompat.isLvHull(body)) return LvCompat.isArmouredHull(body) ? Group.ARMOUR : Group.LIGHT_ARMOUR;
        if (e instanceof AbstractUnit unit) return MortarSupport.hasMortarClaim(unit) ? Group.ARTILLERY : Group.INFANTRY;
        if (e instanceof Player) return Group.INFANTRY;
        return TargetStack.inGroup(this.commander, e, StackEntry.Group.HEAVY_CREATURE)
                ? Group.HEAVY_CREATURE : Group.MONSTER;
    }

    static int bodiesOf(List<PmcUnitEntity> units) {
        return (int) units.stream().map(Entity::getRootVehicle).distinct().count();
    }

    // --- platoon -------------------------------------------------------------------------------------------------

    private void readPlatoon(CommanderMemory memory) {
        double hurt = 0;
        double worst = 0;
        double spread = 0;
        double veterancy = 0;
        double ammo = 0;
        int armed = 0;
        int foot = 0;
        int free = 0;
        Set<VehicleEntity> hulls = new LinkedHashSet<>();
        for (PmcUnitEntity m : this.members) {
            double lost = 1.0 - m.getHealth() / Math.max(1.0F, m.getMaxHealth());
            hurt += lost;
            worst = Math.max(worst, lost);
            spread += m.getRootVehicle().position().distanceTo(this.commander.getRootVehicle().position());
            veterancy += Veterancy.level(m);
            if (m instanceof IPmcDowned d && d.sewv$isDowned()) add(CommanderSignal.DOWNED, 1);
            if (m != this.commander && CommanderLease.open(m, CommanderOrder.FALL_BACK, CommanderLevel.COMBAT, this.now)) free++;
            if (m.getVehicle() instanceof VehicleEntity hull) {
                hulls.add(hull);
                continue;
            }
            if (m == this.commander) continue;
            foot++;
            readMan(m);
            double missing = com.neoalive.tacz_sewv.fob.FobResupplySupport
                    .ammoNeeds(m, SewvConfig.SCAVENGE_AMMO_STACKS.get()).missing();
            if (missing >= 0) {
                ammo += missing;
                armed++;
            }
        }
        int n = Math.max(1, this.members.size());
        int losses = memory.recentLosses(this.now);
        set(CommanderSignal.PLATOON_HURT, hurt / n);
        set(CommanderSignal.WORST_HURT, worst);
        set(CommanderSignal.LOSSES, losses / (double) (n + losses));
        set(CommanderSignal.PLATOON_SIZE, bodiesOf(this.members));
        set(CommanderSignal.FREE_UNITS, n <= 1 ? 0 : free / (n - 1.0));
        set(CommanderSignal.SPREAD, n <= 1 ? 0 : spread / (n - 1.0));
        set(CommanderSignal.LOW_AMMO, armed == 0 ? 0 : ammo / armed);
        set(CommanderSignal.VETERANCY, veterancy / n);
        set(CommanderSignal.INFANTRY, foot);
        set(CommanderSignal.VEHICLES, hulls.size());
        readHulls(hulls);
        memory.dismounted.entrySet().removeIf(d -> !(this.level.getEntity(d.getKey()) instanceof PmcUnitEntity man)
                || man.getVehicle() != null && man.getVehicle().getId() != d.getValue() || !(this.level.getEntity(d.getValue()) instanceof VehicleEntity v) || v.isWreck());
        // Still aboard means he has not got out yet.
        set(CommanderSignal.DISMOUNTED, memory.dismounted.keySet().stream()
                .filter(id -> this.level.getEntity(id).getVehicle() == null).count());

        boolean radio = HandheldRadioItem.isCarriedBy(this.commander);
        set(CommanderSignal.RADIO, radio ? 1 : 0);
        if (!radio || !this.allowed.allows(CommanderLevel.FULL) || this.enemies.isEmpty()) return;
        for (AbstractUnit crew : FireMissionSupport.crewsInRange(this.level, CrewFacts.Faction.PMC,
                this.owner.getUUID(), this.commander.position(), EasyMode.mortarRadioRange(), FireMissionSupport.ANY)) {
            if (!(crew instanceof PmcUnitEntity pmc) || !CommanderLease.openCrew(pmc, this.now)) continue;
            FireMissionSupport.Kind kind = FireMissionSupport.kindOf(crew);
            if (kind == FireMissionSupport.Kind.MORTAR || kind == FireMissionSupport.Kind.ARTILLERY) this.artillery.add(pmc);
            if (kind == FireMissionSupport.Kind.CAS) this.aircraft.add(pmc);
        }
        set(CommanderSignal.ARTILLERY_READY, this.artillery.size());
        set(CommanderSignal.AIR_SUPPORT_READY, this.aircraft.size());
    }

    /** What a man on foot brings. */
    private void readMan(PmcUnitEntity m) {
        IGun gun = IGun.getIGunOrNull(m.getMainHandItem());
        if (gun != null) {
            // A squad's rifles together do what one machine gun does.
            boolean mg = TimelessAPI.getCommonGunIndex(gun.getGunId(m.getMainHandItem())).map(CommonGunIndex::getType)
                    .map("mg"::equals).orElse(false);
            add(CommanderSignal.MACHINE_GUNS, mg ? 1 : 0.25);
        }
        if (SmallArmsSupport.holdsAntiArmor(m)) add(CommanderSignal.ANTI_TANK, 1);
        IItemHandlerModifiable pockets = RoleKit.inventory(m);
        if (pockets == null) return;
        if (EquipmentDeploy.find(this.level, pockets) != null) add(CommanderSignal.EMPLACEMENTS, 1);
        if (SupportRole.of(m) != SupportRole.COMBAT_ENGINEER) return;
        add(CommanderSignal.ENGINEERS, 1);
        if (SandbagDeploy.ready(m, this.now)) add(CommanderSignal.SANDBAGS, SandbagDeploy.MAX - SandbagDeploy.placed(m));
        for (int slot = RoleKit.FIRST_POCKET; slot < pockets.getSlots(); slot++) {
            ItemStack stack = pockets.getStackInSlot(slot);
            if (!stack.isEmpty() && MineKinds.of(ForgeRegistries.ITEMS.getKey(stack.getItem())) != null) {
                add(CommanderSignal.MINES, stack.getCount());
            }
        }
    }

    private void readDoor() {
        if (!this.allowed.allows(CommanderLevel.COMBAT) || raw(CommanderSignal.INFANTRY) < 2) return;
        int checked = 0;
        for (Enemy e : this.enemies) {
            if (e.dist() > INDOORS_REACH || checked >= INDOORS_CHECKED) return;
            if (e.body() != e.living() || e.group() != Group.INFANTRY && e.group() != Group.MONSTER) continue;
            BlockPos at = e.living().blockPosition();
            if (this.level.canSeeSky(at)) continue;
            checked++;
            double best = Double.MAX_VALUE;
            for (BlockPos p : BlockPos.betweenClosed(at.offset(-DOOR_REACH, -1, -DOOR_REACH), at.offset(DOOR_REACH, 1, DOOR_REACH))) {
                double d = p.distSqr(at);
                if (d >= best || !(LoadedClip.blockAt(this.level, p).getBlock() instanceof DoorBlock)) continue;
                BlockPos lower = DoorSite.find(this.level, p);
                if (lower == null) continue;
                DoorSite site = DoorSite.of(this.level, lower, this.centre);
                if (site.open(this.level) || !site.handOpened(this.level) || BreachOrders.taken(this.level, site)
                        || !ScavengeAccess.claimAllows(this.level, lower, this.owner.getUUID())
                        || !site.room(this.level).contains(at)) continue;
                best = d;
                this.door = site;
            }
            if (this.door == null) continue;
            set(CommanderSignal.ENEMY_INDOORS, 1);
            return;
        }
    }

    private void readHulls(Set<VehicleEntity> hulls) {
        double hurt = 0;
        double ammo = 0;
        double energy = 0;
        boolean airDefence = this.members.stream().anyMatch(m -> m.getVehicle() == null && SmallArmsSupport.holdsLauncher(m));
        for (VehicleEntity hull : hulls) {
            hurt += 1.0 - hull.getHealth() / Math.max(1.0F, hull.getMaxHealth());
            if (hull.hasEnergyStorage() && hull.getMaxEnergy() > 0) {
                energy += 1.0 - hull.getEnergy() / (double) hull.getMaxEnergy();
            }
            Entity driver = hull.getFirstPassenger();
            Facts crew = driver == null ? null : Facts.of(driver.getId());
            if (crew != null) {
                ammo += switch (crew.ammo) {
                    case OK -> 0.0;
                    case LOW -> 0.7;
                    case OUT -> 1.0;
                };
            }
            if (hull.getMainEngineDamaged() || hull.getSubEngineDamaged() || hull.getLeftWheelDamaged()
                    || hull.getRightWheelDamaged() || hull.getTurretDamaged()) {
                add(CommanderSignal.VEHICLE_DISABLED, 1);
            }
            if (hull != this.commander.getVehicle() && hull.getDeltaMovement().horizontalDistance() > 0.08) {
                set(CommanderSignal.MOVING_VEHICLE, 1);
            }
            airDefence |= HullFacts.isAntiAirHull(hull) || HullFacts.isPlaneHull(hull);
            boolean land = HullFacts.isGroundMobileHull(hull);
            if (land && SuppressiveFire.machineGunSeat(hull) >= 0) add(CommanderSignal.MACHINE_GUNS, 1);
            if (land && HullFacts.isTankHull(hull) || hull instanceof TowEntity) add(CommanderSignal.ANTI_TANK, 1);
            if (land && !hull.isInWater()) add(CommanderSignal.TROOPS_ABOARD, cargoOf(hull).size());
        }
        int n = Math.max(1, hulls.size());
        set(CommanderSignal.VEHICLES_HURT, hurt / n);
        set(CommanderSignal.VEHICLE_LOW_AMMO, ammo / n);
        set(CommanderSignal.VEHICLE_LOW_ENERGY, energy / n);
        boolean air = raw(CommanderSignal.ENEMY_HELICOPTER) + raw(CommanderSignal.ENEMY_PLANE) > 0;
        set(CommanderSignal.NO_AIR_DEFENCE, air && !airDefence ? 1 : 0);
    }

    /** Members who ride without crewing it. The commander stays aboard. */
    List<PmcUnitEntity> cargoOf(VehicleEntity hull) {
        List<PmcUnitEntity> out = new ArrayList<>();
        for (Entity p : hull.getPassengers()) {
            if (p != this.commander && p != hull.getFirstPassenger() && p instanceof PmcUnitEntity pmc
                    && this.members.contains(pmc) && RappelSupport.isRappelEligible(hull, pmc)) {
                out.add(pmc);
            }
        }
        return out;
    }

    // --- time and place ------------------------------------------------------------------------------------------

    private void readTime(CommanderMemory memory) {
        boolean contact = !this.enemies.isEmpty();
        if (memory.idleSince == CommanderMemory.NEVER || memory.idleSince > this.now || contact
                || raw(CommanderSignal.FREE_UNITS) < 0.5) {
            memory.idleSince = this.now;
        }
        double quiet = CommanderMemory.age(memory.attackedAt, this.now);
        double sinceContact = CommanderMemory.age(memory.contactAt, this.now);
        set(CommanderSignal.QUIET_TIME, quiet);
        set(CommanderSignal.RECENTLY_ATTACKED, quiet);
        set(CommanderSignal.NO_CONTACT_TIME, contact ? 0 : sinceContact);
        set(CommanderSignal.CONTACT_LOST, contact ? Double.POSITIVE_INFINITY : sinceContact);
        set(CommanderSignal.IDLE_TIME, this.now - memory.idleSince);
        set(CommanderSignal.SINCE_ORDER, CommanderMemory.age(memory.orderedAt, this.now));
        boolean hit = this.owner.getLastHurtByMob() != null;
        set(CommanderSignal.PLAYER_ATTACKED, hit ? this.owner.tickCount - this.owner.getLastHurtByMobTimestamp()
                : Double.POSITIVE_INFINITY);
        set(CommanderSignal.PLAYER_NEAR, this.owner.position().distanceTo(this.centre));
    }

    private void readPlace() {
        BlockPos at = this.commander.getRootVehicle().blockPosition();
        Facts.Ground ground = Facts.readGround(this.level, at);
        boolean open = ground != Facts.Ground.FOREST && ground != Facts.Ground.URBAN && this.level.canSeeSky(at.above());
        set(CommanderSignal.IN_OPEN, open ? 1 : 0);
        set(CommanderSignal.FOREST, ground == Facts.Ground.FOREST ? 1 : 0);
        set(CommanderSignal.URBAN, ground == Facts.Ground.URBAN ? 1 : 0);
        set(CommanderSignal.NIGHT, this.level.isNight() ? 1 : 0);
        set(CommanderSignal.STORM, this.level.isThundering() ? 1 : 0);
        FobInstance fob = FobManager.get(this.level).getFobForOwner(this.owner.getUUID());
        set(CommanderSignal.AT_FOB, fob != null && fob.commandPos != null
                && fob.commandPos.distSqr(at) <= (double) FobSupport.masterSize() * FobSupport.masterSize() / 4 ? 1 : 0);

        BlockPos bag = SandbagSupport.findNearestFree(this.level, at, TRENCH_REACH, null);
        TrenchNetworks.NetworkDetail net = TrenchNetworks.get(this.level).findNearbyNetwork(at, TRENCH_REACH);
        int places = bag == null ? 0 : 1;
        this.digSpot = bag;
        if (net != null && !net.cells().isEmpty()) {
            places += net.cells().size();
            double best = Double.MAX_VALUE;
            for (long packed : net.cells()) {
                BlockPos cell = BlockPos.of(packed);
                if (cell.distSqr(at) >= best) continue;
                best = cell.distSqr(at);
                this.digSpot = cell;
            }
        }
        set(CommanderSignal.TRENCH_NEAR, places);
    }

    private void readWatches(CommanderOrderTable table) {
        for (int i = 0; i < table.watches().size(); i++) {
            CommanderOrderTable.Watch w = table.watches().get(i);
            int n = 0;
            for (Enemy e : this.enemies) {
                if (e.body().distanceToSqr(this.commander) > w.radius() * w.radius()) continue;
                if (w.match().stream().anyMatch(row -> TargetStack.matches(row, this.commander, e.living()))) n++;
            }
            this.raw[CommanderSignal.VALUES.length + i] = n;
        }
    }
}
