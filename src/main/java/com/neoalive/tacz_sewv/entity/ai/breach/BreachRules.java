package com.neoalive.tacz_sewv.entity.ai.breach;

import java.util.List;

/** The pure half of stacking and breaching. Touches no game class, so {@code selfCheckBreach} runs headless. */
public final class BreachRules {

    public enum Side {
        AUTO("auto"), LEFT("left"), RIGHT("right"), SPLIT("split");

        public final String key;

        Side(String key) {
            this.key = key;
        }
    }

    public enum Phase { STACKING, STACKED, OPENING, FRAG, ENTERING, CLEARING, DONE }

    /** A place in the stack. Row 0 stands against the wall, row 1 behind it. */
    public record Slot(boolean left, int row, int index) {}

    /** A cell of the room: blocks to the right of the door line, blocks past the door, solid sides. */
    public record Cell(int lateral, int depth, int walls) {}

    public static final int STACK_TICKS = 400;
    public static final int OPEN_TICKS = 100;
    public static final int FRAG_TICKS = 120;
    public static final int ENTER_TICKS = 160;
    public static final int CLEAR_TICKS = 100;
    /** Ticks between two men going through the door. */
    public static final int ENTER_GAP = 8;
    /** From here on Auto uses both sides. */
    public static final int SPLIT_FROM = 4;
    /** Closest two men may hold in the room. */
    private static final double SPACING = 1.5;

    private BreachRules() {}

    /**
     * Slots for {@code men}, in the order they go in: nearest the door first, sides alternating. Shorter than
     * {@code men} when the door has no room for them all.
     */
    public static List<Slot> deal(int men, Side side, boolean leftNearer, int leftRoom, int rightRoom) {
        boolean leftFirst = side == Side.LEFT || side != Side.RIGHT && leftNearer;
        if (leftFirst && leftRoom == 0) leftFirst = false;
        if (!leftFirst && rightRoom == 0) leftFirst = true;
        boolean both = side == Side.SPLIT || side == Side.AUTO && men >= SPLIT_FROM;
        int first = leftFirst ? leftRoom : rightRoom;
        int second = leftFirst ? rightRoom : leftRoom;
        List<Slot> out = new java.util.ArrayList<>();
        for (int row = 0; row < 2 && out.size() < men; row++) {
            int a = 0;
            int b = 0;
            while (out.size() < men && (a < first || b < second)) {
                boolean useFirst = a < first && (!both || a <= b || b >= second);
                out.add(new Slot(useFirst == leftFirst, row, useFirst ? a++ : b++));
            }
        }
        out.sort(java.util.Comparator.comparingInt(Slot::row).thenComparingInt(Slot::index));
        return out;
    }

    /**
     * The cell of {@code room} each of {@code men} holds, as indices, -1 where the room has none left. Corners and
     * walls first, sides alternating, off the door line while there is a choice.
     */
    public static int[] spots(List<Cell> room, int men) {
        int[] out = new int[men];
        for (int i = 0; i < men; i++) {
            int best = -1;
            double bestScore = Double.NEGATIVE_INFINITY;
            for (int c = 0; c < room.size(); c++) {
                Cell cell = room.get(c);
                double score = cell.walls() * 2.0 - Math.abs(cell.depth() - 3) * 0.6;
                if (cell.lateral() == 0) score -= 8;
                else if (cell.lateral() > 0 == (i % 2 == 0)) score += 4;
                boolean taken = false;
                for (int o = 0; o < i && !taken; o++) {
                    if (out[o] < 0) continue;
                    Cell other = room.get(out[o]);
                    taken = Math.hypot(cell.lateral() - other.lateral(), cell.depth() - other.depth()) < SPACING;
                }
                if (!taken && score > bestScore) {
                    bestScore = score;
                    best = c;
                }
            }
            out[i] = best;
        }
        return out;
    }

    /**
     * Where the team stands after this tick.
     *
     * @param elapsed ticks in {@code phase}
     * @param ready   men who are where the phase wants them
     * @param open    the doorway is free
     * @param frag    a grenade goes in first
     * @param fragged that grenade has gone off
     */
    public static Phase next(Phase phase, long elapsed, int men, int ready, boolean go, boolean open, boolean frag,
                             boolean fragged) {
        if (men == 0) return Phase.DONE;
        return switch (phase) {
            case STACKING -> ready >= men ? Phase.STACKED
                    : elapsed < STACK_TICKS ? phase : ready > 0 ? Phase.STACKED : Phase.DONE;
            case STACKED -> !go ? phase : !open ? Phase.OPENING : frag ? Phase.FRAG : Phase.ENTERING;
            case OPENING -> open ? frag ? Phase.FRAG : Phase.ENTERING : elapsed < OPEN_TICKS ? phase : Phase.DONE;
            case FRAG -> fragged || elapsed >= FRAG_TICKS ? Phase.ENTERING : phase;
            case ENTERING -> ready >= men || elapsed >= ENTER_TICKS ? Phase.CLEARING : phase;
            case CLEARING -> elapsed >= CLEAR_TICKS ? Phase.DONE : phase;
            case DONE -> phase;
        };
    }
}
