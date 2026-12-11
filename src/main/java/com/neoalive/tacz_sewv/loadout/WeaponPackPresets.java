package com.neoalive.tacz_sewv.loadout;

import java.util.ArrayList;
import java.util.Collections;
import java.util.EnumMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import com.neoalive.tacz_sewv.spawn.TankSpawner.TankFaction;

/**
 * Hardcoded TACZ gun pack to faction gun-id tables for the loadout editor presets, the weapons
 * counterpart of {@code VehiclePackPresets}, on the same lore: US = NATO plus US-aligned countries
 * (Japan, South Korea, Taiwan, Israel, Australia). RU = CSTO and China. PMC = Cold War guns, anything
 * cheap whatever its origin, Soviet bloc surplus, Chinese export clones, neutral and non-aligned makers.
 * Boutique and commercial guns, pre-1945 antiques, prototypes, custom kits and fictional guns are left
 * out (exclusion is "not listed"). Launchers and miniguns are listed by faction. Ids carry their
 * namespace, so one pack may span two (Classic RCCRP ships {@code ccrp} and {@code classicr}). Pure
 * data: the self-check runs headless.
 */
public final class WeaponPackPresets {

    public enum Pack {
        TACZ_DEFAULT("gui.tacz_sewv.loadout.preset.pack.tacz"),
        CLASSIC_RCCRP("gui.tacz_sewv.loadout.preset.pack.ccrp"),
        DAFFAS_ARSENAL("gui.tacz_sewv.loadout.preset.pack.daffas"),
        CONTINENTAL("gui.tacz_sewv.loadout.preset.pack.continental"),
        COLD_WAR("gui.tacz_sewv.loadout.preset.pack.cold_war"),
        SUFFUSE("gui.tacz_sewv.loadout.preset.pack.suffuse");

        public final String langKey;

        Pack(String langKey) {
            this.langKey = langKey;
        }
    }

    private static final Map<Pack, Map<TankFaction, List<String>>> TABLES = buildAll();

    private WeaponPackPresets() {}

    public static Map<TankFaction, List<String>> tables(Pack pack) {
        return TABLES.get(pack);
    }

    /** Unique curated ids across all factions for one pack. */
    public static Set<String> allIds(Pack pack) {
        Set<String> out = new LinkedHashSet<>();
        TABLES.get(pack).values().forEach(out::addAll);
        return out;
    }

    private static Map<Pack, Map<TankFaction, List<String>>> buildAll() {
        Map<Pack, Map<TankFaction, List<String>>> out = new EnumMap<>(Pack.class);
        out.put(Pack.TACZ_DEFAULT, taczDefault());
        out.put(Pack.CLASSIC_RCCRP, classicRccrp());
        out.put(Pack.DAFFAS_ARSENAL, daffas());
        out.put(Pack.CONTINENTAL, continental());
        out.put(Pack.COLD_WAR, coldWar());
        out.put(Pack.SUFFUSE, suffuse());
        return Collections.unmodifiableMap(out);
    }

    private static final class Builder {
        private final Map<TankFaction, List<String>> data = new EnumMap<>(TankFaction.class);

        Builder() {
            for (TankFaction f : TankFaction.values()) data.put(f, new ArrayList<>());
        }

        Builder put(TankFaction f, String ns, String... paths) {
            List<String> list = data.get(f);
            for (String path : paths) {
                String id = ns + ":" + path;
                if (!list.contains(id)) list.add(id);
            }
            return this;
        }

        Map<TankFaction, List<String>> freeze() {
            Map<TankFaction, List<String>> out = new EnumMap<>(TankFaction.class);
            data.forEach((f, list) -> out.put(f, List.copyOf(list)));
            return Collections.unmodifiableMap(out);
        }
    }

    private static Map<TankFaction, List<String>> taczDefault() {
        String ns = "tacz";
        return new Builder()
                .put(TankFaction.RU, ns, "ak12", "ak74m", "ak47", "rpk", "pkm", "svd", "qbz_191", "qbz_95", "type_81",
                        "rpg7")
                .put(TankFaction.US, ns, "m4a1", "m16a4", "mk18", "hk416d", "urgi", "scar_l", "scar_h", "scar_mk20",
                        "mcx_spear_lt", "g36k", "mk14", "spr15hb", "m249", "fn_evolys", "minigun", "m700", "mrad",
                        "m107", "m95", "ai_awp", "m870", "m1014", "hk_mp5a5", "hk_mp7a1", "ump45", "p90", "uzi",
                        "m9a4", "p320", "hk_mk23", "m320")
                .put(TankFaction.PMC, ns, "ak47", "sks_tactical", "rpk", "pkm", "rpg7", "m16a1", "fn_fal", "hk_g3",
                        "aug", "spas_12", "m870", "uzi", "tec_9", "glock_17", "m1911", "cz75", "b93r")
                .freeze();
    }

    /** ClassicR ids are the same in the TaCZ 1.1.8 RCCRP build and the 1.2.0 ClassicR build. */
    private static Map<TankFaction, List<String>> classicRccrp() {
        String cc = "ccrp";
        String cr = "classicr";
        return new Builder()
                .put(TankFaction.RU, cc, "a545", "ak103", "ak12_2014", "ak12m", "ak15m", "ak74", "ak74m", "km_ak74m",
                        "aks74u", "as_val", "vss", "sr_3m", "ots_14_2a", "rpk16", "rpk74m", "qbu_191", "qbz_191",
                        "type_95_longbow", "shield_ots33", "zenit_ak104", "zenit_ak105", "am17")
                .put(TankFaction.RU, cr, "ak12", "qbz191_renewed")
                .put(TankFaction.US, cc, "m4_cqbr", "m4_sopmod2_fsp", "camg_m4_sopmod2", "m4_urgi", "m4_urgi_10",
                        "hk416", "hk416c", "hk416a8", "hk417", "hk_g28", "hk_g28_patrol", "g95a1", "mk17", "sig277",
                        "m249_saw", "m27_iar", "mg36", "m110", "m110a3", "m39_emr", "mk13_mod5", "sr25", "m38_spr",
                        "mp5_sd", "mp5k", "mp5k_pdw", "apc_9k_pro_g", "x95r", "x95_smg", "f90", "f90_mbr", "uzi45",
                        "lmt_m203", "scar_sc", "hk416_sopmod", "hk433", "mk556", "cr300")
                .put(TankFaction.US, cr, "hk416_a5", "mk18_mod1", "ngsw_r_renewed", "spr_15", "scar_mk20", "m24_renewed",
                        "msr", "mrad", "m82a2", "mp7", "m92fs", "minigun", "udp_9")
                .put(TankFaction.PMC, cc, "akmn", "aks74u", "rpk_203", "type56b_akmsu", "m16a3", "m305a",
                        "type_97_gen2", "car_15", "m14_hbar", "hk21", "m231", "ro635", "aug_a3", "aug_a3_dmr",
                        "aug_hbar", "aug_para", "uzi45", "cslr_42a", "cslr_43a", "cslr_44")
                .put(TankFaction.PMC, cr, "m60", "b93r", "glock_18", "mp9", "mac10", "tec_9", "mgl_40mm", "udp_9")
                .freeze();
    }

    private static Map<TankFaction, List<String>> daffas() {
        String ns = "daffas_arsenal";
        return new Builder()
                .put(TankFaction.RU, ns, "ak47", "gerosa")
                .put(TankFaction.US, ns, "hk416", "hk416_sup", "hk417", "scarlalala", "scarhahaha", "g36", "g36c",
                        "g36c_commando", "mg338", "migraine3", "mp5k", "pego", "apacoba9", "apacoba9_sup", "hk45",
                        "hk45_sup", "p99_nohak", "nova", "nova6", "nova9")
                .put(TankFaction.PMC, ns, "ak47", "rpd", "sg550", "sg552", "ssg69", "ss1_v2", "ss1_v5", "spasi15",
                        "makten_single", "m79", "m79sohrt", "nova", "nova6", "nova9")
                .freeze();
    }

    private static Map<TankFaction, List<String>> continental() {
        String ns = "the_continental";
        return new Builder()
                .put(TankFaction.RU, ns, "pm", "apb", "9258", "qcw05")
                .put(TankFaction.US, ns, "m45a1", "mk23", "fn57", "p226", "p30l", "p99", "mp510", "ump40")
                .put(TankFaction.PMC, ns, "pm", "hipower", "g18d", "cslr44", "cslp12b")
                .freeze();
    }

    private static Map<TankFaction, List<String>> coldWar() {
        String ns = "rainforest";
        return new Builder()
                .put(TankFaction.RU, ns, "56")
                .put(TankFaction.US, ns, "at4", "m72", "l86a2", "hk_spg1")
                .put(TankFaction.PMC, ns, "fal", "famas", "frf2", "l85a1", "m60", "pm12s", "pm63", "rpd", "vz64",
                        "vz68", "m72", "rpdms")
                .freeze();
    }

    private static Map<TankFaction, List<String>> suffuse() {
        String ns = "suffuse";
        return new Builder()
                .put(TankFaction.RU, ns, "an94", "ash12", "aks74u", "pp19", "pkp", "svd", "dvl10", "ks23m", "qbz191",
                        "qbz192", "qbz951", "qbz951b", "qbu191", "qbu88", "qcq171", "qjb951", "qjb_201", "qjz171",
                        "type81_lmg", "qsz92g", "qlu11", "qlz87", "pf98a")
                .put(TankFaction.US, ns, "xm7", "mg338", "mk3", "l119a2", "l115a3", "axmc", "axsr", "aw50", "gm6",
                        "ump45", "usp45", "usp45_black", "m203", "m32a1", "rm277")
                .put(TankFaction.PMC, ns, "aks74u", "tt33", "np762", "famas", "spas12", "tec9", "m79", "aiyasinrpg", "cslr4", "qba221", "gepardpdw")
                .freeze();
    }
}
