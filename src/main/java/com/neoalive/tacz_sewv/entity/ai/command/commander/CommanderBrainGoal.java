package com.neoalive.tacz_sewv.entity.ai.command.commander;

import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Locale;

import javax.annotation.Nullable;

import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.ai.goal.Goal;
import net.nekoyuni.SimpleEnemyMod.entity.unit.PmcUnitEntity;

import com.neoalive.tacz_sewv.crew.Veterancy;
import com.neoalive.tacz_sewv.entity.ai.command.commander.CommanderOrderTable.Scored;
import com.neoalive.tacz_sewv.entity.ai.command.commander.CommanderOrderTable.Spec;
import com.neoalive.tacz_sewv.entity.ai.command.platoon.Platoon;
import com.neoalive.tacz_sewv.entity.ai.command.platoon.PlatoonRegistry;
import com.neoalive.tacz_sewv.entity.ai.utility.Doctrine;
import com.neoalive.tacz_sewv.entity.ai.utility.DoctrineKnobs;
import com.neoalive.tacz_sewv.entity.unit.PmcCommanderEntity;

/**
 * A commander giving orders on his own. Reads {@link CommanderFacts}, scores every order in the
 * {@link CommanderOrderTable}, checks the best ones with {@link CommanderPlans} and gives one of them. Doing nothing is
 * the normal answer. The stages are {@code TacticalBrain}'s, but an order is an event, so there is no plan to defend:
 * cooldowns and the lease on each unit keep him from fussing. Claims no flags.
 *
 * <p>Works only while his owner is online in the same dimension, since the orders are the player's own.
 */
public class CommanderBrainGoal extends Goal {

    private static final int FIGHT_TICKS = 60;
    private static final int CALM_TICKS = 200;
    private static final int ALERT_GAP = 20;
    /** Wait before trying again an order nobody could take after all. */
    private static final int FAILED_TICKS = 600;
    /** Orders this many temperatures behind the best are not worth the costly checks. */
    private static final double WINDOW = 3.0;
    private static final int MAX_CHOICES = 4;

    private final PmcCommanderEntity commander;
    private long lastDecision = CommanderMemory.NEVER;

    public CommanderBrainGoal(PmcCommanderEntity commander) {
        this.commander = commander;
        this.setFlags(EnumSet.noneOf(Flag.class));
    }

    @Override
    public boolean canUse() {
        return !this.commander.level().isClientSide() && this.commander.isAlive()
                && this.commander.commanderLevel() != CommanderLevel.OFF;
    }

    @Override
    public void tick() {
        CommanderMemory memory = this.commander.memory;
        long now = this.commander.level().getGameTime();
        boolean due = memory.nextDecision == CommanderMemory.NEVER || now >= memory.nextDecision
                || memory.nextDecision - now > CALM_TICKS * 2L;
        boolean woken = memory.alert && CommanderMemory.age(this.lastDecision, now) >= ALERT_GAP;
        if (!due && !woken) return;
        memory.alert = false;
        this.lastDecision = now;
        Doctrine doctrine = Doctrine.forCrew(this.commander);
        boolean fight = CommanderMemory.age(memory.contactAt, now) < 200 || CommanderMemory.age(memory.attackedAt, now) < 200;
        memory.nextDecision = now + Math.round((fight ? FIGHT_TICKS : CALM_TICKS) * pace(doctrine));
        decide(doctrine, now);
    }

    /** Veterans and doctrines with initiative look up more often. */
    private double pace(Doctrine doctrine) {
        return Mth.clamp(1.0 - 0.3 * doctrine.get(Doctrine.Axis.INITIATIVE) - 0.1 * Veterancy.level(this.commander), 0.4, 1.5);
    }

    @Nullable
    private static CommanderFacts read(PmcCommanderEntity commander, CommanderOrderTable table) {
        if (!(commander.level() instanceof ServerLevel level) || commander.getOwnerUUID() == null) return null;
        ServerPlayer owner = level.getServer().getPlayerList().getPlayer(commander.getOwnerUUID());
        Platoon platoon = PlatoonRegistry.platoonOf(level, commander.getId());
        if (owner == null || owner.level() != level || platoon == null || platoon.commanderId() != commander.getId()) return null;
        return new CommanderFacts(level, owner, commander, platoon, table);
    }

    private void decide(Doctrine doctrine, long now) {
        CommanderOrderTable table = CommanderOrderTable.active();
        CommanderFacts facts = read(this.commander, table);
        if (facts == null) return;
        CommanderMemory memory = this.commander.memory;
        double temperature = CommanderOrderTable.temperature(Veterancy.level(this.commander));

        List<Scored> choices = new ArrayList<>();
        List<CommanderPlans.Plan> plans = new ArrayList<>();
        for (Scored s : table.rank(facts.strength, doctrine, facts.allowed, o -> memory.ready(o, now))) {
            if (choices.size() == MAX_CHOICES || !choices.isEmpty()
                    && s.score() < choices.get(0).score() - WINDOW * temperature) break;
            CommanderPlans.Plan plan = CommanderPlans.of(facts, s.order(), table.spec(s.order()));
            if (plan == null) continue;
            choices.add(s);
            plans.add(plan);
        }
        // One that turns out to be impossible after all gives way to the next.
        while (!choices.isEmpty()) {
            CommanderOrder order = CommanderOrderTable.pick(choices, temperature, this.commander.getRandom().nextDouble());
            int i = choices.stream().map(Scored::order).toList().indexOf(order);
            choices.remove(i);
            if (give(facts, table.spec(order), order, plans.remove(i), doctrine, table)) return;
            memory.coolDown(order, now + FAILED_TICKS);
        }
    }

    private boolean give(CommanderFacts facts, Spec spec, CommanderOrder order, CommanderPlans.Plan plan,
                         Doctrine doctrine, CommanderOrderTable table) {
        List<PmcUnitEntity> took = plan.issue().get();
        if (took.isEmpty()) return false;
        if (plan.seconds() > 0) {
            for (PmcUnitEntity unit : took) CommanderLease.write(unit, order, plan.seconds());
        }
        boolean support = order == CommanderOrder.ARTILLERY || order == CommanderOrder.AIR_STRIKE;
        CommanderMemory memory = this.commander.memory;
        memory.coolDown(order, facts.now
                + Math.round(spec.cooldown() * (support ? DoctrineKnobs.supportCooldownScale(doctrine) : 1.0)));
        memory.orderedAt = facts.now;
        this.commander.playDispatch();
        CommanderReport.given(facts, order, took, table.reason(order, facts.strength, doctrine));
        return true;
    }

    /** What he sees and what he makes of it, for {@code /sewv debug commander}. Gives no order. */
    public static List<String> describe(PmcCommanderEntity commander) {
        List<String> out = new ArrayList<>();
        CommanderOrderTable table = CommanderOrderTable.active();
        CommanderFacts facts = read(commander, table);
        out.add("level=" + commander.commanderLevel().key + " vet=" + Veterancy.level(commander));
        if (facts == null) {
            out.add("no platoon, or the owner is not here");
            return out;
        }
        StringBuilder seen = new StringBuilder();
        for (int i = 1; i < facts.strength.length; i++) {
            if (facts.strength[i] <= 0) continue;
            String name = i < CommanderSignal.VALUES.length ? CommanderSignal.VALUES[i].key
                    : table.watches().get(i - CommanderSignal.VALUES.length).name();
            seen.append(String.format(Locale.ROOT, "%s=%.2f ", name, facts.strength[i]));
        }
        out.add(seen.toString());
        Doctrine doctrine = Doctrine.forCrew(commander);
        for (Scored s : table.rank(facts.strength, doctrine, CommanderLevel.FULL, o -> true)) {
            Spec spec = table.spec(s.order());
            String why = !facts.allowed.allows(spec.level()) ? "needs " + spec.level().key
                    : !commander.memory.ready(s.order(), facts.now) ? "cooling down"
                    : CommanderPlans.of(facts, s.order(), spec) == null ? "nobody or nowhere" : "ready";
            out.add(String.format(Locale.ROOT, "%s %.0f %s", s.order().key, s.score(), why));
        }
        return out;
    }
}
