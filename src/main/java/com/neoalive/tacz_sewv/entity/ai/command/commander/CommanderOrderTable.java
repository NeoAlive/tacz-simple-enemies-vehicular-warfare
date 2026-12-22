package com.neoalive.tacz_sewv.entity.ai.command.commander;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.function.Predicate;

import javax.annotation.Nullable;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.mojang.logging.LogUtils;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.packs.resources.ResourceManager;
import net.minecraft.util.Mth;
import net.minecraft.util.profiling.ProfilerFiller;
import org.slf4j.Logger;

import com.neoalive.tacz_sewv.entity.ai.targeting.StackEntry;
import com.neoalive.tacz_sewv.entity.ai.utility.Doctrine;
import com.neoalive.tacz_sewv.entity.ai.utility.WeightRow;
import com.neoalive.tacz_sewv.util.PackDataReload;

/**
 * Which order a commander is likely to give in which situation: {@code data/<ns>/sewv/commander/*.json}, swapped whole
 * on {@code /reload}. Three sections:
 * <ul>
 * <li>{@code signals}: the scale of a {@link CommanderSignal};</li>
 * <li>{@code watch}: a signal made from any mob or vehicle, in the target stack's row syntax ({@link StackEntry});</li>
 * <li>{@code orders}: per {@link CommanderOrder} its weights and its own numbers.</li>
 * </ul>
 * A file replaces the entries it names. An order no file names is never given. Pure apart from the loader, and
 * checked by {@code ./gradlew selfCheckCommander}.
 */
public final class CommanderOrderTable {

    private static final Logger LOGGER = LogUtils.getLogger();
    private static final String TABLE = "sewv/commander";
    private static final Set<String> SPEC_KEYS =
            Set.of("level", "minScore", "cooldown", "seconds", "minUnits", "radius", "footRadius");
    private static final double MAX_WATCH_RADIUS = 256.0;

    private static volatile CommanderOrderTable active = fallback();

    /** The value where a signal starts to count, and where it is full. May run downwards. */
    public record Scale(double from, double full) {

        public double of(double raw) {
            if (Double.isNaN(raw)) return 0.0;
            if (this.from == this.full) return raw >= this.full ? 1.0 : 0.0;
            // An infinite age divided by a finite span is still the right end of the ramp.
            return Mth.clamp((raw - this.from) / (this.full - this.from), 0.0, 1.0);
        }
    }

    /** A count of anything that matches within {@code radius}, as one more signal. */
    public record Watch(String name, List<StackEntry> match, double radius, Scale scale) {}

    /** An order's own numbers. {@code cooldown} is ticks per commander, {@code radius} blocks, {@code footRadius} the same for men on foot. 0 leaves it to the order. */
    public record Spec(CommanderLevel level, double minScore, int cooldown, int seconds, int minUnits, double radius,
                       double footRadius) {}

    private record Row(Spec spec, WeightRow weights) {}

    public record Scored(CommanderOrder order, double score) {}

    private final Scale[] scales;
    private final List<Watch> watches;
    private final Map<CommanderOrder, Row> rows;

    private CommanderOrderTable(Scale[] scales, List<Watch> watches, Map<CommanderOrder, Row> rows) {
        this.scales = scales;
        this.watches = List.copyOf(watches);
        this.rows = rows;
    }

    public static CommanderOrderTable active() {
        return active;
    }

    /** Length of the signal arrays: every {@link CommanderSignal} by ordinal, then the watches in order. */
    public int signalCount() {
        return this.scales.length;
    }

    public List<Watch> watches() {
        return this.watches;
    }

    /** Raw readings to strengths of 0 to 1. */
    public void normalise(double[] raw, double[] out) {
        for (int i = 0; i < this.scales.length; i++) out[i] = this.scales[i].of(raw[i]);
        out[CommanderSignal.BASE.ordinal()] = 1.0;
    }

    /** Null when no file names this order. */
    @Nullable
    public Spec spec(CommanderOrder order) {
        Row row = this.rows.get(order);
        return row == null ? null : row.spec();
    }

    public double score(CommanderOrder order, double[] signals, Doctrine doctrine) {
        Row row = this.rows.get(order);
        return row == null ? 0.0 : row.weights().score(signals, doctrine);
    }

    /** The reason key of the signal that counted most for this order. What he merely has at hand is no reason. */
    public String reason(CommanderOrder order, double[] signals, Doctrine doctrine) {
        Row row = this.rows.get(order);
        String why = "position";
        double most = 0.0;
        for (int i = 1; row != null && i < signals.length; i++) {
            double part = row.weights().part(i, signals[i], doctrine);
            if (part <= most) continue;
            String reason = i < CommanderSignal.VALUES.length ? CommanderSignal.VALUES[i].reason() : "creatures";
            if (reason.equals("position")) continue;
            most = part;
            why = reason;
        }
        return why;
    }

    /** The orders worth considering, best first. Costly checks then run in this order and only as far as needed. */
    public List<Scored> rank(double[] signals, Doctrine doctrine, CommanderLevel level,
                             Predicate<CommanderOrder> ready) {
        List<Scored> out = new ArrayList<>();
        this.rows.forEach((order, row) -> {
            if (!level.allows(row.spec().level()) || !ready.test(order)) return;
            double score = row.weights().score(signals, doctrine);
            if (score >= row.spec().minScore()) out.add(new Scored(order, score));
        });
        out.sort(Comparator.comparingDouble(Scored::score).reversed().thenComparing(Scored::order));
        return out;
    }

    /**
     * A chance pick where a higher score means a higher chance. {@code temperature} is the lead, in points, that
     * makes an order about 2.7 times as likely as the next: lower is sharper.
     *
     * @param ranked best first, not empty
     * @param roll   0 to 1
     */
    public static CommanderOrder pick(List<Scored> ranked, double temperature, double roll) {
        double best = ranked.get(0).score();
        double total = 0.0;
        for (Scored s : ranked) total += Math.exp((s.score() - best) / temperature);
        double left = roll * total;
        for (Scored s : ranked) {
            left -= Math.exp((s.score() - best) / temperature);
            if (left < 0.0) return s.order();
        }
        return ranked.get(0).order();
    }

    /** A veteran takes the best order more reliably. */
    public static double temperature(int veterancy) {
        return 12.0 / (1.0 + Mth.clamp(veterancy, 0, 3));
    }

    // --- reading -------------------------------------------------------------------------------------------------

    /** Patrols after a long quiet and nothing else. Used when no file can be read. */
    public static CommanderOrderTable fallback() {
        Scale[] scales = defaultScales(0);
        WeightRow patrol = new WeightRow(scales.length)
                .with(CommanderSignal.QUIET_TIME.ordinal(), 30.0)
                .with(CommanderSignal.IDLE_TIME.ordinal(), 30.0)
                .with(CommanderSignal.IN_CONTACT.ordinal(), -100.0);
        Map<CommanderOrder, Row> rows = new EnumMap<>(CommanderOrder.class);
        rows.put(CommanderOrder.PATROL, new Row(new Spec(CommanderLevel.ROUTINE, 40.0, 600, 50, 1, 48.0, 32.0), patrol));
        return new CommanderOrderTable(scales, List.of(), rows);
    }

    private static Scale[] defaultScales(int extra) {
        Scale[] out = new Scale[CommanderSignal.VALUES.length + extra];
        for (CommanderSignal s : CommanderSignal.VALUES) out[s.ordinal()] = new Scale(s.from, s.full);
        return out;
    }

    private record Entry(ResourceLocation source, JsonObject body) {}

    public static CommanderOrderTable parse(Map<ResourceLocation, JsonElement> files) {
        // Every section is gathered first: an order may weigh a watch that another file defines.
        Map<String, Entry> signals = new TreeMap<>();
        Map<String, Entry> watchRows = new TreeMap<>();
        Map<String, Entry> orders = new LinkedHashMap<>();
        Map<String, ResourceLocation> owners = new TreeMap<>();
        for (Map.Entry<ResourceLocation, JsonElement> file : PackDataReload.ordered(files)) {
            ResourceLocation source = file.getKey();
            if (!file.getValue().isJsonObject()) {
                PackDataReload.warn(TABLE, source, "Expected an object");
                continue;
            }
            JsonObject root = file.getValue().getAsJsonObject();
            if (!PackDataReload.validMode(TABLE, source, root)) continue;
            boolean additive = PackDataReload.additive(root);
            for (Map.Entry<String, JsonElement> section : root.entrySet()) {
                String name = section.getKey();
                if ("merge".equals(name)) continue;
                Map<String, Entry> into = switch (name) {
                    case "signals" -> signals;
                    case "watch" -> watchRows;
                    case "orders" -> orders;
                    default -> null;
                };
                if (into == null || !section.getValue().isJsonObject()) {
                    PackDataReload.warn(TABLE, source, "Unknown section " + name);
                    continue;
                }
                for (Map.Entry<String, JsonElement> e : section.getValue().getAsJsonObject().entrySet()) {
                    String key = name + "." + e.getKey();
                    if (!e.getValue().isJsonObject()) {
                        PackDataReload.warn(TABLE, source, key + ": expected an object");
                        continue;
                    }
                    if (!PackDataReload.mayApply(TABLE, key, source, additive, owners)) continue;
                    into.put(e.getKey(), new Entry(source, e.getValue().getAsJsonObject()));
                    owners.put(key, source);
                }
            }
        }

        List<Watch> watches = new ArrayList<>();
        watchRows.forEach((name, e) -> {
            Watch w = readWatch(name, e);
            if (w != null) watches.add(w);
        });
        Scale[] scales = defaultScales(watches.size());
        Map<String, Integer> index = new TreeMap<>();
        for (CommanderSignal s : CommanderSignal.VALUES) index.put(s.key, s.ordinal());
        for (int i = 0; i < watches.size(); i++) {
            int at = CommanderSignal.VALUES.length + i;
            index.put(watches.get(i).name(), at);
            scales[at] = watches.get(i).scale();
        }
        signals.forEach((name, e) -> {
            CommanderSignal s = CommanderSignal.byKey(name);
            if (s == null || s == CommanderSignal.BASE) {
                PackDataReload.warn(TABLE, e.source(), "signals." + name + ": unknown signal");
                return;
            }
            scales[s.ordinal()] = readScale("signals." + name, e, new Scale(s.from, s.full));
        });

        Map<CommanderOrder, Row> rows = new EnumMap<>(CommanderOrder.class);
        orders.forEach((name, e) -> {
            CommanderOrder order = CommanderOrder.byKey(name);
            if (order == null) {
                PackDataReload.warn(TABLE, e.source(), "orders." + name + ": unknown order");
                return;
            }
            WeightRow weights = new WeightRow(scales.length);
            weights.read(TABLE, e.source(), "orders." + name, e.body(), k -> index.getOrDefault(k, -1),
                    SPEC_KEYS::contains);
            rows.put(order, new Row(readSpec(order, e), weights));
        });
        if (rows.isEmpty()) {
            LOGGER.error("[sewv] No usable commander orders found: commanders will only patrol.");
            return fallback();
        }
        LOGGER.info("[sewv] Loaded {} commander orders and {} watches from {} file(s)", rows.size(), watches.size(),
                files.size());
        return new CommanderOrderTable(scales, watches, rows);
    }

    @Nullable
    private static Watch readWatch(String name, Entry e) {
        String at = "watch." + name;
        if (CommanderSignal.byKey(name) != null || Doctrine.Axis.byKey(name) != null || SPEC_KEYS.contains(name)
                || WeightRow.MOD_KEY.equals(name)) {
            PackDataReload.warn(TABLE, e.source(), at + ": name already means something else");
            return null;
        }
        List<StackEntry> match = new ArrayList<>();
        JsonElement raw = e.body().get("match");
        JsonArray list = raw != null && raw.isJsonArray() ? raw.getAsJsonArray() : new JsonArray();
        if (raw != null && raw.isJsonPrimitive()) list.add(raw);
        for (JsonElement m : list) {
            StackEntry row = m.isJsonPrimitive() ? StackEntry.parse(m.getAsString()) : null;
            if (row == null) {
                PackDataReload.warn(TABLE, e.source(), at + ".match: cannot read " + m);
            } else {
                match.add(row);
            }
        }
        if (match.isEmpty()) {
            PackDataReload.warn(TABLE, e.source(), at + ": matches nothing");
            return null;
        }
        return new Watch(name, match, Mth.clamp(number(e, at, "radius", 64.0), 1.0, MAX_WATCH_RADIUS),
                readScale(at, e, new Scale(0.0, 1.0)));
    }

    private static Scale readScale(String at, Entry e, Scale fallback) {
        return new Scale(number(e, at, "from", fallback.from()), number(e, at, "full", fallback.full()));
    }

    private static Spec readSpec(CommanderOrder order, Entry e) {
        String at = "orders." + order.key;
        CommanderLevel level = order.level;
        JsonElement raw = e.body().get("level");
        if (raw != null) {
            CommanderLevel named = raw.isJsonPrimitive() ? CommanderLevel.byKey(raw.getAsString()) : null;
            if (named == null || named == CommanderLevel.OFF) {
                PackDataReload.warn(TABLE, e.source(), at + ".level: expected routine, combat or full");
            } else {
                level = named;
            }
        }
        return new Spec(level,
                number(e, at, "minScore", 40.0),
                (int) Mth.clamp(number(e, at, "cooldown", 600.0), 20.0, 72000.0),
                (int) Mth.clamp(number(e, at, "seconds", 0.0), 0.0, 600.0),
                (int) Mth.clamp(number(e, at, "minUnits", 1.0), 1.0, 32.0),
                Mth.clamp(number(e, at, "radius", 0.0), 0.0, 256.0),
                Mth.clamp(number(e, at, "footRadius", 0.0), 0.0, 256.0));
    }

    private static double number(Entry e, String at, String key, double fallback) {
        JsonElement v = e.body().get(key);
        if (v == null) return fallback;
        if (v.isJsonPrimitive() && v.getAsJsonPrimitive().isNumber()) {
            double d = v.getAsDouble();
            if (Double.isFinite(d)) return d;
        }
        PackDataReload.warn(TABLE, e.source(), at + "." + key + ": not a number");
        return fallback;
    }

    public static final class Loader extends PackDataReload {

        private static final Gson GSON = new GsonBuilder().setLenient().create();

        public Loader() {
            super(GSON, TABLE);
        }

        @Override
        protected void apply(Map<ResourceLocation, JsonElement> files, ResourceManager manager,
                             ProfilerFiller profiler) {
            active = parse(files);
        }
    }
}
