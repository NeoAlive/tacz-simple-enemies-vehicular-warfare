package com.neoalive.tacz_sewv.crew;

import java.util.List;

/**
 * Hardcoded armor-set groups: pieces that prefer to be issued together.
 *
 * <p>{@link ArmorPick} rolls a set when two or more of its ids are in the unit's loadout, then
 * fills any slot the set does not cover from the remaining per-slot pool. Incomplete sets are
 * fine — a chest+legs kit with no matching helmet still locks those two and rolls the helmet.
 *
 * <p>Ids are full registry strings. Unknown packs simply never hit a set and keep the old
 * independent per-slot draw.
 */
public final class ArmorSets {

    private static final String DR = "dragonrise_reforge:";
    private static final String MA = "marbledsarsenal:";
    private static final String BR = "brimm:";
    private static final String FP = "packengine:fracturepoint_";
    private static final String LR = "lrarmor:";
    private static final String RO = "omegarecon:";

    /**
     * Matching groups. One piece per slot per set; overlapping ids across sets are allowed
     * (e.g. {@code pants21} in both Type-21 variants).
     */
    public static final List<List<String>> ALL = List.of(
            // DragonRise, Type 07 desert / ocean / jungle
            List.of(DR + "desert07_helmet", DR + "desert07_chest", DR + "desert07_pants"),
            List.of(DR + "ocean07_helmet", DR + "ocean07_chest", DR + "ocean07_pants"),
            List.of(DR + "jungle07_helmet", DR + "jungle07_chest", DR + "jungle07_pants"),
            List.of(DR + "jungle07_medic_helmet", DR + "jungle07_medic_chest", DR + "jungle07_medic_pants"),
            // DragonRise — RU field kits
            List.of(DR + "msv_chest", DR + "msv_pants"),
            List.of(DR + "gorka3", DR + "gorka3_leggings"),
            // DragonRise — Type 21 family (CN rifleman + medic variant share pants)
            List.of(DR + "cn21", DR + "cnchest", DR + "pants21"),
            List.of(DR + "med21_chest", DR + "pants21"),
            // Marbled's Arsenal military kits
            List.of(MA + "winter_military_armor_helmet", MA + "winter_military_armor_chestplate",
                    MA + "winter_military_armor_leggings", MA + "winter_military_armor_boots"),
            List.of(MA + "desert_military_armor_helmet", MA + "desert_military_armor_chestplate",
                    MA + "desert_military_armor_leggings", MA + "desert_military_armor_boots"),
            // Brimm Armors
            List.of(BR + "ratnik", BR + "six_b_four_seven_dark_h", BR + "ratnik_basic_p", BR + "ratnik_b"),
            List.of(BR + "ratnik_mobilized", BR + "ratnik_mobilized_h", BR + "ratnik_mobilized_p", BR + "ratnik_mobilized_b"),
            List.of(BR + "ratnik_veteran", BR + "ratnik_veteran_h", BR + "ratnik_veteran_p", BR + "ratnik_veteran_b"),
            List.of(BR + "us", BR + "us_h", BR + "us_p", BR + "us_b"),
            List.of(BR + "us_mobilized", BR + "us_mobilized_h", BR + "us_mobilized_p", BR + "us_mobilized_b"),
            List.of(BR + "us_veteran", BR + "us_veteran_h", BR + "us_veteran_p", BR + "us_veteran_b"),
            List.of(BR + "pmc", BR + "pmc_h", BR + "generic_dark_tan_p", BR + "generic_dark_tan_b"),
            List.of(BR + "cqb_kit", BR + "cqb_kit_h", BR + "cqb_kit_p", BR + "cqb_kit_b"),
            // Fracture Point
            List.of(FP + "ratnik_helmet", FP + "ratnik_chestplate", FP + "ratnik_leggings", FP + "ratnik_boots"),
            List.of(FP + "iz_helmet_ops", FP + "iz_chestplate_ops", FP + "iz_leggings_ops", FP + "iz_boots_ops"),
            List.of(FP + "iz_helmet_desert", FP + "iz_chestplate_desert", FP + "iz_leggings_desert", FP + "iz_boots_desert"),
            List.of(FP + "iz_helmet_forest", FP + "iz_chestplate_forest", FP + "iz_leggings_forest", FP + "iz_boots_forest"),
            List.of(FP + "iz_helmet_snow", FP + "iz_chestplate_snow", FP + "iz_leggings_snow", FP + "iz_boots_snow"),
            List.of(FP + "iz_helmet_urban", FP + "iz_chestplate_urban", FP + "iz_leggings_urban", FP + "iz_boots_urban"),
            List.of(FP + "nato_helmet", FP + "nato_shturmovik_chestplate"),
            List.of(FP + "nato_helmet_woodland", FP + "nato_shturmovik_chestplate_woodland"),
            // LesRaisinsArmor
            List.of(LR + "defender_helmet", LR + "defender_chestplate", LR + "defender_leggings", LR + "defender_boots"),
            List.of(LR + "attacker_helmet", LR + "attacker_chestplate", LR + "attacker_leggings", LR + "attacker_boots"),
            List.of(LR + "scout_helmet", LR + "scout_chestplate", LR + "scout_leggings", LR + "scout_boots"),
            // Recon Omega
            List.of(RO + "arctic_helmet_helmet", RO + "arctic_vest_chestplate", RO + "arctic_pants_leggings", RO + "arctic_boots_boots"),
            List.of(RO + "kevlar_helmet_helmet", RO + "kevlar_vest_chestplate", RO + "kevlar_chinguard_leggings", RO + "combat_boots_boots"),
            List.of(RO + "blackout_helmet_helmet", RO + "blackout_vest_chestplate", RO + "blackout_pants_leggings", RO + "blackout_boots_boots"),
            List.of(RO + "viper_helmet_helmet", RO + "viper_vest_chestplate", RO + "viper_pants_leggings", RO + "viper_boots_boots"),
            // Yul's Armor
            List.of("yulsarmormod:wanderershelmet_helmet", "yulsarmormod:wandererschestplate_chestplate")
    );

    private ArmorSets() {}
}
