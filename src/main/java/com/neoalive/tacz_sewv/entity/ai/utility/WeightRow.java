package com.neoalive.tacz_sewv.entity.ai.utility;

import java.util.Arrays;
import java.util.Map;
import java.util.function.Predicate;
import java.util.function.ToIntFunction;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.GsonHelper;
import net.minecraft.util.Mth;

import com.neoalive.tacz_sewv.util.PackDataReload;

/**
 * One row of a weight table: the sum every scorer in this mod uses, and its reader. Shared by the crew tables
 * ({@link UtilityWeights}) and the commander's. A row is {@code weight x signal}, plus {@code weight x doctrine
 * axis}, plus a {@code mod} block that lets an axis scale one signal's weight. Works on flat arrays indexed by
 * the caller's own signal ordinals and allocates nothing while scoring.
 */
public final class WeightRow {

    public static final String MOD_KEY = "mod";
    public static final double MOD_MIN = 0.25;
    public static final double MOD_MAX = 2.0;
    static final int AXES = Doctrine.Axis.VALUES.length;

    /** Bounds one absurd number, so scores stay comparable. */
    private static final double MAX_WEIGHT = 1000.0;

    private final double[] signals;
    private final double[] axes = new double[AXES];
    private final double[] mods;

    public WeightRow(int signalCount) {
        this.signals = new double[signalCount];
        this.mods = new double[signalCount * AXES];
    }

    public double score(double[] values, Doctrine doctrine) {
        return sum(this.signals, this.axes, this.mods, values, doctrine, -1);
    }

    /** What one signal adds to the score. */
    public double part(int signal, double value, Doctrine doctrine) {
        return this.signals[signal] * modFactor(this.mods, signal, doctrine) * value;
    }

    /** For a table built in code rather than read. */
    public WeightRow with(int signal, double weight) {
        this.signals[signal] = weight;
        return this;
    }

    public int read(String table, ResourceLocation source, String rowKey, JsonObject row,
                    ToIntFunction<String> signalIndex, Predicate<String> notWeight) {
        return read(table, source, rowKey, row, this.signals, this.axes, this.mods, signalIndex, notWeight);
    }

    /** @param skip a signal index to leave out, or -1 */
    static double sum(double[] weights, double[] axes, double[] mods, double[] values, Doctrine doctrine, int skip) {
        double total = 0.0;
        for (int s = 0; s < weights.length; s++) {
            if (s != skip && weights[s] != 0.0 && values[s] != 0.0) {
                total += weights[s] * modFactor(mods, s, doctrine) * values[s];
            }
        }
        for (int x = 0; x < axes.length; x++) {
            if (axes[x] != 0.0) total += axes[x] * doctrine.get(Doctrine.Axis.VALUES[x]);
        }
        return total;
    }

    /** The doctrine factor on one signal's weight; exactly 1 when the row has no mod for it. */
    static double modFactor(double[] mods, int signal, Doctrine doctrine) {
        int base = signal * AXES;
        double sum = 0.0;
        boolean any = false;
        for (int x = 0; x < AXES; x++) {
            double k = mods[base + x];
            if (k != 0.0) {
                sum += k * doctrine.get(Doctrine.Axis.VALUES[x]);
                any = true;
            }
        }
        return any ? Mth.clamp(1.0 + sum, MOD_MIN, MOD_MAX) : 1.0;
    }

    /**
     * Replaces the row's arrays with what {@code row} names. Bad entries warn and are skipped.
     *
     * @param signalIndex the index of a signal key, or -1
     * @param notWeight   keys of the row the caller reads itself
     * @return how many numbers were read
     */
    static int read(String table, ResourceLocation source, String rowKey, JsonObject row, double[] signals,
                    double[] axes, double[] mods, ToIntFunction<String> signalIndex, Predicate<String> notWeight) {
        // A file that names a row replaces that row wholesale, so a pack tuning "attack" gets
        // exactly the attack it wrote rather than its numbers layered over ours.
        Arrays.fill(signals, 0.0);
        Arrays.fill(axes, 0.0);
        Arrays.fill(mods, 0.0);

        int count = 0;
        for (Map.Entry<String, JsonElement> entry : row.entrySet()) {
            String key = entry.getKey();
            if (notWeight.test(key)) continue;
            if (MOD_KEY.equals(key)) {
                count += readMods(table, source, rowKey, entry.getValue(), mods, signalIndex);
                continue;
            }
            double weight;
            try {
                weight = Mth.clamp(GsonHelper.convertToDouble(entry.getValue(), key), -MAX_WEIGHT, MAX_WEIGHT);
            } catch (RuntimeException e) {
                PackDataReload.warn(table, source, rowKey + "." + key + ": not a number");
                continue;
            }
            int signal = signalIndex.applyAsInt(key);
            Doctrine.Axis axis = Doctrine.Axis.byKey(key);
            if (signal >= 0) {
                signals[signal] = weight;
            } else if (axis != null) {
                axes[axis.ordinal()] = weight;
            } else {
                PackDataReload.warn(table, source, rowKey + "." + key + ": unknown signal or doctrine axis");
                continue;
            }
            count++;
        }
        return count;
    }

    /** {@code {"<signal>": {"<axis>": k}}}. */
    private static int readMods(String table, ResourceLocation source, String rowKey, JsonElement element,
                                double[] mods, ToIntFunction<String> signalIndex) {
        if (!element.isJsonObject()) {
            PackDataReload.warn(table, source, rowKey + ".mod: expected an object");
            return 0;
        }
        int count = 0;
        for (Map.Entry<String, JsonElement> sig : element.getAsJsonObject().entrySet()) {
            int signal = signalIndex.applyAsInt(sig.getKey());
            if (signal < 0 || !sig.getValue().isJsonObject()) {
                PackDataReload.warn(table, source, rowKey + ".mod." + sig.getKey()
                        + ": not a signal with an axis object");
                continue;
            }
            for (Map.Entry<String, JsonElement> ax : sig.getValue().getAsJsonObject().entrySet()) {
                Doctrine.Axis axis = Doctrine.Axis.byKey(ax.getKey());
                double k = 0.0;
                try {
                    k = GsonHelper.convertToDouble(ax.getValue(), ax.getKey());
                } catch (RuntimeException e) {
                    axis = null;
                }
                if (axis == null) {
                    PackDataReload.warn(table, source, rowKey + ".mod." + sig.getKey() + "." + ax.getKey()
                            + ": not a doctrine axis with a number");
                    continue;
                }
                mods[signal * AXES + axis.ordinal()] = Mth.clamp(k, -2.0, 2.0);
                count++;
            }
        }
        return count;
    }
}
