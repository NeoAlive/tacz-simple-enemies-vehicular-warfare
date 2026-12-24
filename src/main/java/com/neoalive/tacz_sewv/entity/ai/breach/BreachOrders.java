package com.neoalive.tacz_sewv.entity.ai.breach;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import javax.annotation.Nullable;

import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.level.block.LevelEvent;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.event.ForgeEventFactory;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.network.PacketDistributor;
import net.nekoyuni.SimpleEnemyMod.entity.unit.AbstractUnit;
import net.nekoyuni.SimpleEnemyMod.entity.unit.PmcUnitEntity;

import com.neoalive.tacz_sewv.TaczSewv;
import com.neoalive.tacz_sewv.entity.ai.breach.BreachRules.Phase;
import com.neoalive.tacz_sewv.entity.ai.breach.BreachRules.Side;
import com.neoalive.tacz_sewv.entity.ai.breach.BreachRules.Slot;
import com.neoalive.tacz_sewv.entity.ai.core.VehicleTargeting;
import com.neoalive.tacz_sewv.entity.ai.support.GrenadeSupport;
import com.neoalive.tacz_sewv.entity.ai.support.OrderStandDown;
import com.neoalive.tacz_sewv.entity.ai.support.PmcDownedSupport;
import com.neoalive.tacz_sewv.init.ModSounds;
import com.neoalive.tacz_sewv.network.NetworkHandler;
import com.neoalive.tacz_sewv.network.PacketDoorBreached;
import com.neoalive.tacz_sewv.order.OrderReport;
import com.neoalive.tacz_sewv.spawn.TankSpawner.TankFaction;
import com.neoalive.tacz_sewv.util.LoadedTerrain;

/**
 * Teams stacked at a door. {@link BreachRules#next} walks a team through its phases once a tick,
 * {@link BreachGoal} moves the men. Transient like every order here that names units by network id.
 */
@Mod.EventBusSubscriber(modid = TaczSewv.MODID, bus = Mod.EventBusSubscriber.Bus.FORGE)
public final class BreachOrders {

    /** A man counts as on his spot inside this. */
    static final double SETTLE = 0.7;
    /** Shallowest room a grenade is thrown into. */
    private static final int FRAG_DEPTH = 3;
    private static final int[] FRAG_FUSE = {50, 40};
    private static final String[] FRAG_IDS = {GrenadeSupport.ID_HAND, GrenadeSupport.ID_RGO};

    static final class Man {
        final PmcUnitEntity unit;
        final BlockPos slot;
        /** Stands with a wall at his front, so he can put his back to it. */
        final boolean wall;
        /** His place in the room, null to hold the door from outside. */
        @Nullable
        BlockPos spot;
        boolean ready;

        Man(PmcUnitEntity unit, BlockPos slot, boolean wall) {
            this.unit = unit;
            this.slot = slot;
            this.wall = wall;
        }
    }

    public static final class Team {
        final ServerLevel level;
        @Nullable
        final UUID owner;
        final DoorSite site;
        /** In the order they go in. */
        final List<Man> men = new ArrayList<>();
        BreachMethod method = BreachMethod.KICK;
        boolean go;
        Phase phase = Phase.STACKING;
        long since;
        @Nullable
        Man opener;
        /** Game time the grenade is through, 0 while it is still to be thrown. */
        long fragDone;
        @Nullable
        BlockPos fragAt;

        Team(ServerLevel level, @Nullable UUID owner, DoorSite site) {
            this.level = level;
            this.owner = owner;
            this.site = site;
            this.since = level.getGameTime();
        }

        /** The man at the door. Another one takes over when he is gone. */
        @Nullable
        Man opener() {
            if (this.opener == null || !this.men.contains(this.opener)) {
                this.opener = null;
                if (this.method == BreachMethod.FRAG) {
                    for (Man man : this.men) {
                        if (this.opener == null && frag(man.unit) != null) this.opener = man;
                    }
                }
                if (this.opener == null && !this.men.isEmpty()) this.opener = this.men.get(0);
            }
            return this.opener;
        }
    }

    private static final Map<Integer, Team> BY_UNIT = new HashMap<>();
    private static final List<Team> TEAMS = new ArrayList<>();

    private BreachOrders() {}

    @Nullable
    public static Team teamOf(AbstractUnit unit) {
        return BY_UNIT.isEmpty() ? null : BY_UNIT.get(unit.getId());
    }

    public static boolean has(AbstractUnit unit) {
        return teamOf(unit) != null;
    }

    /** Past the stack, where SEM's own door goal must keep its hands off. */
    public static boolean breaching(AbstractUnit unit) {
        Team team = teamOf(unit);
        return team != null && team.phase != Phase.STACKING;
    }

    /** The team of {@code owner} at the door {@code cell} belongs to. */
    @Nullable
    public static Team teamAt(ServerLevel level, UUID owner, BlockPos cell) {
        for (Team team : TEAMS) {
            if (team.level == level && owner.equals(team.owner) && team.site.cells().contains(cell)) return team;
        }
        return null;
    }

    /** Whether a team is at {@code site} already, anybody's. */
    public static boolean taken(ServerLevel level, DoorSite site) {
        for (Team team : TEAMS) {
            if (team.level == level && team.site.cells().contains(site.cells().get(0))) return true;
        }
        return false;
    }

    /**
     * Stacks {@code units} at {@code site}, nearest first, as many as fit. With {@code go} they go in as soon as they
     * stand. {@code owner} null reports to nobody.
     */
    public static int stack(ServerLevel level, @Nullable UUID owner, Collection<? extends PmcUnitEntity> units,
                            DoorSite site, Side side, BreachMethod method, boolean go) {
        Vec3 door = Vec3.atBottomCenterOf(site.cells().get(0));
        List<PmcUnitEntity> free = new ArrayList<>(units);
        free.sort(Comparator.comparingDouble(u -> u.distanceToSqr(door)));

        List<BlockPos> cells = new ArrayList<>();
        List<Boolean> walls = new ArrayList<>();
        int left = site.room(level, true);
        int right = site.room(level, false);
        if (left + right > 0) {
            for (Slot slot : BreachRules.deal(free.size(), side, leftNearer(site, free), left, right)) {
                BlockPos cell = site.cell(level, slot);
                if (cell == null) continue;
                cells.add(cell);
                walls.add(slot.row() == 0);
            }
        } else {
            for (BlockPos cell : site.file(level)) {
                cells.add(cell);
                walls.add(false);
            }
        }
        if (cells.isEmpty() || free.isEmpty()) return 0;

        Team team = new Team(level, owner, site);
        team.method = method;
        team.go = go;
        free = new ArrayList<>(free.subList(0, Math.min(free.size(), cells.size())));
        for (int i = 0; i < cells.size() && !free.isEmpty(); i++) {
            Vec3 at = Vec3.atBottomCenterOf(cells.get(i));
            PmcUnitEntity best = free.get(0);
            for (PmcUnitEntity unit : free) {
                if (unit.distanceToSqr(at) < best.distanceToSqr(at)) best = unit;
            }
            free.remove(best);
            OrderStandDown.clearForNewOrder(best, "Breach");
            OrderStandDown.toIdle(best);
            team.men.add(new Man(best, cells.get(i), walls.get(i)));
            BY_UNIT.put(best.getId(), team);
        }
        TEAMS.add(team);
        if (go) arm(team, method);
        return team.men.size();
    }

    private static boolean leftNearer(DoorSite site, List<PmcUnitEntity> units) {
        BlockPos cell = site.cells().get(0);
        var right = site.in().getClockWise();
        double sum = 0;
        for (PmcUnitEntity unit : units) {
            sum += (unit.getX() - cell.getX() - 0.5) * right.getStepX() + (unit.getZ() - cell.getZ() - 0.5) * right.getStepZ();
        }
        return sum < 0;
    }

    /** Sends a stacked team in, or tells one still walking up to go in when it stands. */
    public static int go(Team team, BreachMethod method) {
        if (team.phase.compareTo(Phase.STACKED) > 0) return 0;
        arm(team, method);
        return team.men.size();
    }

    private static void arm(Team team, BreachMethod method) {
        team.method = method;
        team.go = true;
        team.opener = null;
        Man man = team.opener();
        if (method == BreachMethod.FRAG && (man == null || frag(man.unit) == null)) {
            team.method = BreachMethod.KICK;
            report(team, "no_grenade", ChatFormatting.YELLOW);
        }
    }

    /** A fragmentation grenade {@code unit} may throw, or null. */
    @Nullable
    static String frag(AbstractUnit unit) {
        if (GrenadeSupport.Cadence.forUnit(unit) == GrenadeSupport.Cadence.NONE) return null;
        Set<String> has = GrenadeSupport.availableIds(unit, TankFaction.PMC);
        for (String id : FRAG_IDS) {
            if (has.contains(id) && GrenadeSupport.hasThrowsRemaining(unit, id)) return id;
        }
        return null;
    }

    public static boolean carriesFrag(AbstractUnit unit) {
        return frag(unit) != null;
    }

    static void fragThrown(Team team, String id) {
        team.fragDone = team.level.getGameTime() + (id.equals(FRAG_IDS[0]) ? FRAG_FUSE[0] : FRAG_FUSE[1]) + 4;
    }

    static void skipFrag(Team team) {
        team.fragDone = team.level.getGameTime();
    }

    /** Where the grenade goes, or null when the room is too small or somebody friendly is in it. */
    @Nullable
    private static BlockPos fragSpot(Team team, List<BlockPos> room) {
        BlockPos best = null;
        AABB box = null;
        for (BlockPos cell : room) {
            box = box == null ? new AABB(cell) : box.minmax(new AABB(cell));
            BreachRules.Cell c = team.site.measure(team.level, cell, false);
            if (c.lateral() == 0 && c.depth() >= FRAG_DEPTH && c.depth() <= FRAG_DEPTH + 1) best = cell;
        }
        if (best == null || team.men.isEmpty()) return null;
        PmcUnitEntity eye = team.men.get(0).unit;
        for (LivingEntity e : team.level.getEntitiesOfClass(LivingEntity.class, box.expandTowards(0, 1, 0))) {
            boolean ours = e instanceof Player p ? VehicleTargeting.isFriendlyPlayer(eye, p) : VehicleTargeting.isNonHostile(eye, e);
            if (ours && room.contains(e.blockPosition())) return null;
        }
        return best;
    }

    /** Opens the way: a kick takes the door off for good unless the world forbids grief, quiet just opens it. */
    static void open(Team team, PmcUnitEntity by, boolean kick) {
        ServerLevel level = team.level;
        boolean gone = kick && ForgeEventFactory.getMobGriefingEvent(level, by);
        if (kick) {
            level.playSound(null, team.site.cells().get(0), gone ? ModSounds.DOOR_BREACH.get() : ModSounds.PUSH.get(),
                    SoundSource.NEUTRAL, 1.0F, 1.0F);
        }
        for (BlockPos cell : team.site.cells()) {
            BlockState state = level.getBlockState(cell);
            if (!(state.getBlock() instanceof DoorBlock door)) continue;
            if (!gone) {
                if (!state.getValue(DoorBlock.OPEN)) door.setOpen(by, level, state, cell, true);
                continue;
            }
            NetworkHandler.CHANNEL.send(PacketDistributor.TRACKING_CHUNK.with(() -> level.getChunkAt(cell)),
                    new PacketDoorBreached(cell, state, team.site.in()));
            level.levelEvent(LevelEvent.PARTICLES_DESTROY_BLOCK, cell, Block.getId(state));
            int quiet = Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE | Block.UPDATE_SUPPRESS_DROPS;
            BlockPos up = cell.above();
            if (level.getBlockState(up).getBlock() instanceof DoorBlock) level.setBlock(up, Blocks.AIR.defaultBlockState(), quiet);
            level.setBlock(cell, Blocks.AIR.defaultBlockState(), quiet);
        }
    }

    /** Silent: a new order took the unit away. */
    public static void clear(AbstractUnit unit) {
        if (BY_UNIT.isEmpty()) return;
        Team team = BY_UNIT.remove(unit.getId());
        if (team != null) team.men.removeIf(man -> man.unit == unit);
    }

    public static void clearAll() {
        BY_UNIT.clear();
        TEAMS.clear();
    }

    @SubscribeEvent
    public static void onServerTick(TickEvent.ServerTickEvent event) {
        if (event.phase != TickEvent.Phase.END || TEAMS.isEmpty()) return;
        Iterator<Team> it = TEAMS.iterator();
        while (it.hasNext()) {
            Team team = it.next();
            if (tick(team)) continue;
            it.remove();
            for (Man man : team.men) BY_UNIT.remove(man.unit.getId());
        }
    }

    /** Returns whether the team goes on. */
    private static boolean tick(Team team) {
        team.men.removeIf(man -> {
            boolean out = !man.unit.isAlive() || man.unit.isRemoved() || man.unit.isPassenger()
                    || PmcDownedSupport.isDowned(man.unit) || man.unit.level() != team.level;
            if (out) BY_UNIT.remove(man.unit.getId());
            return out;
        });
        if (!team.men.isEmpty() && !LoadedTerrain.loadedAt(team.level, team.site.cells().get(0))) return false;
        long now = team.level.getGameTime();
        int ready = 0;
        for (Man man : team.men) {
            BlockPos at = team.phase == Phase.ENTERING ? man.spot : man.slot;
            man.ready = at == null || man.unit.distanceToSqr(Vec3.atBottomCenterOf(at)) < SETTLE * SETTLE;
            if (man.ready) ready++;
        }
        boolean frag = team.method == BreachMethod.FRAG;
        Phase next = BreachRules.next(team.phase, now - team.since, team.men.size(), ready, team.go,
                team.site.open(team.level), frag, team.fragDone > 0 && now >= team.fragDone);
        if (next == team.phase) return true;
        enter(team, next, now);
        return next != Phase.DONE;
    }

    private static void enter(Team team, Phase next, long now) {
        Phase last = team.phase;
        team.phase = next;
        team.since = now;
        switch (next) {
            case STACKED -> {
                if (!team.go) report(team, "stacked", ChatFormatting.GREEN);
            }
            case FRAG -> {
                team.fragAt = fragSpot(team, team.site.room(team.level));
                if (team.fragAt == null) skipFrag(team);
            }
            case ENTERING -> {
                List<BlockPos> room = team.site.room(team.level);
                List<BreachRules.Cell> cells = new ArrayList<>(room.size());
                for (BlockPos cell : room) cells.add(team.site.measure(team.level, cell, true));
                int[] spots = BreachRules.spots(cells, team.men.size());
                for (int i = 0; i < spots.length; i++) team.men.get(i).spot = spots[i] < 0 ? null : room.get(spots[i]);
            }
            case DONE -> {
                if (team.men.isEmpty()) return;
                if (last == Phase.CLEARING) report(team, "complete", ChatFormatting.GREEN);
                else report(team, last == Phase.STACKING ? "no_reach" : "failed", ChatFormatting.GRAY);
            }
            default -> {}
        }
    }

    private static void report(Team team, String what, ChatFormatting color) {
        if (team.owner == null) return;
        ServerPlayer player = team.level.getServer().getPlayerList().getPlayer(team.owner);
        if (player == null) return;
        boolean sentence = what.equals("complete") || what.equals("no_grenade");
        OrderReport.ok(player, NetworkHandler.orderLine("breach", sentence ? null : team.men.size(),
                Component.translatable("message.tacz_sewv.breach." + what).withStyle(color)));
    }
}
