package com.neoalive.tacz_sewv.entity.ai.navigation;

import java.util.ArrayList;
import java.util.List;

/**
 * Grid A* walks a diagonal as one-block steps; a hull steering node by node turns at every step. This pulls
 * the route taut: from each kept node it reaches forward to the furthest node the hull can drive to in a
 * straight line, and drops the nodes in between. Pure: node positions and a clearance test in, the indices to
 * keep out. Nodes it could not test (a cap ran out) are kept as they are, so the answer is never worse than
 * the input.
 */
public final class PathStraightener {

    /** Whether the hull can drive straight from node {@code from} to node {@code to}. */
    @FunctionalInterface
    public interface Clear {
        boolean test(int from, int to);
    }

    private PathStraightener() {}

    /**
     * @param maxLen   longest straight run, blocks: a long sweep costs, and far terrain is the least known
     * @param maxTests clearance tests allowed for the whole route
     * @param tests    out: tests spent, in {@code tests[0]}
     */
    public static int[] straighten(double[] x, double[] z, double maxLen, int maxTests, Clear clear, int[] tests) {
        int n = x.length;
        List<Integer> kept = new ArrayList<>();
        if (n == 0) return new int[0];
        kept.add(0);
        int i = 0;
        int spent = 0;
        while (i < n - 1) {
            int best = i + 1;
            for (int j = i + 2; j < n; j++) {
                if (Math.hypot(x[j] - x[i], z[j] - z[i]) > maxLen) break;
                if (spent >= maxTests) break;
                spent++;
                if (!clear.test(i, j)) break;
                best = j;
            }
            kept.add(best);
            i = best;
            if (spent >= maxTests) {
                for (int k = i + 1; k < n; k++) kept.add(k);
                break;
            }
        }
        if (tests != null && tests.length > 0) tests[0] = spent;
        int[] out = new int[kept.size()];
        for (int k = 0; k < out.length; k++) out[k] = kept.get(k);
        return out;
    }
}
