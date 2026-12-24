package com.neoalive.tacz_sewv.entity.ai.breach;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;

import com.neoalive.tacz_sewv.entity.ai.breach.BreachRules.Cell;
import com.neoalive.tacz_sewv.entity.ai.breach.BreachRules.Phase;
import com.neoalive.tacz_sewv.entity.ai.breach.BreachRules.Side;
import com.neoalive.tacz_sewv.entity.ai.breach.BreachRules.Slot;

/** {@code ./gradlew selfCheckBreach}: slots, room spots and phases of a door breach. */
public final class BreachSelfCheck {

    public static void main(String[] args) {
        boolean on = false;
        assert on = true;
        if (!on) throw new IllegalStateException("run with -ea, or this checks nothing");
        slots();
        spots();
        phases();
        System.out.println("breach self-check: OK");
    }

    private static long left(List<Slot> s) {
        return s.stream().filter(Slot::left).count();
    }

    private static void slots() {
        assert left(BreachRules.deal(3, Side.AUTO, true, 6, 6)) == 3 : "a small team takes the near side";
        assert left(BreachRules.deal(3, Side.AUTO, false, 6, 6)) == 0;
        assert left(BreachRules.deal(4, Side.AUTO, false, 6, 6)) == 2 : "four split";
        assert left(BreachRules.deal(6, Side.LEFT, false, 6, 6)) == 6 : "left is left";
        assert left(BreachRules.deal(2, Side.SPLIT, true, 6, 6)) == 1;
        assert left(BreachRules.deal(3, Side.LEFT, true, 0, 6)) == 0 : "no wall on the left";
        assert left(BreachRules.deal(5, Side.LEFT, true, 2, 6)) == 2 : "the rest goes to the other side";
        List<Slot> tight = BreachRules.deal(9, Side.AUTO, true, 2, 1);
        assert tight.size() == 6 && tight.stream().filter(s -> s.row() == 1).count() == 3 : "second row, then no more";
        assert BreachRules.deal(3, Side.SPLIT, true, 0, 0).isEmpty();
        for (int men = 1; men <= 12; men++) {
            for (Side side : Side.values()) {
                List<Slot> s = BreachRules.deal(men, side, true, 6, 6);
                assert s.size() == men && new HashSet<>(s).size() == men : "one slot each";
                assert s.get(0).index() == 0 && s.get(0).row() == 0 : "the first man is at the door";
            }
        }
        List<Slot> split = BreachRules.deal(4, Side.SPLIT, true, 6, 6);
        assert split.get(0).left() != split.get(1).left() : "sides take turns going in";
    }

    private static void spots() {
        List<Cell> room = new ArrayList<>();
        for (int l = -3; l <= 3; l++) {
            for (int d = 1; d <= 6; d++) {
                room.add(new Cell(l, d, (Math.abs(l) == 3 ? 1 : 0) + (d == 1 || d == 6 ? 1 : 0)));
            }
        }
        int[] at = BreachRules.spots(room, 6);
        for (int i = 0; i < at.length; i++) {
            assert at[i] >= 0;
            assert room.get(at[i]).lateral() != 0 : "nobody stops on the door line";
            for (int o = 0; o < i; o++) {
                Cell a = room.get(at[i]);
                Cell b = room.get(at[o]);
                assert Math.hypot(a.lateral() - b.lateral(), a.depth() - b.depth()) >= 1.5 : "too close";
            }
        }
        assert room.get(at[0]).lateral() * room.get(at[1]).lateral() < 0 : "the first two clear both sides";
        assert room.get(at[0]).walls() == 2 : "the first man takes a corner";
        int[] closet = BreachRules.spots(List.of(new Cell(0, 1, 3)), 3);
        assert closet[0] == 0 && closet[1] == -1 && closet[2] == -1 : "a closet holds one";
        assert BreachRules.spots(List.of(), 2)[0] == -1;
    }

    private static Phase next(Phase p, long elapsed, int men, int ready, boolean go, boolean open) {
        return BreachRules.next(p, elapsed, men, ready, go, open, false, false);
    }

    private static void phases() {
        for (Phase p : Phase.values()) assert next(p, 0, 0, 0, true, true) == Phase.DONE : "an empty team ends";
        assert next(Phase.STACKING, 10, 3, 2, true, false) == Phase.STACKING;
        assert next(Phase.STACKING, 10, 3, 3, false, false) == Phase.STACKED;
        assert next(Phase.STACKING, 400, 3, 1, false, false) == Phase.STACKED : "stragglers do not hold it up";
        assert next(Phase.STACKING, 400, 3, 0, false, false) == Phase.DONE;
        assert next(Phase.STACKED, 99999, 3, 3, false, false) == Phase.STACKED : "waits for the order";
        assert next(Phase.STACKED, 0, 3, 3, true, false) == Phase.OPENING;
        assert next(Phase.STACKED, 0, 3, 3, true, true) == Phase.ENTERING : "somebody opened it already";
        assert next(Phase.OPENING, 5, 3, 0, true, true) == Phase.ENTERING;
        assert next(Phase.OPENING, 100, 3, 0, true, false) == Phase.DONE : "gives up";
        assert BreachRules.next(Phase.OPENING, 5, 3, 0, true, true, true, false) == Phase.FRAG;
        assert BreachRules.next(Phase.FRAG, 5, 3, 0, true, true, true, false) == Phase.FRAG;
        assert BreachRules.next(Phase.FRAG, 60, 3, 0, true, true, true, true) == Phase.ENTERING;
        assert BreachRules.next(Phase.FRAG, 120, 3, 0, true, true, true, false) == Phase.ENTERING : "a dud";
        assert next(Phase.ENTERING, 160, 3, 1, true, true) == Phase.CLEARING;
        assert next(Phase.CLEARING, 100, 3, 3, true, true) == Phase.DONE;
        // From a standing start every phase ends once the go is given.
        Phase p = Phase.STACKING;
        long elapsed = 0;
        for (int t = 0; t < 2000 && p != Phase.DONE; t++) {
            Phase n = BreachRules.next(p, elapsed++, 3, p == Phase.STACKING ? 1 : 0, true, p.ordinal() > 2, true, false);
            if (n != p) elapsed = 0;
            p = n;
        }
        assert p == Phase.DONE : "stuck in " + p;
    }
}
