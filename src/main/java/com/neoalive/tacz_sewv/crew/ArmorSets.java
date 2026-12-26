package com.neoalive.tacz_sewv.crew;

import static com.neoalive.tacz_sewv.crew.ArmorKits.ids;

import java.util.List;
import java.util.stream.Stream;

/**
 * Hardcoded armor-set groups: pieces that prefer to be issued together.
 *
 * <p>{@link ArmorPick} rolls one set the unit's loadout holds, then fills any slot the set does not
 * cover from the remaining per-slot pool. A group may list several pieces for one slot, one of which
 * is drawn. Curios pieces (uniform, shoulder pads, backpack, mask) belong to their group and are
 * never mixed into another.
 *
 * <p>Ids are full registry strings. Unknown packs simply never hit a set and keep the independent
 * per-slot draw. The uniform mods have their own table, {@link ArmorKits}.
 */
public final class ArmorSets {

    private static final String SBW = "superbwarfare:";
    private static final String DR = "dragonrise_reforge:";
    private static final String MA = "marbledsarsenal:";
    private static final String BR = "brimm:";
    private static final String FP = "packengine:fracturepoint_";

    private static final String BALACLAVAS = " balaclava_eye_slit balaclava_eyes_mouth balaclava_open_face";

    private static final List<List<String>> COMBAT_MODS = List.of(
            ids(SBW, "ru_helmet_6b47 ru_chest_6b43"),
            ids(SBW, "us_helmet_pasgt us_chest_iotv"),
            // DragonRise, Type 07 desert / ocean / jungle
            ids(DR, "desert07_helmet desert07_chest desert07_pants"),
            ids(DR, "ocean07_helmet ocean07_chest ocean07_pants"),
            ids(DR, "jungle07_helmet jungle07_chest jungle07_pants"),
            ids(DR, "jungle07_medic_helmet jungle07_medic_chest jungle07_medic_pants"),
            // DragonRise, RU field kits and the Type 21 family
            ids(DR, "msv_chest msv_pants"),
            ids(DR, "gorka3 gorka3_leggings"),
            ids(DR, "cn21 cnfast t21_helmet sniper21_helmet cnchest med21_chest pants21"),
            // Marbled's Arsenal military kits
            ids(MA + "winter_military_armor_", "helmet chestplate leggings boots"),
            ids(MA + "desert_military_armor_", "helmet chestplate leggings boots"),
            // Brimm Armors
            ids(BR, "ratnik ratnik_advance six_b_four_seven_dark_h six_b_four_seven_h ratnik_basic_p ratnik_b"),
            ids(BR, "ratnik_mobilized ratnik_mobilized_h ratnik_mobilized_p ratnik_mobilized_b"),
            ids(BR, "ratnik_veteran ratnik_veteran_h ratnik_veteran_p ratnik_veteran_b"),
            ids(BR, "defender defender_iii zch_h zabralo_h tshfour_h tshfour_green_h defender_p defender_mobilized_p "
                    + "defender_b defender_mobilized_b"),
            ids(BR, "us us_h us_p us_b"),
            ids(BR, "us_mobilized us_mobilized_h us_mobilized_p us_mobilized_b"),
            ids(BR, "us_veteran us_veteran_h us_veteran_p us_veteran_b"),
            ids(BR, "osprey osprey_h osprey_p osprey_b"),
            ids(BR, "nato nato_ii marine nato_h infantry_h"),
            ids(BR, "pmc pmc_h generic_dark_tan_p generic_dark_tan_b"),
            ids(BR, "cqb_kit cqb_kit_h cqb_kit_p cqb_kit_b"),
            ids(BR, "ukrainian ukrainian_h ukrainian_p ukrainian_b"),
            ids(BR, "ukrainian_mobilized ukrainian_mobilized_h ukrainian_mobilized_p ukrainian_mobilized_b"),
            ids(BR, "ukrainian_veteran ukrainian_veteran_h ukrainian_veteran_p ukrainian_veteran_b"),
            ids(BR, "vietnamese_basic vietnamese_basic_h"),
            ids(BR, "assault guard assault_h airframe_h gpnvg_h generic_dark_tan_p generic_dark_tan_b"),
            ids(BR, "base horse base_h base_p base_b"),
            ids(BR, "bydlovka bydlovka_h bydlovka_p bydlovka_b"),
            // Fracture Point, with its Curios pieces
            ids(FP, "ratnik_helmet ratnik_chestplate ratnik_leggings ratnik_boots ratnik_uniform ratnik_backpack ratnik_6sh72"
                    + BALACLAVAS),
            ids(FP, "ratnik_helmet ratnik_chestplate_variant ratnik_leggings ratnik_boots ratnik_uniform_variant "
                    + "ratnik_backpack ratnik_6sh72" + BALACLAVAS),
            ids(FP, "ratnik_crew_helmet ratnik_crew_vest ratnik_leggings ratnik_boots ratnik_crew_uniform "
                    + "ratnik_crew_uniform_camo"),
            ids(FP, "ru_helmet rys_t_olive_helmet rys_t_camo_helmet shturmovik_ru_chestplate mashinegunner_ru_chestplate "
                    + "squad_lider_ru_chestplate razvetchik_chestplate shturmovikv2_chestplate ratnik_leggings ratnik_boots "
                    + "ratnik_uniform ru_shoulderpads shturmovik_ru_backpack squad_lider_ru_backpack" + BALACLAVAS),
            iz("ops"), iz("desert"), iz("forest"), iz("snow"), iz("urban"),
            ids(FP, "fsb_soldier_helmet fsb_machine_gunner_helmet fsb_squad_leader_helmet fsb_soldier_chestplate "
                    + "fsb_machine_gunner_chestplate fsb_squad_leader_chestplate fsb_leggings fsb_boots fsb_uniform" + BALACLAVAS),
            ids(FP, "sso_soldier_helmet sso_machine_gunner_helmet sso_squad_leader_helmet sso_soldier_chestplate "
                    + "sso_machine_gunner_chestplate sso_squad_leader_chestplate sso_soldier_leggings "
                    + "sso_machine_gunner_leggings sso_squad_leader_leggings sso_boots sso_uniform sso_shoulderpads "
                    + "sso_soldier_backpack sso_machine_gunner_backpack" + BALACLAVAS),
            ids(FP, "nato_helmet nato_sqad_leader_helmet nato_shturmovik_chestplate nato_shturmovik2_chestplate "
                    + "nato_mg_chestplate nato_sqad_leader_chestplate nato_shoulderpads nato_sqad_leader_backpack" + BALACLAVAS),
            ids(FP, "nato_helmet_woodland nato_sqad_leader_helmet_woodland nato_shturmovik_chestplate_woodland "
                    + "nato_shturmovik2_chestplate_woodland nato_mg_chestplate_woodland nato_sqad_leader_chestplate_woodland "
                    + "nato_shoulderpads_woodland nato_sqad_leader_backpack_woodland" + BALACLAVAS),
            ids(FP, "nato_ukr_helmet nato_ukr_chestplate" + BALACLAVAS),
            ids(FP, "nato_ukr_helmet_woodland nato_ukr_chestplate_woodland" + BALACLAVAS),
            ids(FP, "insurgency_commander_helmet insurgency_shturmovik_helmet insurgency_commander_chestplate "
                    + "insurgency_shturmovik_chestplate insurgency_commander_leggings insurgency_commander_boots "
                    + "insurgency_commander_uniform insurgency_commander_shoulderpads insurgency_shturmovik_backpack"
                    + BALACLAVAS),
            ids(FP, "soviet_soldier_helmet soviet_officer_helmet soviet_soldier_chestplate soviet_officer_chestplate "
                    + "soviet_leggings soviet_boots soviet_uniform soviet_soldier_backpack"),
            // Yul's Armor
            List.of("yulsarmormod:wanderershelmet_helmet", "yulsarmormod:wandererschestplate_chestplate"));

    public static final List<List<String>> ALL =
            Stream.concat(COMBAT_MODS.stream(), ArmorKits.all().stream()).toList();

    private ArmorSets() {}

    private static List<String> iz(String camo) {
        return ids(FP, ("iz_helmet_# iz_machine_gunner_helmet_# iz_chestplate_# iz_machine_gunner_chestplate_# iz_leggings_# "
                + "iz_boots_# iz_uniform_# iz_backpack_# iz_balaclava").replace("#", camo));
    }
}
