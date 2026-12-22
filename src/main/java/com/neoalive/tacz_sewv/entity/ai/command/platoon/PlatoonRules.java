package com.neoalive.tacz_sewv.entity.ai.command.platoon;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;

/** Pure platoon rules, no Minecraft types. Checked by {@code ./gradlew selfCheckPlatoon}. */
public final class PlatoonRules {

    /** What a platoon is made of. Men on foot, ground vehicles and helicopters are all LAND. */
    public enum Domain { LAND, SURFACE, AIR }

    /** An auto platoon drops a member this far past its leash. */
    static final double DROP_FACTOR = 1.5;
    /** And never closer than this: a commander's own patrol sends his men 48 blocks out. */
    static final double DROP_FLOOR = 64.0;
    /** A helicopter covers the ground leash in a second or two. */
    static final double HELI_LEASH_FACTOR = 4.0;

    /** A commander filling an auto platoon. {@code id} is the commander's entity id. */
    public record Leader(int id, UUID owner, Domain domain, double x, double z) {}

    /** One slot: a man on foot, or a hull with its whole crew. {@code previous} is its last commander's id, or -1. */
    public record Element(int id, UUID owner, Domain domain, double x, double z, boolean heli, int previous) {}

    private record Pair(int leader, int element, boolean kept, double distSq) {}

    private PlatoonRules() {}

    public static double leash(double radius, boolean heli) {
        return heli ? radius * HELI_LEASH_FACTOR : radius;
    }

    /** Hysteresis: a straggler starts back past the leash and stops halfway in. */
    public static boolean rally(boolean rallying, double dist, double leash) {
        return dist > (rallying ? leash * 0.5 : leash);
    }

    /**
     * Deals elements to auto platoons: current members first, then the nearest pairs. Returns the leader
     * index per element, or -1. The leader takes a slot himself.
     */
    public static int[] deal(List<Leader> leaders, List<Element> elements, double radius, int maxSlots) {
        List<Pair> pairs = new ArrayList<>();
        for (int e = 0; e < elements.size(); e++) {
            Element el = elements.get(e);
            for (int l = 0; l < leaders.size(); l++) {
                Leader ld = leaders.get(l);
                if (el.domain() != ld.domain() || !el.owner().equals(ld.owner())) continue;
                boolean kept = el.previous() == ld.id();
                double reach = kept ? Math.max(leash(radius, el.heli()) * DROP_FACTOR, DROP_FLOOR) : radius;
                double dx = el.x() - ld.x();
                double dz = el.z() - ld.z();
                double d = dx * dx + dz * dz;
                if (d <= reach * reach) pairs.add(new Pair(l, e, kept, d));
            }
        }
        pairs.sort(Comparator.comparing((Pair p) -> !p.kept()).thenComparingDouble(Pair::distSq)
                .thenComparingInt(p -> leaders.get(p.leader()).id())
                .thenComparingInt(p -> elements.get(p.element()).id()));

        int[] out = new int[elements.size()];
        Arrays.fill(out, -1);
        int[] slots = new int[leaders.size()];
        Arrays.fill(slots, 1);
        for (Pair p : pairs) {
            if (out[p.element()] >= 0 || slots[p.leader()] >= maxSlots) continue;
            out[p.element()] = p.leader();
            slots[p.leader()]++;
        }
        return out;
    }
}
