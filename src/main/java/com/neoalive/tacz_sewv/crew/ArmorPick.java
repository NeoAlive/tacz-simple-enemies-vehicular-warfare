package com.neoalive.tacz_sewv.crew;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.function.IntUnaryOperator;
import java.util.function.Predicate;

/**
 * Which piece of a faction's armor list a unit is issued, slot by slot. A slot is the vanilla name
 * ({@code head}, {@code chest}, {@code legs}, {@code feet}) or a Curios slot id.
 *
 * <p>Pieces that declare the SAME slot are alternatives, not a queue: the unit gets one of them,
 * chosen at random, so a list with three helmets is a 1-in-3 draw for each. Listing an id twice
 * doubles its odds.
 *
 * <p>When the loadout holds a known {@linkplain ArmorSets set}, one such set is rolled first and
 * its pieces are locked into their slots. A set may list several pieces per slot (its helmets, its
 * vests), one of which is drawn. Any slot the set does not cover still draws from that slot's pool,
 * so a chest and legs kit with no helmet keeps the kit and rolls a helmet. Two
 * exceptions: Curios slots only ever take what belongs to the locked set, and legs never take
 * another set's trousers, since the unit skin already draws a pair.
 *
 * <p>Pure, no world state, so {@code selfCheckArmor} runs it headless.
 */
public final class ArmorPick {

    /** In a set, {@code EMPTY + slot} keeps that slot bare: the uniform already models it. */
    public static final String EMPTY = "none:";

    private ArmorPick() {}

    /**
     * @param ids     the configured list, in order
     * @param slotOf  the slot an id's item goes in, or null when it is not a usable armor item
     * @param wanted  false for a slot that must stay untouched (already filled, or a support unit
     *                that only takes the helmet)
     * @param setOnly true for a slot that is never filled from outside the locked set
     * @param nextInt {@code nextInt(n)} in {@code [0, n)}, the unit's own random source
     * @return one chosen id per wanted slot
     */
    public static Map<String, String> choose(List<? extends String> ids, Function<String, String> slotOf,
                                             Predicate<String> wanted, Predicate<String> setOnly,
                                             IntUnaryOperator nextInt, Collection<? extends List<String>> sets) {
        Map<String, List<String>> bySlot = new LinkedHashMap<>();
        Set<String> present = new HashSet<>();
        for (String id : ids) {
            String slot = slotOf.apply(id);
            if (slot == null || !wanted.test(slot)) continue;
            bySlot.computeIfAbsent(slot, s -> new ArrayList<>()).add(id);
            present.add(id);
        }

        Map<String, List<String>> locked = lockSet(present, slotOf, wanted, setOnly, nextInt, sets);

        Map<String, String> out = new LinkedHashMap<>();
        bySlot.forEach((slot, pool) -> {
            List<String> candidates = locked.get(slot);
            if (candidates == null) {
                if (!locked.isEmpty() && setOnly.test(slot)) return;
                candidates = locked.isEmpty() || !slot.equals("legs") ? pool
                        : pool.stream().filter(id -> sets.stream().noneMatch(set -> set.contains(id))).toList();
            }
            if (candidates.isEmpty()) return;
            out.put(slot, candidates.get(candidates.size() == 1 ? 0 : nextInt.applyAsInt(candidates.size())));
        });
        return out;
    }

    /**
     * Rolls one set uniformly and returns its present ids per wanted slot, empty when none matches.
     * Sets with every armor slot covered go first, a missing
     * mask or backpack does not count against one. One that only shares a pair of boots and trousers with
     * the loadout (at least two slots) counts only when no complete set is there.
     */
    private static Map<String, List<String>> lockSet(Set<String> present, Function<String, String> slotOf,
                                                     Predicate<String> wanted, Predicate<String> setOnly,
                                                     IntUnaryOperator nextInt, Collection<? extends List<String>> sets) {
        List<Map<String, List<String>>> complete = new ArrayList<>();
        List<Map<String, List<String>>> partial = new ArrayList<>();
        for (List<String> set : sets) {
            if (set.stream().filter(present::contains).limit(2).count() < 2) continue;
            Map<String, List<String>> held = new HashMap<>();
            Set<String> slots = new LinkedHashSet<>();
            Set<String> bare = new HashSet<>();
            for (String id : set) {
                if (id.startsWith(EMPTY)) {
                    bare.add(id.substring(EMPTY.length()));
                    continue;
                }
                String slot = slotOf.apply(id);
                if (slot == null || !wanted.test(slot)) continue;
                if (!setOnly.test(slot)) slots.add(slot);
                if (present.contains(id)) held.computeIfAbsent(slot, s -> new ArrayList<>()).add(id);
            }
            if (held.size() < 2) continue;
            (held.keySet().containsAll(slots) ? complete : partial).add(held);
            for (String slot : bare) held.put(slot, List.of());
        }
        List<Map<String, List<String>>> eligible = complete.isEmpty() ? partial : complete;
        if (eligible.isEmpty()) return Map.of();
        return eligible.get(eligible.size() == 1 ? 0 : nextInt.applyAsInt(eligible.size()));
    }
}
