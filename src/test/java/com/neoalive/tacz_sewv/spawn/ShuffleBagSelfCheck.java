package com.neoalive.tacz_sewv.spawn;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Random;
import java.util.Set;
import java.util.function.IntUnaryOperator;

/** {@code ./gradlew selfCheckSpawnBag}. */
public final class ShuffleBagSelfCheck {

    private ShuffleBagSelfCheck() {}

    public static void main(String[] args) {
        cyclesArePermutationsWithNoRepeat();
        singleEntry();
        emptyPool();
        poolChangeMidCycle();
        putBack();
        alwaysFailing();
        firstSlotUniform();
        System.out.println("ShuffleBag self-check OK");
    }

    private static List<String> pool(int n) {
        List<String> out = new ArrayList<>();
        for (int i = 0; i < n; i++) out.add("v" + i);
        return out;
    }

    private static IntUnaryOperator rng(long seed) {
        Random r = new Random(seed);
        return r::nextInt;
    }

    private static void cyclesArePermutationsWithNoRepeat() {
        for (int n = 2; n <= 12; n++) {
            List<String> pool = pool(n);
            ShuffleBag<String> bag = new ShuffleBag<>();
            IntUnaryOperator rng = rng(n);
            String prev = null;
            for (int cycle = 0; cycle < 500; cycle++) {
                Set<String> seen = new HashSet<>();
                for (int i = 0; i < n; i++) {
                    String v = bag.next(pool, rng);
                    assert !v.equals(prev) : "repeat " + v + " at n=" + n;
                    assert seen.add(v) : "dealt twice in a cycle " + v;
                    prev = v;
                }
                assert seen.equals(new HashSet<>(pool)) : "cycle is not a permutation";
            }
        }
    }

    private static void singleEntry() {
        ShuffleBag<String> bag = new ShuffleBag<>();
        IntUnaryOperator rng = rng(1);
        for (int i = 0; i < 10; i++) assert "v0".equals(bag.next(pool(1), rng));
    }

    private static void emptyPool() {
        assert new ShuffleBag<String>().next(List.of(), rng(1)) == null;
    }

    private static void poolChangeMidCycle() {
        IntUnaryOperator rng = rng(7);
        for (int trial = 0; trial < 500; trial++) {
            ShuffleBag<String> bag = new ShuffleBag<>();
            List<String> pool = new ArrayList<>(pool(4));
            String a = bag.next(pool, rng);
            String b = bag.next(pool, rng);
            // Drop one not yet dealt, add a new one: the cycle continues over the new set.
            String gone = bag.remaining().get(0);
            pool.remove(gone);
            pool.add("new");
            Set<String> rest = new HashSet<>();
            String prev = b;
            for (int i = 0; i < 2; i++) {
                String v = bag.next(pool, rng);
                assert !v.equals(prev) && !v.equals(gone) && !v.equals(a) && !v.equals(b) : "bad deal after edit";
                rest.add(v);
                prev = v;
            }
            Set<String> expect = new HashSet<>(pool);
            expect.remove(a);
            expect.remove(b);
            assert rest.equals(expect) : "edit did not finish the cycle over the new set";
            assert !bag.next(pool, rng).equals(prev) : "repeat after edit";
        }
    }

    private static void alwaysFailing() {
        IntUnaryOperator rng = rng(5);
        ShuffleBag<String> bag = new ShuffleBag<>();
        List<String> pool = pool(7);
        int good = 0;
        for (int i = 0; i < 90; i++) {
            String v = bag.next(pool, rng);
            if (v.equals("v0") || v.equals("v1")) bag.putBack(v);
            else good++;
        }
        assert good >= 45 : "failing entries stalled the cycle";
    }

    private static void putBack() {
        IntUnaryOperator rng = rng(3);
        for (int trial = 0; trial < 500; trial++) {
            ShuffleBag<String> bag = new ShuffleBag<>();
            List<String> pool = pool(5);
            String before = bag.next(pool, rng);
            String failed = bag.next(pool, rng);
            bag.putBack(failed);
            Set<String> cycle = new HashSet<>(List.of(before));
            String prev = before;
            for (int i = 0; i < 4; i++) {
                String v = bag.next(pool, rng);
                assert !v.equals(prev) : "repeat after put back";
                assert cycle.add(v) : "dealt twice after put back";
                prev = v;
            }
            assert cycle.contains(failed) : "put back entry lost";
        }
    }

    private static void firstSlotUniform() {
        int n = 6;
        int cycles = 60_000;
        List<String> pool = pool(n);
        ShuffleBag<String> bag = new ShuffleBag<>();
        IntUnaryOperator rng = rng(11);
        int[][] counts = new int[n][n];
        String prev = null;
        for (int c = 0; c < cycles; c++) {
            for (int i = 0; i < n; i++) {
                String v = bag.next(pool, rng);
                if (i == 0 && prev != null) counts[idx(prev)][idx(v)]++;
                prev = v;
            }
        }
        for (int last = 0; last < n; last++) {
            int total = 0;
            for (int v = 0; v < n; v++) total += counts[last][v];
            double expect = total / (double) (n - 1);
            for (int v = 0; v < n; v++) {
                if (v == last) {
                    assert counts[last][v] == 0;
                    continue;
                }
                assert Math.abs(counts[last][v] - expect) < expect * 0.1 : "first slot skewed";
            }
        }
    }

    private static int idx(String v) {
        return Integer.parseInt(v.substring(1));
    }
}
