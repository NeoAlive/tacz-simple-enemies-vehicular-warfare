package com.neoalive.tacz_sewv.entity.ai.command.commander;

import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import com.google.gson.JsonElement;
import com.google.gson.JsonParser;
import net.minecraft.resources.ResourceLocation;

import com.neoalive.tacz_sewv.entity.ai.utility.Doctrine;
import com.neoalive.tacz_sewv.util.PackDataReload;

/** Headless check of the commander's order table and of what the shipped numbers do. */
public final class CommanderOrderSelfCheck {

    private static CommanderOrderTable table;
    private static final Set<CommanderOrder> WON = EnumSet.noneOf(CommanderOrder.class);

    public static void main(String[] args) throws Exception {
        boolean on = false;
        assert on = true;
        if (!on) throw new IllegalStateException("run with -ea, or this checks nothing");

        JsonElement shipped;
        try (var in = CommanderOrderSelfCheck.class.getResourceAsStream("/data/tacz_sewv/sewv/commander/orders.json")) {
            shipped = JsonParser.parseReader(new InputStreamReader(in, StandardCharsets.UTF_8));
        }
        table = CommanderOrderTable.parse(Map.of(id("orders"), shipped));
        assert PackDataReload.findings().isEmpty() : "shipped table warns: " + PackDataReload.findings();
        for (CommanderOrder o : CommanderOrder.VALUES) {
            assert table.spec(o) != null : "no row for " + o;
            assert table.spec(o).level() == o.level : o + " ships on another level than its default";
        }

        scales();
        scenarios();
        levelsAndCooldowns();
        doctrine();
        picks();
        reasons();
        packs(shipped);
        System.out.println("commander order self-check: OK");
    }

    private static void scales() {
        CommanderOrderTable.Scale up = new CommanderOrderTable.Scale(200, 2400);
        assert up.of(0) == 0 && up.of(1300) == 0.5 && up.of(Double.POSITIVE_INFINITY) == 1;
        CommanderOrderTable.Scale down = new CommanderOrderTable.Scale(200, 20);
        assert down.of(20) == 1 && down.of(110) == 0.5 && down.of(Double.POSITIVE_INFINITY) == 0 : "never is not recent";
        assert up.of(Double.NaN) == 0;
    }

    /** Each order leads in the situation it is there for. */
    private static void scenarios() {
        assert rank(calm()).isEmpty() : "a commander with nothing to react to orders " + rank(calm());

        leads(CommanderOrder.PATROL, idle());
        leads(CommanderOrder.SEARCH, lost());
        leads(CommanderOrder.SCAVENGE, idle().set(CommanderSignal.LOW_AMMO, 0.9));
        leads(CommanderOrder.DIG_IN, calm().set(CommanderSignal.TRENCH_NEAR, 4).set(CommanderSignal.ENEMY_ARTILLERY, 1)
                .set(CommanderSignal.RECENTLY_ATTACKED, 40));
        leads(CommanderOrder.ESCORT_ARMOUR, idle().set(CommanderSignal.IDLE_TIME, 0)
                .set(CommanderSignal.MOVING_VEHICLE, 1).set(CommanderSignal.VEHICLES, 2));
        leads(CommanderOrder.FORM_UP, calm().set(CommanderSignal.SPREAD, 60).set(CommanderSignal.PLATOON_SIZE, 7)
                .set(CommanderSignal.QUIET_TIME, 1200));
        leads(CommanderOrder.MOUNT_UP, idle().set(CommanderSignal.DISMOUNTED, 4));

        leads(CommanderOrder.TAKE_COVER, fight().set(CommanderSignal.ENEMY_INFANTRY, 3)
                .set(CommanderSignal.RECENTLY_ATTACKED, 10).set(CommanderSignal.IN_OPEN, 1)
                .set(CommanderSignal.PLATOON_HURT, 0.3));
        leads(CommanderOrder.SUPPRESS, fight().set(CommanderSignal.ENEMY_INFANTRY, 5)
                .set(CommanderSignal.MACHINE_GUNS, 3));
        leads(CommanderOrder.SUPPRESS, fight().set(CommanderSignal.ENEMY_INFANTRY, 3));
        leads(CommanderOrder.FOCUS_FIRE, fight().set(CommanderSignal.ENEMY_ARMOUR, 1).set(CommanderSignal.ANTI_TANK, 2));
        leads(CommanderOrder.FOCUS_FIRE, fight().set(CommanderSignal.HEAVY_CREATURE, 1));
        leads(CommanderOrder.FALL_BACK, fight().set(CommanderSignal.ENEMY_ARMOUR, 2).set(CommanderSignal.OUTGUNNED, 1)
                .set(CommanderSignal.PLATOON_HURT, 0.5).set(CommanderSignal.OUTNUMBERED, 2)
                .set(CommanderSignal.RECENTLY_ATTACKED, 20).set(CommanderSignal.IN_OPEN, 1));
        leads(CommanderOrder.DISMOUNT, fight().set(CommanderSignal.TROOPS_ABOARD, 5)
                .set(CommanderSignal.ENEMY_ARMOUR, 1));
        leads(CommanderOrder.HOLD_FIRE, fight().set(CommanderSignal.ENEMY_INFANTRY, 3)
                .set(CommanderSignal.ENEMY_FAR, 130).set(CommanderSignal.ENEMY_CLOSE, 130)
                .set(CommanderSignal.UNNOTICED, 1).set(CommanderSignal.MACHINE_GUNS, 1));

        leads(CommanderOrder.ARTILLERY, far().set(CommanderSignal.ENEMY_INFANTRY, 6)
                .set(CommanderSignal.ENEMY_CLUSTERED, 5).set(CommanderSignal.ENEMY_STATIONARY, 500)
                .set(CommanderSignal.ARTILLERY_READY, 1));
        leads(CommanderOrder.AIR_STRIKE, far().set(CommanderSignal.ENEMY_ARMOUR, 2).set(CommanderSignal.OUTGUNNED, 1)
                .set(CommanderSignal.AIR_SUPPORT_READY, 1));
        leads(CommanderOrder.LAY_MINES, far().set(CommanderSignal.ENEMY_ARMOUR, 2).set(CommanderSignal.ENGINEERS, 2)
                .set(CommanderSignal.MINES, 6));
        leads(CommanderOrder.SANDBAGS, far().set(CommanderSignal.ENEMY_INFANTRY, 4).set(CommanderSignal.ENGINEERS, 2)
                .set(CommanderSignal.SANDBAGS, 2).set(CommanderSignal.IN_OPEN, 1));
        leads(CommanderOrder.EMPLACEMENT, far().set(CommanderSignal.ENEMY_ARMOUR, 1)
                .set(CommanderSignal.ENEMY_INFANTRY, 2).set(CommanderSignal.EMPLACEMENTS, 1)
                .set(CommanderSignal.ENEMY_FAR, 100));
        leads(CommanderOrder.BREACH, fight().set(CommanderSignal.ENEMY_INFANTRY, 1).set(CommanderSignal.INFANTRY, 4)
                .set(CommanderSignal.ENEMY_INDOORS, 1));
        assert WON.size() == CommanderOrder.VALUES.length : "never leads: " + EnumSet.complementOf(EnumSet.copyOf(WON));

        // What must not happen.
        assert absent(CommanderOrder.PATROL, fight()) && absent(CommanderOrder.SCAVENGE,
                fight().set(CommanderSignal.LOW_AMMO, 1)) : "idle work in a fight";
        assert absent(CommanderOrder.SUPPRESS, fight().set(CommanderSignal.ENEMY_INFANTRY, 5)
                .set(CommanderSignal.MACHINE_GUNS, 3).set(CommanderSignal.LOW_AMMO, 0.9)) : "suppresses without ammunition";
        assert absent(CommanderOrder.SUPPRESS, fight().set(CommanderSignal.ENEMY_INFANTRY, 1)) : "suppresses one man";
        assert absent(CommanderOrder.HOLD_FIRE, fight().set(CommanderSignal.UNNOTICED, 1)
                .set(CommanderSignal.ENEMY_FAR, 130).set(CommanderSignal.RECENTLY_ATTACKED, 10)) : "holds fire under fire";
        assert absent(CommanderOrder.BREACH, fight().set(CommanderSignal.ENEMY_INFANTRY, 6)
                .set(CommanderSignal.INFANTRY, 6)) : "breaches with nobody inside";
        assert absent(CommanderOrder.ARTILLERY, fight().set(CommanderSignal.ENEMY_CLUSTERED, 5)
                .set(CommanderSignal.ARTILLERY_READY, 1).set(CommanderSignal.RADIO, 1)
                .set(CommanderSignal.ENEMY_CLOSE, 12)) : "shells his own position";
        assert absent(CommanderOrder.FALL_BACK, idle().set(CommanderSignal.PLATOON_HURT, 0.6)
                .set(CommanderSignal.LOSSES, 0.5)) : "falls back from nothing";
    }

    private static void levelsAndCooldowns() {
        double[] s = strengths(fight().set(CommanderSignal.ENEMY_INFANTRY, 5).set(CommanderSignal.MACHINE_GUNS, 3));
        assert table.rank(s, Doctrine.NEUTRAL, CommanderLevel.OFF, o -> true).isEmpty();
        assert table.rank(s, Doctrine.NEUTRAL, CommanderLevel.ROUTINE, o -> true).isEmpty() : "routine fights";
        assert table.rank(s, Doctrine.NEUTRAL, CommanderLevel.COMBAT, o -> o != CommanderOrder.SUPPRESS).stream()
                .noneMatch(o -> o.order() == CommanderOrder.SUPPRESS) : "ignores a cooldown";
    }

    private static void doctrine() {
        Raw hurt = fight().set(CommanderSignal.ENEMY_INFANTRY, 6).set(CommanderSignal.OUTNUMBERED, 2.5)
                .set(CommanderSignal.PLATOON_HURT, 0.35);
        int[] bold = new int[Doctrine.Axis.VALUES.length];
        int[] careful = bold.clone();
        bold[Doctrine.Axis.AGGRESSION.ordinal()] = 5;
        careful[Doctrine.Axis.PRESERVATION.ordinal()] = 5;
        double[] s = strengths(hurt);
        double neutral = table.score(CommanderOrder.FALL_BACK, s, Doctrine.NEUTRAL);
        assert table.score(CommanderOrder.FALL_BACK, s, Doctrine.ofAxes(bold)) < neutral
                && table.score(CommanderOrder.FALL_BACK, s, Doctrine.ofAxes(careful)) > neutral : "doctrine has no say";
    }

    private static void picks() {
        List<CommanderOrderTable.Scored> r = List.of(new CommanderOrderTable.Scored(CommanderOrder.SUPPRESS, 70),
                new CommanderOrderTable.Scored(CommanderOrder.TAKE_COVER, 62));
        double green = share(r, 0);
        double veteran = share(r, 3);
        assert green > 0.55 && green < 0.85 : "a green commander takes the best order " + green;
        assert veteran > 0.9 : "a veteran takes it " + veteran;
        assert CommanderOrderTable.pick(r, 4, 0) == CommanderOrder.SUPPRESS
                && CommanderOrderTable.pick(r, 4, 1) != null;
    }

    private static double share(List<CommanderOrderTable.Scored> r, int veterancy) {
        int best = 0;
        for (int i = 0; i < 1000; i++) {
            if (CommanderOrderTable.pick(r, CommanderOrderTable.temperature(veterancy), i / 1000.0) == r.get(0).order()) best++;
        }
        return best / 1000.0;
    }

    private static void packs(JsonElement shipped) {
        // A pack adds a watch, weighs it, and leaves the other rows alone.
        CommanderOrderTable t = CommanderOrderTable.parse(Map.of(id("orders"), shipped, id("zz_pack"), JsonParser.parseString("""
                {"merge": "replace",
                 "watch": {"wardens": {"match": "minecraft:warden", "radius": 400, "full": 1}},
                 "signals": {"enemyInfantry": {"full": 2}},
                 "orders": {"patrol": {"minScore": 10, "wardens": 50}}}""")));
        int at = -1;
        for (int i = 0; i < t.watches().size(); i++) {
            if (t.watches().get(i).name().equals("wardens")) at = CommanderSignal.VALUES.length + i;
        }
        assert at >= 0 && t.watches().size() == 3 && t.signalCount() == CommanderSignal.VALUES.length + 3;
        assert t.watches().get(at - CommanderSignal.VALUES.length).radius() == 256 : "radius is bounded";
        double[] raw = new double[t.signalCount()];
        raw[at] = 1;
        raw[CommanderSignal.ENEMY_INFANTRY.ordinal()] = 1;
        double[] s = new double[t.signalCount()];
        t.normalise(raw, s);
        assert s[CommanderSignal.ENEMY_INFANTRY.ordinal()] == 0.5 : "scale not replaced";
        assert t.score(CommanderOrder.PATROL, s, Doctrine.NEUTRAL) == 50 : "row not replaced whole";
        assert t.spec(CommanderOrder.SEARCH) != null;

        // A broken file costs what is broken, and an unreadable one still leaves a commander who patrols.
        CommanderOrderTable broken = CommanderOrderTable.parse(Map.of(id("bad"), JsonParser.parseString("""
                {"orders": {"patrol": {"base": 50, "nonsense": 5, "cooldown": "soon"}, "dance": {}}, "extra": {}}""")));
        assert broken.score(CommanderOrder.PATROL, one(broken), Doctrine.NEUTRAL) == 50
                && broken.spec(CommanderOrder.PATROL).cooldown() == 600;
        assert PackDataReload.findings().size() == 4 : PackDataReload.findings();
        CommanderOrderTable none = CommanderOrderTable.parse(Map.of(id("bad"), JsonParser.parseString("[]")));
        assert none.spec(CommanderOrder.PATROL) != null && none.spec(CommanderOrder.SUPPRESS) == null;
    }

    private static double[] one(CommanderOrderTable t) {
        double[] s = new double[t.signalCount()];
        t.normalise(new double[t.signalCount()], s);
        return s;
    }

    // --- situations ----------------------------------------------------------------------------------------------

    /** Raw readings. Anything not set is what an empty field with a healthy platoon of four reads. */
    private static final class Raw {
        final double[] v = new double[table.signalCount()];

        Raw set(CommanderSignal s, double raw) {
            this.v[s.ordinal()] = raw;
            return this;
        }
    }

    private static Raw calm() {
        double never = Double.POSITIVE_INFINITY;
        return new Raw().set(CommanderSignal.ENEMY_CLOSE, never).set(CommanderSignal.ENEMY_FAR, 0)
                .set(CommanderSignal.RECENTLY_ATTACKED, never).set(CommanderSignal.CONTACT_LOST, never)
                .set(CommanderSignal.PLAYER_NEAR, never).set(CommanderSignal.PLAYER_ATTACKED, never)
                .set(CommanderSignal.PLATOON_SIZE, 5).set(CommanderSignal.INFANTRY, 4).set(CommanderSignal.FREE_UNITS, 1);
    }

    private static Raw idle() {
        return calm().set(CommanderSignal.QUIET_TIME, 3000).set(CommanderSignal.NO_CONTACT_TIME, 3000)
                .set(CommanderSignal.IDLE_TIME, 1500);
    }

    private static Raw lost() {
        return calm().set(CommanderSignal.CONTACT_LOST, 150).set(CommanderSignal.QUIET_TIME, 150);
    }

    private static Raw fight() {
        return calm().set(CommanderSignal.IN_CONTACT, 1).set(CommanderSignal.ENEMY_CLOSE, 45)
                .set(CommanderSignal.ENEMY_FAR, 45);
    }

    private static Raw far() {
        return fight().set(CommanderSignal.ENEMY_CLOSE, 80).set(CommanderSignal.ENEMY_FAR, 80)
                .set(CommanderSignal.RADIO, 1);
    }

    private static double[] strengths(Raw raw) {
        double[] s = new double[table.signalCount()];
        table.normalise(raw.v, s);
        return s;
    }

    private static List<CommanderOrderTable.Scored> rank(Raw raw) {
        return table.rank(strengths(raw), Doctrine.NEUTRAL, CommanderLevel.FULL, o -> true);
    }

    private static void leads(CommanderOrder order, Raw raw) {
        List<CommanderOrderTable.Scored> r = rank(raw);
        assert !r.isEmpty() && r.get(0).order() == order : "wanted " + order + ", got " + r + ", its score "
                + table.score(order, strengths(raw), Doctrine.NEUTRAL);
        WON.add(order);
    }

    private static void reasons() {
        double[] seen = strengths(fight().set(CommanderSignal.IN_OPEN, 1).set(CommanderSignal.RECENTLY_ATTACKED, 0));
        String why = table.reason(CommanderOrder.TAKE_COVER, seen, Doctrine.NEUTRAL);
        assert why.equals("under_fire") : why;
        assert table.reason(CommanderOrder.PATROL, new double[table.signalCount()], Doctrine.NEUTRAL).equals("position");
    }

    private static boolean absent(CommanderOrder order, Raw raw) {
        return rank(raw).stream().noneMatch(s -> s.order() == order);
    }

    private static ResourceLocation id(String path) {
        return new ResourceLocation("test", path);
    }
}
