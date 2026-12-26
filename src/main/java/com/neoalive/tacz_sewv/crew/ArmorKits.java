package com.neoalive.tacz_sewv.crew;

import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;

/**
 * Per faction kits of the uniform mods. One table feeds both the pack presets and {@link ArmorSets},
 * so a preset never offers a piece no kit knows how to match.
 *
 * <p>Same split as the vehicle presets: US is NATO plus Japan, South Korea and Taiwan, RU is CSTO and
 * China, PMC is Cold War kit, cheap modern kit and Ukraine. Police, press, UN, hazmat, dress uniforms,
 * ghillie, flags and named characters are left out.
 */
public final class ArmorKits {

    private static final String NO_CHEST = ArmorPick.EMPTY + "chest";

    private ArmorKits() {}

    // Miklos Military Armor. A chestplate is the jacket with a vest on it.
    public static final List<List<String>> MIKLOS_RU = List.of(
            mm("helmet_6b_47emr helmet_6b_47emrgoggles helmet_6b_47emrgogglescovered helmet_6b_7emr helmetlshzemr",
                    "chestplateemrvest_6b_45 chestplateemrvest_6b_45upgraded chestplateemr_6b_13 emrchestplate_6b_23 "
                            + "chestplateemr_6b_46 chestplateemr_6sh_117vest", "emruniform", "blackboots"),
            mm("helmet_6b_47emrmc helmet_6b_47emrmcgoggles", "chestplateemrmc_6b_45 chestplateemrmc_6b_45upgraded",
                    "emruniform", "blackboots"),
            mm("helmet_6b_47desertemr helmet_6b_47desertemrgoggles", "chestplatedesertemr_6b_45 "
                    + "chestplatedesertemr_6b_45upgraded chestplatedesertemr_6sh_117vest", "emrdesertuniform", "desertboots"),
            mm("helmet_6b_47winter helmet_6b_47wintergoggles", "winteremrchestplate_6b_45 winteremrchestplate_6b_23 "
                    + "chestplatewinteremr_6b_13 chestplatewinteremr_6sh_117vest", "winteremruniform", "blackboots"),
            mm("helmet_6b_47winter helmet_6b_47wintergoggles", "chestplatewinter_6b_45 chestplatewinter_6b_45upgraded "
                    + "russianwinterchestplate_6b_13 russianwinterchestplate_6sh_117vest", "russianwinteruniform", "blackboots"),
            mm("helmet_6b_7 ssh_68helmetflora", "florachestplate_6b_23 florachestplate_6b_13 chestplateflora_6b_12 "
                    + "chestplateflora_6sh_117vest", "florauniform", "blackboots"),
            mm("helmet_6b_7mc ssh_68helmetmc", "florachestplatemc_6b_13 florachestplatemc_6b_23", "florauniform", "blackboots"),
            mm("helmetlshz zsh_1helmet", "chestplategorka_6b_13 chestplategorkadefender_2 gorkachestplate_6b_23",
                    "gorkauniform", "blackboots"),
            mm("zsh_1helmet helmetlshz", "chestplateberezkasumrakgreendefender_2", "berezkasumrakuniform", "blackboots"),
            mm("helmetfastblackmulticamfsb", "chestplatemulticammulticamplatecarrierfsb", "multicamuniform", "blackboots"),
            mm("tsh_4helmet", "russiantankistchestplatebelt", "russiantankistuniform", "blackboots"));

    public static final List<List<String>> MIKLOS_US = List.of(
            mm("helmetmich_acu helmetmichacugoggles helmetmichacugogglescovered",
                    "chestplateacuiotv chestplateacuiba chestplateacuplatecarrier", "acuuniform", "desertboots"),
            mm("pasgthelmetdcu", "dcuchestplateibadcu_vest dcuchestplateibam_81woodland_vest dcuchestplatepasgtvest",
                    "dcuuniform", "desertboots"),
            mm("pasgthelmetdesertcamo", "desertcamochestplateibavest desertcamochestplatepasgt "
                    + "desertcamochestplatepasgtdesertcamo", "desertcamouniform", "desertboots"),
            mm("pasgthelmetm_81woodland", "chestplatem_81woodlandibavest m_81woodlandchestplatepasgtvest",
                    "m_81woodlanduniform", "blackboots"),
            mm("helmetmichmarpat helmetmichmarpatgoggles", "marpatchestplateoitvvest chestplatemarpatplatecarrier",
                    "marpatuniform", "desertboots"),
            mm("helmetmichdesertmarpat helmetmichdesertmarpatgoggles",
                    "chestplatedesertmarpatiotv chestplatedesertmarpatplatecarrier", "desertmarpatuniform", "desertboots"),
            mm("helmetmichmulticam helmetmichmulticamgoggles helmetfastgreenmulticam",
                    "multicamchestplate_iotvvestmulticam chestplatemulticam_multicamplatecarrier "
                            + "multicamchestplatedesertplatecarrier", "multicamuniform", "desertboots"),
            mm("helmetm_92flecktarn", "flecktarnchestplategreenplatecarrier", "flecktarnuniform", "blackboots"),
            mm("helmetm_92", "winterflecktarnchestplategreenplatecarrier", "winterflecktarnuniform", "blackboots"),
            mm("helmetm_92tropentarn", "tropentarnchestplatedesertplatecarrier", "tropentarnuniform", "desertboots"),
            mm("helmetfastdesertmultitarn", "multitarnchestplatedesertplatecarrier", "multitarnuniform", "desertboots"),
            mm("helmetwz_93coverwz_93 helmetwz_93", "wz_93chestplateolvwz_93vest wz_93fabricchestplategreenplatecarrier",
                    "wz_93uniform", "blackboots"),
            mm("helmetwz_93desertwz_93", "desert_wz_93chestplateolvdesertwz_93vest desertwz_93chestplatedesertplatecarrier",
                    "desertwz_93uniform", "desertboots"),
            mm("vz_2017helmetvz_95 helmetrbh_303vz_95", "vz_95chestplategreenplatecarrier vz_95chestplateubv_3",
                    "vz_95uniform", "blackboots"),
            mm("helmetrbh_303desertvz_95", "desertvz_95chestplatedesertplatecarrier", "desertvz_95uniform", "desertboots"));

    public static final List<List<String>> MIKLOS_PMC = List.of(
            mm("helmettordmm_14 helmetkaska_1mmm_14", "chestplatemm_14platecarriermm_14 chestplatemm_14greenplatecarrier "
                    + "mm_14chestplatekorsarm_3", "mm_14uniform", "blackboots"),
            mm("ssh_68helmetdubok helmetkaska_1mdubok", "chestplatedubok_6b_3 chestplatedubok_6b_5 dubokchestplatekorsarm_3",
                    "dubokuniform", "blackboots"),
            mm("ssh_68helmet", "chestplatettsko_6b_3 chestplatettsko_6b_5 chestplatettsko_6b_2 ttskochestplatebelt",
                    "ttskouniform", "blackboots"),
            mm("ssh_68helmetgoldenberezka", "chestplategoldenberezka_6b_3 chestplategoldenberezka_6b_5 "
                    + "chestplategoldenberezkalifchik", "goldenberezkauniform", "blackboots"),
            mm("ssh_68helmetklmk", "chestplateklmk_6b_5 chestplateklmk_6b_3 chestplateklmklifchik", "klmkuniform", "blackboots"),
            mm("ssh_68helmet ssh_68helmettan m_88afghankahat", "chestplatem_88afghanka_6b_5 m_88afghankachestplate_6b_3 "
                    + "m_88afghankachestplate_6b_2 m_88afghankachestplatelifchik", "m_88afghankauniform", "blackboots"),
            mm("ssh_68helmet ssh_68helmetgreenbrowncamo", "m_69chestplatebelt", "m_69uniform", "blackboots"),
            mm("helmetssh_68green", "chestplatepartizan_6b_5green chestplatepartizan_6b_3 chestplatepartyzandefender_2",
                    "partizanuniform", "blackboots"),
            mm("ssh_68helmetvsr_93", "vsr_93chestplate_6b_5 vsr_93chestplate_6b_3 chestplatevsr_936b_12", "vsr_93uniform",
                    "blackboots"),
            mm("helmetfastblackmulticam helmetfastblack", "chestplatemulricamblackplatecarrier", "multicamuniform", "blackboots"),
            mm("m_56helmet", "strichtarnchestplatebelt", "strichtarnuniform", "blackboots"),
            mm("m_1helmet", "bwmoleskinbeltchestplate", "bwmoleskinuniform", "blackboots"),
            mm("vz_53helmet", "vz_60chestplatebelt", "vz_60uniform", "blackboots"),
            mm("vz_53helmet", "vz_60mlokchestplatebelt", "vz_60mlokuniform", "blackboots"),
            mm("vz_53helmet", "vz_85chestplatebelt", "vz_85uniform", "blackboots"),
            mm("wz_50helmet", "wz_68chestplatebelt", "wz_68uniform", "blackboots"),
            mm("m_1helmet", "og_107chestplatebelt", "og_107uniform", "blackboots"),
            mm("m_1helmeterdl", "erdlchestplatebelt", "erdluniform", "blackboots"));

    // Bert Armor. The uniform sits in the legs slot and covers the whole body; there are no boots.
    public static final List<List<String>> BERTS_RU = List.of(
            bert("tap_atlas_6b47 tap_atlas_6b27 six_b27_cover_helmet", "tap_atlas_6b45 tap_atlas_6b23", "tap_atlas_russiaemrvkbo"),
            bert("tap_atlas_6b27tan six_b47_covered_helmet", "tap_atlas_6b45tan tap_atlas_6b23tan six_b45_body_armor",
                    "tap_atlas_russiaemrvkboarid"),
            bert("tap_atlas_6b47digibeige", "tap_atlas_6b45beige", "tap_atlas_russiaemrvkbobeige"),
            bert("mountain_flora_6b27_helmet", "tap_atlas_6b23flora", "mountain_flora_uniform"),
            bert("tap_atlas_6b27flora", "six_b3tm_01_flora_body_armor tap_atlas_6b23flora", "tap_vsr_98_m88_flora_uniform"),
            bert("tap_atlas_6b27naked tap_atlas_6b47naked", "kora_1mk2_body_armor", "tap_gorka_uniform"),
            bert("tap_atlas_pasgtchinadesert", NO_CHEST, "tap_atlas_chinamodernbodydesert"),
            bert("tap_atlas_pasgtchinamarine", NO_CHEST, "tap_atlas_chinamodernbodymarine"),
            bert("tap_atlas_booniehat07u", NO_CHEST, "tap_atlas_chinamodernbody"),
            bert("tap_china1990spasgtclonehelmet", "tap_china1990skevlarvest_body_armor", "tap_china1990suniform"),
            bert("tap_atlas_6b27naked", "tap_armeniavest_body_armor", "tap_armeniauniform"));

    public static final List<List<String>> BERTS_US = List.of(
            bert("us_army_acu_helmet", "us_army_acu_body_armor", "us_army_acu_uniform"),
            bert("tap_us_army_ucp_ach_helmet", "tap_us_army_iotv_body_armor", "tap_usa_us_army_ucp_delta_uniform"),
            bert("usmc2015_desert_helmet", "usmc2015_desert_spc_vest", "usmc2015_desert_uniform"),
            bert("usmc2015_woodland_ech_helmet", "usmc2015_woodland_spc_vest", "usmc2015_woodland_uniform"),
            bert("tap_usa_pasgt_dcu_helmet", "tap_interceptor_otvdesert_body_armor", "tap_usa_us_army_dcu_uniform"),
            bert("tap_pasgtcoveredwoodland_helmet", "tap_interceptor_otvwoodland_body_armor", "tap_battledressuniformwoodland"),
            bert("pasgt_goggles_6_color_desert", "tap_pasgt_vest_body_armor", "tap_battledressuniform6_color"),
            bert("tap_cryeg3_highcut_ach_helmet", "tap_cryeg3_plate_carrier_body_armor", "tap_cryeg3_uniform"),
            bert("cs95_mk6_mtp_helmet", "cs95_ecba_mtp", "cs95_mtp_uniform"),
            bert("tap_mk7_helmet", "tap_osprey_mk4_body_armor", "tap_mtpuniform"),
            bert("cs95_mk6_dpm_woodland_helmet", "cs95_ecba_dpm_woodland", "cs95_woodland_uniform"),
            bert("cs95_mk6_ddpm_helmet", "cs95_ecba_dpm_desert", "cs95_desert_uniform"),
            bert("bw_helmet", "bw_vest", "bw_flecktarn_uniform"),
            bert("tap_atlas_g92woodland", "tap_atlas_idzvest", "tap_atlas_germanarmyfleck"),
            bert("tap_atlas_g92woodlanddesert", "tap_atlas_idzvestt", "tap_atlas_germanarmyfleckd"),
            bert("tap_atlas_spectrafrancewood", "tap_france_french_vest_2000s_body_armor", "tap_atlas_francemodern"),
            bert("tap_atlas_spectrafrancedesert", "tap_france_french_vest_body_armor", "tap_atlas_francemodernd"),
            bert("tap_france_french_90s_helmet", "tap_french_f2_vest_body_armor", "tap_france_french_90s_body_uniform"),
            bert("tap_danish_m84_m96_helmet", "tap_danish_m84_m00_fragmentation_vest_body_armor", "tap_danish_m84_uniform"),
            bert("tap_pasgtcoveredwoodland_helmet", "tap_canada_can_vest_body_armor", "tap_canada_can_uniform"),
            bert("tap_estoniatier5helm_helmet", "tap_estoniatier5vest_body_armor", "tap_estoniatier5uniform"),
            bert("polish_wz93_pasgt_helmet", "polish_wz93_ochra_vest", "polish_wz93_uniform"),
            bert("tap_romania_m2017helmet", "tap_romania_m2017vest_body_armor", "tap_romania_m2017uniform"),
            bert("tap_bulgariantier3_2_1_helmet", NO_CHEST, "tap_bulgariantier3_2_1_body_uniform"),
            bert("tap_turkey_turkish_ech_helmet", "tap_turkey_turkish_m2008_vest_body_armor", "tap_turkey_turkish_m2008_uniform"),
            bert("tap_atlas_jsdfhelmet tap_japan_jgsdf_modern_helmet", "tap_atlas_type2jsdf", "tap_atlas_jsdfbody"),
            bert("tap_sorktier_4_5helmet", "tap_sorktier_4_5vest_body_armor", "tap_sorktier_4_5uniform"),
            bert("tap_taiwan_pasgt_dccu_taiwan_helmet", "tap_taiwan_taiwan_dccu_vest_body_armor",
                    "tap_taiwan_taiwan_dccu_uniform"));

    public static final List<List<String>> BERTS_PMC = List.of(
            bert("m88_ssh68_helmet", "six_b5_15_body_armor afghanka_6b2_body_armor", "obr_88_afghanka_uniform"),
            bert("tap_spetsodezhdam88_ssh_68_helmet", "six_b3_body_armor", "spetsodezhda_m88_uniform"),
            bert("vdv_ttsko_ssh68_helmet", "vdv_ttsko_6b3_body_armor", "vdv_ttsko_uniform"),
            bert("vdv_ttsko_helmet", "six_b2_body_armor", "tap_vdvttskouniform"),
            bert("m88_ssh68_helmet", "afghanka_6b2_body_armor six_b3_body_armor", "m88_partizan_uniform"),
            bert("tap_vsr_93_ssh_68_helmet", "tap_vsr_93_6b5_15_body_armor", "vsr93_uniform"),
            bert("ssh36_helmet", "tap_m69webgear6b1_body_armor", "tap_m69uniform"),
            bert("tap_atlas_mk7ukraine", "tap_atlas_iotvukraine", "tap_atlas_ukrslavamm14"),
            bert("tap_spetsodezhdam88ssh_68_helmet", "six_b4_heavy_body_armor", "tap_atlas_butan"),
            bert("tap_eastgermanyutvm56stahlhemcamocover_helmet", "tap_eastgermanyutvvest_body_armor",
                    "tap_eastgermanyutvuniform"),
            bert("tap_yugoslav1980shelmet1_1", NO_CHEST, "tap_yugoslav1980s1_1_uniform"),
            bert("tap_serbiatier5helmet", "tap_serbiatier5vest_body_armor", "tap_serbiatier5uniform"),
            bert("tap_m1potmitchell_helmet", "m1969_flak_vest", "tap_junglefatiguesod_uniform"),
            bert("tap_m1poterdl_helmet", "tap_userdluniformm69flak_body_armor", "tap_userdluniformbody"),
            bert("tap_pattern84_dpm_mk6_helmet", "tap_pattern84_dpm_cba_vest_body_armor", "tap_pattern84_dpm_uniform"),
            bert("tap_pattern68_dpm_mk4_helmet", "tap_pattern68_dpm_frag_vest_mk1_body_armor", "tap_pattern68_dpm_uniform"),
            bert("tap_rok1986m80_ballistic_nylon_helmet", "tap_rok1986bulletproof_vest_mk1_body_armor", "tap_rok1986uniform"),
            bert("tap_japan_jgsdf80s_helmet", NO_CHEST, "tap_japan_jgsdf80s_uniform"),
            bert("tap_gk80helmet", NO_CHEST, "tap_china80_s_uniform"),
            bert("tap_operatorfasthelmet", "tap_operatorplatecarrier_body_armor", "tap_operatoroutfit_uniform"),
            bert("tap_generic_armortanhelmet", "tap_generic_armortanbodyarmor_body_armor", "tap_generic_armortanuniform"),
            bert("tap_generic_armorhelmet", "tap_generic_armorbodyarmor_body_armor", "tap_generic_armoruniform"),
            bert("tap_genericpasgttan_helmet", "tap_platecarriercoyote_body_armor", "tap_generictanuniform"),
            bert("tap_genericodach_helmet", "tap_platecarrierolivedrab_body_armor", "tap_genericoduniform"));

    // Pax Imperia Arsenal, always all four pieces of one uniform.
    public static final List<List<String>> PAX_US = pax("belgian_jigsaw belgian_jigsaw_desert belgian_multicam "
            + "british_mtp british_mtp_desert british_sas bundeswehr_flecktarn bundeswehr_flecktarn_desert "
            + "bundeswehr_multitarn finnish_m05 finnish_m05_desert finnish_m05_snow greek_lizard greek_lizard_desert "
            + "italian_vegetato italian_vegetato_desert norwegian_m23 norwegian_m23_desert norwegian_m23_snow "
            + "spanish_m09 spanish_m09_desert swedish_m90 swedish_m90_desert swedish_m90_snow");

    // Serbia is neither NATO nor CSTO. The operateur is a contractor in jeans.
    public static final List<List<String>> PAX_PMC = pax("serbian_m10 serbian_m10_desert operateur");

    // CAPS Awim's Tactical Equipment.
    public static final List<List<String>> TACTEQ_RU = List.of(
            caps("arctickhigh arcticklow snowform", "arctickhigh arcticklow arctickmedium", "arcticklow snowform", "blackberci"),
            caps("fsba_1", "fsba_1", "fsba_1", "blackberci"),
            caps("configuration_1low", "configuration_1low", "legs_moh legs_cifra", "green_berci"),
            caps("tacticallow_2", "tacticallow_2", "legs_moh legs_cifra", "green_berci"),
            caps("tactical_mediumarmor", "tactical_mediumarmor", "legs_moh legs_cifra", "green_berci"),
            caps("tacticalheave_1", "tacticalheave_1", "legs_moh legs_cifra", "green_berci"),
            caps("taktichieskaiabronia", "taktichieskaiabronia defender", "legs_moh legs_cifra", "green_berci"),
            caps("g_1", "g_1", "legs_moh legs_cifra", "green_berci"),
            caps("jelet", "jelet", "legs_moh legs_cifra", "green_berci"),
            caps("heavy_3butan", "heavy_3butan", "legs_butan", "green_berci"));

    public static final List<List<String>> TACTEQ_US = List.of(
            caps("highmulticam", "highmulticam", "legs_multicam", "yellowbercy"),
            caps("mediummelticam", "mediummelticam", "legs_multicam", "yellowbercy"),
            caps("lowlulticam", "lowlulticam", "legs_multicam", "yellowbercy"));

    public static final List<List<String>> TACTEQ_PMC = List.of(
            caps("low_blac_mult", "low_blac_mult", "bm", "blackberci"),
            caps("highdm", "highdm", "bm", "blackberci"),
            caps("uvshghghdieshsf_mediumdear_mel", "uvshghghdieshsf_mediumdear_mel", "bm", "blackberci"),
            caps("tacktiacalmedium_1", "tacktiacalmedium_1", "legs_urbana", "blackberci"),
            caps("g_1 jelet", "g_1 jelet r_2", "legs_butan", "green_berci"));

    // zrikon's military armor: one unflagged spec ops kit in green, black and winter.
    public static final List<List<String>> ZRIKON_PMC = List.of(
            zrikon("spec_ops_full spec_ops_light spec_ops_middle_helmet spec_ops_middle_helmet_off "
                    + "military_armor_spec_ops_full_helmet_off",
                    "spec_ops_full spec_ops_light spec_ops_middle_helmet", "spec_ops_full"),
            zrikon("military_armor_spec_ops_black spec_ops_light_black spec_ops_middle_helmet_black "
                    + "spec_ops_middle_black_helmet_off military_armor_spec_ops_helmet_off",
                    "military_armor_spec_ops_black spec_ops_light_black spec_ops_middle_helmet_black",
                    "military_armor_spec_ops_black"),
            zrikon("spec_ops_full_winter spec_ops_full_helmet_winter spec_ops_light_winter "
                    + "spec_ops_middle_winter_helmet_off military_armor_spec_ops_full_winter_helmet_off",
                    "spec_ops_full_winter spec_ops_full_helmet_winter spec_ops_light_winter", "spec_ops_full_winter"));

    /** Every kit above, for {@link ArmorSets}. */
    static List<List<String>> all() {
        return Stream.of(MIKLOS_RU, MIKLOS_US, MIKLOS_PMC, BERTS_RU, BERTS_US, BERTS_PMC, PAX_US, PAX_PMC,
                TACTEQ_RU, TACTEQ_US, TACTEQ_PMC, ZRIKON_PMC).flatMap(List::stream).toList();
    }

    private static List<String> mm(String head, String chest, String legs, String feet) {
        return kit("mm_armor:", head, chest, legs, feet);
    }

    private static List<String> caps(String head, String chest, String legs, String feet) {
        return kit("tacteq:", head, chest, legs, feet);
    }

    private static List<String> zrikon(String head, String chest, String legsAndFeet) {
        return kit("zrikons_military_armor:", head, chest, legsAndFeet, legsAndFeet);
    }

    private static List<List<String>> pax(String names) {
        return Stream.of(names.split(" ")).map(n -> kit("paxuniformes:", n, n, n, n)).toList();
    }

    private static List<String> bert(String head, String chest, String uniform) {
        return ids("bertsarmor:", head + " " + chest + " " + uniform);
    }

    /** Space separated names per slot, with the suffix MCreator mods give each piece. */
    private static List<String> kit(String ns, String head, String chest, String legs, String feet) {
        List<String> out = new ArrayList<>();
        for (String n : head.split(" ")) out.add(ns + n + "_helmet");
        for (String n : chest.split(" ")) out.add(ns + n + "_chestplate");
        for (String n : legs.split(" ")) out.add(ns + n + "_leggings");
        for (String n : feet.split(" ")) out.add(ns + n + "_boots");
        return List.copyOf(out);
    }

    /** Space separated paths, each prefixed. {@link ArmorPick#EMPTY} markers pass through. */
    static List<String> ids(String prefix, String paths) {
        return Stream.of(paths.split(" ")).map(p -> p.startsWith(ArmorPick.EMPTY) ? p : prefix + p).toList();
    }
}
