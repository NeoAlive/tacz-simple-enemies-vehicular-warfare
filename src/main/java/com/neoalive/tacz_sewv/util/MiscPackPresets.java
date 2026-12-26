package com.neoalive.tacz_sewv.util;

import java.util.ArrayList;
import java.util.Collections;
import java.util.EnumMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import net.minecraft.resources.ResourceLocation;
import net.minecraftforge.registries.ForgeRegistries;

import com.neoalive.tacz_sewv.crew.ArmorKits;
import com.neoalive.tacz_sewv.crew.ArmorPick;
import com.neoalive.tacz_sewv.spawn.TankSpawner.TankFaction;
import com.neoalive.tacz_sewv.util.VehiclePackPresets.Pack;
import com.neoalive.tacz_sewv.util.WorldVehicleClasses.CueKind;

/**
 * Hardcoded pack → class-cue + faction-armor tables for {@code /sewv pool misc} presets.
 * Empty curated lists mean “pack does not define this kind/faction” (Replace leaves them alone).
 */
public final class MiscPackPresets {

    public record Tables(Map<CueKind, List<String>> cues, Map<TankFaction, List<String>> armor) {}

    public record Assessment(int cues, int armor, int live) {}

    private static final Map<Pack, Tables> TABLES = buildAll();

    private MiscPackPresets() {}

    public static Tables tables(Pack pack) {
        return TABLES.get(pack);
    }

    public static Assessment assess(Pack pack) {
        Tables t = TABLES.get(pack);
        int cueN = 0;
        for (CueKind k : CueKind.values()) cueN += t.cues().get(k).size();
        Set<String> armorIds = allArmorIds(pack);
        int live = 0;
        for (String id : armorIds) {
            ResourceLocation rl = ResourceLocation.tryParse(id);
            if (rl != null && ForgeRegistries.ITEMS.containsKey(rl)) live++;
        }
        return new Assessment(cueN, armorIds.size(), live);
    }

    public static int cueCount(Pack pack) {
        return assess(pack).cues();
    }

    public static int armorCount(Pack pack) {
        return allArmorIds(pack).size();
    }

    public static Set<String> allArmorIds(Pack pack) {
        Set<String> out = new LinkedHashSet<>();
        for (TankFaction f : TankFaction.values()) {
            out.addAll(TABLES.get(pack).armor().get(f));
        }
        return out;
    }

    public static Set<String> allCueStrings(Pack pack) {
        Set<String> out = new LinkedHashSet<>();
        for (CueKind k : CueKind.values()) {
            out.addAll(TABLES.get(pack).cues().get(k));
        }
        return out;
    }

    private static Map<Pack, Tables> buildAll() {
        Map<Pack, Tables> out = new EnumMap<>(Pack.class);
        out.put(Pack.SUPERB_WARFARE, sbw());
        out.put(Pack.FCP, fcp());
        out.put(Pack.DRAGONRISE, dragonrise());
        out.put(Pack.DRAGONRISE_HISTORICAL, empty()); // same mod: cues and armour live on DRAGONRISE
        out.put(Pack.ULTIMA_RATIO, ultima());
        out.put(Pack.NEO_ARMS, empty());
        out.put(Pack.LIMITLESS_VEHICLES, empty()); // vehicles only: no armour items, no class cues
        out.put(Pack.MARBLEDS_ARSENAL, marbled());
        out.put(Pack.BRIMM, brimm());
        out.put(Pack.FRACTURE_POINT, fracturePoint());
        out.put(Pack.MIKLOS, kits(ArmorKits.MIKLOS_RU, ArmorKits.MIKLOS_US, ArmorKits.MIKLOS_PMC));
        out.put(Pack.BERTS, kits(ArmorKits.BERTS_RU, ArmorKits.BERTS_US, ArmorKits.BERTS_PMC));
        out.put(Pack.PAX, kits(List.of(), ArmorKits.PAX_US, ArmorKits.PAX_PMC));
        out.put(Pack.TACTEQ, kits(ArmorKits.TACTEQ_RU, ArmorKits.TACTEQ_US, ArmorKits.TACTEQ_PMC));
        out.put(Pack.ZRIKON, kits(List.of(), List.of(), ArmorKits.ZRIKON_PMC));
        return Collections.unmodifiableMap(out);
    }

    private static final class Builder {
        private final Map<CueKind, List<String>> cues = emptyCues();
        private final Map<TankFaction, List<String>> armor = emptyArmor();

        private static Map<CueKind, List<String>> emptyCues() {
            Map<CueKind, List<String>> out = new EnumMap<>(CueKind.class);
            for (CueKind k : CueKind.values()) out.put(k, new ArrayList<>());
            return out;
        }

        private static Map<TankFaction, List<String>> emptyArmor() {
            Map<TankFaction, List<String>> out = new EnumMap<>(TankFaction.class);
            for (TankFaction f : TankFaction.values()) out.put(f, new ArrayList<>());
            return out;
        }

        Builder cue(CueKind kind, String... values) {
            List<String> list = cues.get(kind);
            for (String v : values) {
                if (!list.contains(v)) list.add(v);
            }
            return this;
        }

        Builder armor(TankFaction faction, String ns, String... paths) {
            List<String> list = armor.get(faction);
            for (String path : paths) {
                String id = path.contains(":") ? path : ns + ":" + path;
                if (!list.contains(id)) list.add(id);
            }
            return this;
        }

        Tables freeze() {
            Map<CueKind, List<String>> c = new EnumMap<>(CueKind.class);
            for (CueKind k : CueKind.values()) c.put(k, List.copyOf(cues.get(k)));
            Map<TankFaction, List<String>> a = new EnumMap<>(TankFaction.class);
            for (TankFaction f : TankFaction.values()) a.put(f, List.copyOf(armor.get(f)));
            return new Tables(Collections.unmodifiableMap(c), Collections.unmodifiableMap(a));
        }
    }

    private static String[] prefixed(String prefix, String... paths) {
        String[] out = new String[paths.length];
        for (int i = 0; i < paths.length; i++) out[i] = prefix + paths[i];
        return out;
    }

    private static Tables empty() {
        return new Builder().freeze();
    }

    /** A pack that is nothing but matched uniforms: its preset is its {@link ArmorKits} table. */
    private static Tables kits(List<List<String>> ru, List<List<String>> us, List<List<String>> pmc) {
        Builder b = new Builder();
        for (List<String> kit : ru) b.armor(TankFaction.RU, null, pieces(kit));
        for (List<String> kit : us) b.armor(TankFaction.US, null, pieces(kit));
        for (List<String> kit : pmc) b.armor(TankFaction.PMC, null, pieces(kit));
        return b.freeze();
    }

    private static String[] pieces(List<String> kit) {
        return kit.stream().filter(id -> !id.startsWith(ArmorPick.EMPTY)).toArray(String[]::new);
    }

    private static Tables sbw() {
        return new Builder()
                .cue(CueKind.IFV, "bradley", "bmp", "lav")
                .cue(CueKind.ANTI_AIR, "lav_ad", "hpj_11")
                .cue(CueKind.ARTILLERY, "plz_05", "mk_42", "mle_1934", "bl_132", "type_63", "fh_77bw")
                .cue(CueKind.CARRIER, "truck", "sodayo_pick_up")
                .cue(CueKind.PLANE_MISSILE,
                        "missile", "anti_ground_missile", "anti_air_missile", "agm", "kh_", "atgm", "maverick")
                .cue(CueKind.PLANE_BOMB, "bomb", "aerial_bomb", "mortar_shell")
                .cue(CueKind.PLANE_ROCKET, "rocket", "small_rocket", "hydra")
                .cue(CueKind.PLANE_CANNON,
                        "cannon", "machinegun", "gau", "shell_ap", "shell_he", "shell_aa",
                        "rifleammo", "heavyammo")
                .armor(TankFaction.RU, "superbwarfare", "ru_helmet_6b47", "ru_chest_6b43")
                .armor(TankFaction.US, "superbwarfare", "us_helmet_pasgt", "us_chest_iotv")
                .armor(TankFaction.PMC, null,
                        "tacz_sewv:pmc_helmet_mich", "superbwarfare:us_chest_iotv")
                .freeze();
    }

    private static Tables fcp() {
        return new Builder()
                .cue(CueKind.IFV, "bmp", "brm3k", "btr", "brdm", "lav25", "stryker", "aavp",
                        "m2a2", "m2a3", "puma", "marder", "skif")
                .cue(CueKind.ANTI_AIR, "pantsir", "avenger", "asrad", "zu23", "m6a2")
                .cue(CueKind.ARTILLERY, "msta", "m109", "2s31", "ural_grad", "himars", "stryker_mortar",
                        "toyota_hilux_mortar", "toyota_hilux_rocket_pod")
                .cue(CueKind.CARRIER, "kamaz", "ural", "gaz66", "m113", "fmtv", "m939", "man_hx",
                        "hmmwv_cargo", "uaz_452", "uaz_3303", "zis5", "toyota_hilux")
                .freeze();
    }

    private static Tables dragonrise() {
        String ns = "dragonrise_reforge";
        return new Builder()
                .cue(CueKind.IFV,
                        "bmp3", "bmd4m", "cv90", "zbd", "zbl", "zsl", "m2", "m3a3", "aav7", "aavc7", "m1126", "m1296")
                .cue(CueKind.ANTI_AIR, "tunguska", "zsu234", "flarakpz1", "wlhgzu23", "l1a2", "625e")
                .cue(CueKind.MISSILE_SYSTEM, "9m133", "hj8")
                .cue(CueKind.ARTILLERY, "2s25m", "2s38", "m270")
                .cue(CueKind.CARRIER, "m113", "ural4320")
                // Type 07 and Type 21 are PLA kit, so RU. Sets lock via ArmorSets. KR06 is fictional and
                // the Aljin helmet is left out.
                .armor(TankFaction.RU, ns,
                        "msv_chest", "msv_pants", "gorka3", "gorka3_leggings",
                        "cn21", "cnchest", "pants21", "t21_helmet", "sniper21_helmet", "med21_chest", "cnfast",
                        "desert07_helmet", "desert07_chest", "desert07_pants",
                        "ocean07_helmet", "ocean07_chest", "ocean07_pants",
                        "jungle07_helmet", "jungle07_chest", "jungle07_pants",
                        "jungle07_medic_helmet", "jungle07_medic_chest", "jungle07_medic_pants")
                .armor(TankFaction.US, ns, "fast_helmet")
                .armor(TankFaction.PMC, ns, "fast_helmet", "gorka3", "kevlar")
                .freeze();
    }

    private static Tables marbled() {
        String ns = "marbledsarsenal";
        // Military sets lock via ArmorSets. Juggernaut, riot, SWAT, hazmat, ghillie, UN and gas masks
        // are left out: not line infantry kit.
        return new Builder()
                .armor(TankFaction.RU, ns,
                        "winter_military_armor_helmet", "winter_military_armor_chestplate",
                        "winter_military_armor_leggings", "winter_military_armor_boots",
                        "olive_combat_helmet", "olive_plate_carrier_light", "olive_plate_carrier_heavy")
                .armor(TankFaction.US, ns,
                        "desert_military_armor_helmet", "desert_military_armor_chestplate",
                        "desert_military_armor_leggings", "desert_military_armor_boots",
                        "combat_helmet", "olive_plate_carrier_light", "olive_plate_carrier_heavy")
                .armor(TankFaction.PMC, ns,
                        "combat_helmet", "black_plate_carrier_light", "black_plate_carrier_heavy")
                .freeze();
    }

    private static Tables brimm() {
        String ns = "brimm";
        // _h head, _p kneepads, _b boots, bare id the vest. Ukrainian kit goes to PMC. Police, SWAT/SOBR,
        // civilian, hazard, press and named character kits are left out.
        return new Builder()
                .armor(TankFaction.RU, ns,
                        "ratnik", "six_b_four_seven_dark_h", "ratnik_basic_p", "ratnik_b",
                        "ratnik_mobilized", "ratnik_mobilized_h", "ratnik_mobilized_p", "ratnik_mobilized_b",
                        "ratnik_veteran", "ratnik_veteran_h", "ratnik_veteran_p", "ratnik_veteran_b",
                        "ratnik_advance", "six_b_four_seven_h",
                        "defender", "defender_iii", "zch_h", "zabralo_h", "defender_p", "defender_mobilized_p",
                        "defender_b", "defender_mobilized_b", "tshfour_h", "tshfour_green_h")
                .armor(TankFaction.US, ns,
                        "us", "us_h", "us_p", "us_b",
                        "us_mobilized", "us_mobilized_h", "us_mobilized_p", "us_mobilized_b",
                        "us_veteran", "us_veteran_h", "us_veteran_p", "us_veteran_b",
                        "osprey", "osprey_h", "osprey_p", "osprey_b",
                        "infantry_h", "nato", "nato_h", "nato_ii", "marine")
                .armor(TankFaction.PMC, ns,
                        "pmc", "pmc_h", "generic_dark_tan_p", "generic_dark_tan_b",
                        "cqb_kit", "cqb_kit_h", "cqb_kit_p", "cqb_kit_b",
                        "ukrainian", "ukrainian_h", "ukrainian_p", "ukrainian_b",
                        "ukrainian_mobilized", "ukrainian_mobilized_h", "ukrainian_mobilized_p", "ukrainian_mobilized_b",
                        "ukrainian_veteran", "ukrainian_veteran_h", "ukrainian_veteran_p", "ukrainian_veteran_b",
                        "vietnamese_basic", "vietnamese_basic_h",
                        "assault", "assault_h", "guard", "base", "base_h", "base_p", "base_b",
                        "airframe_h", "gpnvg_h", "horse",
                        "bydlovka", "bydlovka_h", "bydlovka_p", "bydlovka_b")
                .freeze();
    }

    private static Tables fracturePoint() {
        // PackEngine registers Fracture Point gear under its own namespace. Uniforms, shoulder pads,
        // backpacks and balaclavas go in their Curios slots (CurioGear). Killa/Tagilla (named characters),
        // Beta 7, ghillies and the PMK-4 gas mask are left out. IZ and Shturmovik V2 carry a Russian flag.
        String ns = "packengine";
        String fp = "fracturepoint_";
        return new Builder()
                .armor(TankFaction.RU, ns, prefixed(fp,
                        "ratnik_helmet", "ratnik_chestplate", "ratnik_chestplate_variant", "ratnik_leggings",
                        "ratnik_boots", "ratnik_crew_helmet", "rys_t_olive_helmet", "rys_t_camo_helmet", "ru_helmet",
                        "shturmovik_ru_chestplate", "mashinegunner_ru_chestplate", "squad_lider_ru_chestplate",
                        "razvetchik_chestplate", "shturmovikv2_chestplate", "iz_helmet_desert", "iz_helmet_forest",
                        "iz_helmet_ops", "iz_helmet_snow", "iz_helmet_urban", "iz_chestplate_desert",
                        "iz_chestplate_forest", "iz_chestplate_ops", "iz_chestplate_snow", "iz_chestplate_urban",
                        "iz_leggings_desert", "iz_leggings_forest", "iz_leggings_ops", "iz_leggings_snow",
                        "iz_leggings_urban", "iz_boots_desert", "iz_boots_forest", "iz_boots_ops", "iz_boots_snow",
                        "iz_boots_urban", "iz_machine_gunner_helmet_desert", "iz_machine_gunner_helmet_forest",
                        "iz_machine_gunner_helmet_ops", "iz_machine_gunner_helmet_snow",
                        "iz_machine_gunner_helmet_urban", "iz_machine_gunner_chestplate_desert",
                        "iz_machine_gunner_chestplate_forest", "iz_machine_gunner_chestplate_ops",
                        "iz_machine_gunner_chestplate_snow", "iz_machine_gunner_chestplate_urban",
                        "fsb_soldier_helmet", "fsb_soldier_chestplate", "fsb_machine_gunner_helmet",
                        "fsb_machine_gunner_chestplate", "fsb_squad_leader_helmet", "fsb_squad_leader_chestplate",
                        "fsb_leggings", "fsb_boots",
                        "sso_soldier_helmet", "sso_soldier_chestplate", "sso_soldier_leggings",
                        "sso_machine_gunner_helmet", "sso_machine_gunner_chestplate", "sso_machine_gunner_leggings",
                        "sso_squad_leader_helmet", "sso_squad_leader_chestplate", "sso_squad_leader_leggings",
                        "sso_boots",
                        "ratnik_crew_vest", "ratnik_uniform", "ratnik_uniform_variant", "ratnik_crew_uniform",
                        "ratnik_crew_uniform_camo", "ratnik_backpack", "ratnik_6sh72", "ru_shoulderpads",
                        "shturmovik_ru_backpack", "squad_lider_ru_backpack", "iz_uniform_desert", "iz_uniform_forest",
                        "iz_uniform_ops", "iz_uniform_snow", "iz_uniform_urban", "iz_backpack_desert",
                        "iz_backpack_forest", "iz_backpack_ops", "iz_backpack_snow", "iz_backpack_urban",
                        "iz_balaclava", "fsb_uniform", "sso_uniform", "sso_shoulderpads", "sso_soldier_backpack",
                        "sso_machine_gunner_backpack",
                        "balaclava_eye_slit", "balaclava_eyes_mouth", "balaclava_open_face"))
                .armor(TankFaction.US, ns, prefixed(fp,
                        "nato_helmet", "nato_helmet_woodland",
                        "nato_shturmovik_chestplate", "nato_shturmovik_chestplate_woodland",
                        "nato_shturmovik2_chestplate", "nato_shturmovik2_chestplate_woodland",
                        "nato_mg_chestplate", "nato_mg_chestplate_woodland",
                        "nato_sqad_leader_helmet", "nato_sqad_leader_helmet_woodland",
                        "nato_sqad_leader_chestplate", "nato_sqad_leader_chestplate_woodland",
                        "nato_shoulderpads", "nato_shoulderpads_woodland",
                        "nato_sqad_leader_backpack", "nato_sqad_leader_backpack_woodland",
                        "balaclava_eye_slit", "balaclava_eyes_mouth", "balaclava_open_face"))
                .armor(TankFaction.PMC, ns, prefixed(fp,
                        "insurgency_commander_helmet", "insurgency_commander_chestplate",
                        "insurgency_commander_leggings", "insurgency_commander_boots",
                        "insurgency_shturmovik_helmet", "insurgency_shturmovik_chestplate",
                        "soviet_soldier_helmet", "soviet_soldier_chestplate", "soviet_officer_helmet",
                        "soviet_officer_chestplate", "soviet_leggings", "soviet_boots",
                        "nato_ukr_helmet", "nato_ukr_helmet_woodland", "nato_ukr_chestplate",
                        "nato_ukr_chestplate_woodland", "rys_t_black_helmet",
                        "insurgency_commander_uniform", "insurgency_commander_shoulderpads",
                        "insurgency_shturmovik_backpack", "soviet_uniform", "soviet_soldier_backpack",
                        "balaclava_eye_slit", "balaclava_eyes_mouth", "balaclava_open_face"))
                .freeze();
    }




    private static Tables ultima() {
        return new Builder()
                .cue(CueKind.IFV, "vbmr")
                .cue(CueKind.ANTI_AIR, "samp_t", "mamba")
                .cue(CueKind.ARTILLERY, "caesar", "vbmr_mepac")
                .cue(CueKind.CARRIER, "kerax")
                .freeze();
    }
}
