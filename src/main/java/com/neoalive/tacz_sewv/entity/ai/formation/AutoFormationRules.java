package com.neoalive.tacz_sewv.entity.ai.formation;

import java.util.ArrayList;
import java.util.List;

import net.minecraft.world.phys.Vec3;

import com.neoalive.tacz_sewv.entity.ai.support.FormationShape;

/**
 * The decisions behind auto formation, free of the world: which layout an enemy kind calls for, the random
 * Width x Breadth an order rolls, and how far that layout shrinks to fit the ground. Pinned by
 * {@code ./gradlew selfCheckAutoFormation}.
 */
public final class AutoFormationRules {

    public enum Enemy {
        INFANTRY,
        ARMOUR,
        AIR
    }

    /** {@code rowSize} is the width W of a LINE; breadth is {@code ceil(n / W)}. */
    public record Layout(FormationShape shape, int rowSize, float width, float length) {}

    /** Ground test for one slot centre. */
    public interface Column {
        boolean ok(double x, double z);
    }

    /** The layout chosen and every slot probed for it, kept for the wire debug view. */
    public record Fit(Layout layout, Vec3[] slots, boolean[] pass) {}

    /** At least this share of slots must stand on usable ground. */
    public static final double MIN_PASS = 0.8;

    private AutoFormationRules() {}

    /** Armour: wide and shallow so every gun bears. Infantry: a wedge. Air: spread thin. */
    public static Layout forEnemy(Enemy enemy, int followers) {
        int n = Math.max(1, followers);
        return switch (enemy) {
            case ARMOUR -> new Layout(FormationShape.LINE, n, 1.5f, 1.0f);
            case AIR -> new Layout(FormationShape.LINE, Math.max(1, (n + 1) / 2), 2.0f, 2.0f);
            case INFANTRY -> new Layout(FormationShape.WEDGE, 4, 1.0f, 1.0f);
        };
    }

    /** A random W in [1, n] from {@code seed}; W = 1 is a column. */
    public static Layout randomGrid(long seed, int followers) {
        int n = Math.max(1, followers);
        int w = 1 + (int) Math.floorMod(mix(seed), (long) n);
        return w == 1 ? new Layout(FormationShape.COLUMN, 1, 1.0f, 1.0f)
                : new Layout(FormationShape.LINE, w, 1.0f, 1.0f);
    }

    /** Whether a roll from {@code seed} lands under {@code chance}. */
    public static boolean roll(long seed, double chance) {
        return (mix(seed ^ 0x9E3779B97F4A7C15L) >>> 11) * 0x1.0p-53 < chance;
    }

    /**
     * {@code want} if enough of its slots pass, else the same with W stepped down one at a time and the
     * stretch dropped back to 1, ending at a column, which is returned even when it fails too.
     */
    public static Fit fit(Layout want, FormationFrame frame, double spacing, int followers, Column col) {
        int n = Math.max(1, followers);
        List<Layout> tries = new ArrayList<>();
        tries.add(want);
        int start = want.shape() == FormationShape.LINE ? want.rowSize() - 1 : n;
        for (int w = Math.min(start, n); w >= 2; w--) tries.add(new Layout(FormationShape.LINE, w, 1.0f, 1.0f));
        tries.add(new Layout(FormationShape.COLUMN, 1, 1.0f, 1.0f));
        Fit last = null;
        for (Layout l : tries) {
            last = probe(l, frame, spacing, n, col);
            if (passed(last.pass())) return last;
        }
        return last;
    }

    public static Fit probe(Layout l, FormationFrame frame, double spacing, int n, Column col) {
        FormationSpec spec = new FormationSpec(l.shape(), spacing, l.width(), l.length(), l.rowSize(),
                FormationSpec.Placement.TRAIL);
        Vec3[] slots = FormationGeometry.slots(frame, spec, n);
        boolean[] pass = new boolean[n];
        for (int i = 0; i < n; i++) pass[i] = col.ok(slots[i].x, slots[i].z);
        return new Fit(l, slots, pass);
    }

    static boolean passed(boolean[] pass) {
        int ok = 0;
        for (boolean p : pass) if (p) ok++;
        return ok >= Math.ceil(pass.length * MIN_PASS);
    }

    private static long mix(long z) {
        z = (z ^ (z >>> 33)) * 0xff51afd7ed558ccdL;
        z = (z ^ (z >>> 33)) * 0xc4ceb9fe1a85ec53L;
        return z ^ (z >>> 33);
    }
}
