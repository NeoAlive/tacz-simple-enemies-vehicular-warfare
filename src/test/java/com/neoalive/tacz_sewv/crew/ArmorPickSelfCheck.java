package com.neoalive.tacz_sewv.crew;

import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.function.Predicate;

/**
 * Headless check of {@link ArmorPick} (run: {@code ./gradlew selfCheckArmor}, needs {@code -ea}).
 * The point of the feature: pieces for one slot are a random draw, not first-listed-wins; known
 * sets lock together when ≥2 pieces are present.
 */
public final class ArmorPickSelfCheck {

    private static final Map<String, String> SLOTS = Map.ofEntries(
            Map.entry("h1", "head"), Map.entry("h2", "head"),
            Map.entry("h3", "head"),
            Map.entry("c1", "chest"), Map.entry("c2", "chest"),
            Map.entry("l1", "legs"), Map.entry("l2", "legs"),
            Map.entry("b1", "feet"),
            Map.entry("set_h", "head"), Map.entry("set_c", "chest"),
            Map.entry("set_l", "legs"),
            Map.entry("other_h", "head"), Map.entry("vest_h", "head"), Map.entry("vest_c", "chest"),
            Map.entry("fam_h1", "head"), Map.entry("fam_h2", "head"), Map.entry("fam_l", "legs"),
            Map.entry("fam_u", "uniform"), Map.entry("stray_u", "uniform"));

    private static final List<List<String>> TEST_SETS = List.of(
            List.of("set_h", "set_c", "set_l"),
            List.of("vest_h", "vest_c"),
            List.of("c2", "l2"), // incomplete set: chest+legs, no helmet
            List.of("fam_h1", "fam_h2", "fam_l", "fam_u", "none:chest"),
            List.of("fam_l", "b1", "set_h") // shares legs and boots with the family
    );

    private static final Predicate<String> ANY = s -> true;
    private static final Predicate<String> GEAR = "uniform"::equals;

    public static void main(String[] args) {
        singleCandidatePerSlotIsAlwaysIssued();
        sameSlotIsARandomDrawNotFirstWins();
        everyCandidateIsReachableAndRoughlyEven();
        duplicateIdDoublesItsOdds();
        unwantedAndUnknownAreSkipped();
        emptyListIssuesNothing();
        matchingSetLocksTogether();
        incompleteSetFillsMissingSlotAtRandom();
        noSetFallsBackToIndependentDraw();
        familyDrawsWithinItself();
        curioSlotTakesOnlyTheLockedSet();
        everyKitCanBeIssued();
        System.out.println("ArmorPickSelfCheck OK");
    }

    private static Map<String, String> run(List<String> ids, Predicate<String> wanted, Random r) {
        return ArmorPick.choose(ids, SLOTS::get, wanted, GEAR, r::nextInt, List.of());
    }

    private static Map<String, String> runSets(List<String> ids, Random r) {
        return ArmorPick.choose(ids, SLOTS::get, ANY, GEAR, r::nextInt, TEST_SETS);
    }

    private static void singleCandidatePerSlotIsAlwaysIssued() {
        Map<String, String> out = run(List.of("h1", "c1", "l1", "b1"), ANY, new Random(1));
        check(out.size() == 4 && out.get("head").equals("h1") && out.get("feet").equals("b1"),
                "one piece per slot behaves exactly as before");
    }

    private static void sameSlotIsARandomDrawNotFirstWins() {
        boolean sawLater = false;
        Random r = new Random(7);
        for (int i = 0; i < 200 && !sawLater; i++) {
            String h = run(List.of("h1", "h2", "h3"), ANY, r).get("head");
            sawLater = !h.equals("h1");
        }
        check(sawLater, "a later helmet must be reachable: the list is no longer first-listed-wins");
    }

    private static void everyCandidateIsReachableAndRoughlyEven() {
        int[] seen = new int[3];
        Random r = new Random(11);
        int n = 3000;
        for (int i = 0; i < n; i++) {
            String h = run(List.of("h1", "h2", "h3"), ANY, r).get("head");
            seen[h.charAt(1) - '1']++;
        }
        for (int c : seen) {
            check(c > n / 3 * 0.85 && c < n / 3 * 1.15, "three helmets should be about 1/3 each, got " + c + "/" + n);
        }
    }

    private static void duplicateIdDoublesItsOdds() {
        int h1 = 0;
        Random r = new Random(3);
        int n = 3000;
        for (int i = 0; i < n; i++) {
            if (run(List.of("h1", "h1", "h2"), ANY, r).get("head").equals("h1")) h1++;
        }
        check(h1 > n * 2 / 3 * 0.9 && h1 < n * 2 / 3 * 1.1, "an id listed twice should win about 2/3 of draws, got " + h1);
    }

    private static void unwantedAndUnknownAreSkipped() {
        Map<String, String> helmetOnly = run(List.of("c1", "h1", "h2", "nope"), s -> s.equals("head"), new Random(5));
        check(helmetOnly.size() == 1 && helmetOnly.containsKey("head"), "a support unit takes the HEAD slot only");
        Map<String, String> filled = run(List.of("h1", "c1"), s -> !s.equals("head"), new Random(5));
        check(filled.size() == 1 && filled.containsKey("chest"), "an already-filled slot is left alone");
        check(run(List.of("nope", "alsonope"), ANY, new Random(5)).isEmpty(), "ids that are not armor items issue nothing");
    }

    private static void emptyListIssuesNothing() {
        check(run(List.of(), ANY, new Random(1)).isEmpty(), "an empty list issues nothing");
    }

    private static void matchingSetLocksTogether() {
        Random r = new Random(42);
        for (int i = 0; i < 50; i++) {
            Map<String, String> out = runSets(
                    List.of("set_h", "set_c", "set_l", "h1", "c1", "l1"), r);
            check(out.get("head").equals("set_h")
                            && out.get("chest").equals("set_c")
                            && out.get("legs").equals("set_l"),
                    "a full matching set must lock all three slots together");
        }
    }

    private static void incompleteSetFillsMissingSlotAtRandom() {
        // c2+l2 is a set with no helmet — chest/legs lock, helmet rolls between other_h and h1.
        boolean sawOther = false;
        boolean sawH1 = false;
        Random r = new Random(99);
        for (int i = 0; i < 200; i++) {
            Map<String, String> out = runSets(List.of("c2", "l2", "other_h", "h1"), r);
            check(out.get("chest").equals("c2") && out.get("legs").equals("l2"),
                    "incomplete set must still lock the pieces it has");
            String h = out.get("head");
            if ("other_h".equals(h)) sawOther = true;
            if ("h1".equals(h)) sawH1 = true;
        }
        check(sawOther && sawH1, "missing set slot must roll among the remaining helmets");
    }

    private static void noSetFallsBackToIndependentDraw() {
        // Only one piece of each test set present — no set eligible; chest should still reach c1.
        boolean sawC1 = false;
        Random r = new Random(13);
        for (int i = 0; i < 200 && !sawC1; i++) {
            Map<String, String> out = runSets(List.of("set_c", "c1", "h1"), r);
            sawC1 = "c1".equals(out.get("chest"));
        }
        check(sawC1, "with no eligible set, slots fall back to an independent draw");
    }

    private static void familyDrawsWithinItself() {
        java.util.Set<String> heads = new java.util.HashSet<>();
        Random r = new Random(21);
        for (int i = 0; i < 200; i++) {
            Map<String, String> out = runSets(List.of("fam_h1", "fam_h2", "fam_l", "fam_u", "stray_u", "h1", "c1", "b1"), r);
            heads.add(out.get("head"));
            check("fam_u".equals(out.get("uniform")), "the family's own uniform goes on");
            check(!out.containsKey("chest"), "none:chest keeps the vest off");
            check("b1".equals(out.get("feet")), "a set that only shares legs and boots must not beat a complete one");
        }
        check(heads.equals(java.util.Set.of("fam_h1", "fam_h2")), "every helmet of the family is reachable, no other");
    }

    private static void curioSlotTakesOnlyTheLockedSet() {
        Random r = new Random(5);
        check(!runSets(List.of("c2", "l2", "stray_u"), r).containsKey("uniform"), "a locked set keeps a stray uniform off");
        check("stray_u".equals(runSets(List.of("h1", "stray_u"), r).get("uniform")), "with no set a uniform is a free draw");
        // fam lists a uniform that is not in the loadout, it must still compete with a complete set
        boolean fam = false;
        for (int i = 0; i < 200; i++) fam |= "fam_l".equals(runSets(List.of("fam_h1", "fam_l", "h2", "c2", "l2"), r).get("legs"));
        check(fam, "a missing curio piece must not make a set partial");
        for (int i = 0; i < 50; i++) {
            check("l1".equals(runSets(List.of("vest_h", "vest_c", "l2", "l1"), r).get("legs")), "borrowed another set's trousers");
        }
    }

    /** Each pack kit, offered alone with its whole preset, comes out as exactly that kit. */
    private static void everyKitCanBeIssued() {
        java.util.function.Function<String, String> bySuffix = id -> id.endsWith("_helmet") ? "head"
                : id.endsWith("_chestplate") ? "chest" : id.endsWith("_leggings") ? "legs" : id.endsWith("_boots") ? "feet" : null;
        for (List<List<String>> kits : List.of(ArmorKits.MIKLOS_RU, ArmorKits.MIKLOS_US, ArmorKits.MIKLOS_PMC,
                ArmorKits.PAX_US, ArmorKits.TACTEQ_RU, ArmorKits.TACTEQ_US, ArmorKits.ZRIKON_PMC)) {
            List<String> all = kits.stream().flatMap(List::stream).distinct().toList();
            Random r = new Random(9);
            for (int i = 0; i < 300; i++) {
                java.util.Collection<String> worn =
                        ArmorPick.choose(all, bySuffix, ANY, GEAR, r::nextInt, ArmorSets.ALL).values();
                check(worn.size() == 4 && ArmorSets.ALL.stream().anyMatch(k -> k.containsAll(worn)), "mixed kit " + worn);
            }
        }
    }

    private static void check(boolean ok, String what) {
        if (!ok) throw new AssertionError(what);
    }
}
