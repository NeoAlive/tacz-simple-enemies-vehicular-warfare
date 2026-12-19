package com.neoalive.tacz_sewv.crew;

/**
 * Authored crew exchanges. Each row is one conversation: a voice, the trigger that may start it,
 * then the exact clips in order. Clip numbers are the file suffix, starting at 1.
 *
 * <p>A talk plays one of these rows. It does not pick a fresh clip from each pool.
 */
final class CrewTalkBook {

    record Beat(String prefix, int clip) {}

    record Exchange(String voice, CrewRadio.Line trigger, Beat[] beats) {}

    static final Exchange[] ALL = {
            // US: spot, load, gunner up.
            us(CrewRadio.Line.TARGET_TANK, "target_tank_us", 22, "load_ap_us", 10, "gun_ready_us", 1),
            us(CrewRadio.Line.TARGET_TANK, "target_tank_us", 3, "load_ap_us", 10, "gun_ready_us", 24),
            us(CrewRadio.Line.TARGET_TANK, "target_tank_us", 7, "load_ap_us", 10, "gun_ready_us", 2),
            us(CrewRadio.Line.TARGET_TANK, "target_tank_us", 25, "load_ap_us", 10, "gun_ready_us", 30),
            us(CrewRadio.Line.TARGET_HELICOPTER, "target_helicopter_us", 2, "load_missile_us", 23, "gun_ready_us", 1),
            us(CrewRadio.Line.TARGET_HELICOPTER, "target_helicopter_us", 5, "load_missile_us", 5, "gun_ready_us", 24),
            us(CrewRadio.Line.TARGET_PLANE, "target_plane_us", 1, "load_missile_us", 23, "gun_ready_us", 2),
            us(CrewRadio.Line.TARGET_PLANE, "target_plane_us", 10, "load_missile_us", 5, "gun_ready_us", 1),
            us(CrewRadio.Line.TARGET_SHIP, "target_ship_us", 5, "load_he_us", 10, "gun_ready_us", 1),
            us(CrewRadio.Line.TARGET_SHIP, "target_ship_us", 6, "load_he_us", 22, "gun_ready_us", 24),
            us(CrewRadio.Line.TARGET_GENERIC, "target_generic_us", 3, "gun_ready_us", 1),
            us(CrewRadio.Line.TARGET_GENERIC, "target_generic_us", 13, "gun_ready_us", 24),
            us(CrewRadio.Line.TARGET_GENERIC, "target_generic_us", 23, "gun_ready_us", 2),

            us(CrewRadio.Line.VEHICLE_HIT, "vehicle_hit_us", 4, "vehicle_hit_us", 15),
            us(CrewRadio.Line.VEHICLE_HIT, "vehicle_hit_us", 11, "vehicle_hit_us", 15),
            us(CrewRadio.Line.DAMAGE_TRACK, "damage_track_us", 6, "damage_track_us", 10),
            us(CrewRadio.Line.DAMAGE_TRACK, "damage_track_us", 1, "damage_track_us", 17),
            us(CrewRadio.Line.DAMAGE_ENGINE, "damage_engine_us", 17, "damage_engine_us", 20),
            us(CrewRadio.Line.DAMAGE_ENGINE, "damage_engine_us", 14, "damage_engine_us", 15),
            us(CrewRadio.Line.DAMAGE_TURRET, "damage_turret_us", 2, "damage_turret_us", 12),
            us(CrewRadio.Line.DAMAGE_TURRET, "damage_turret_us", 29, "damage_turret_us", 21),
            us(CrewRadio.Line.TARGET_DESTROYED, "target_hit_us", 2, "target_destroyed_us", 4),
            us(CrewRadio.Line.TARGET_DESTROYED, "target_hit_us", 3, "target_destroyed_us", 8),
            us(CrewRadio.Line.TARGET_DESTROYED, "target_hit_us", 13, "target_destroyed_us", 19),
            us(CrewRadio.Line.CREW_DOWN, "crew_down_us", 3, "crew_command_us", 1),
            us(CrewRadio.Line.CREW_DOWN, "crew_down_us", 4, "crew_command_us", 6),
            us(CrewRadio.Line.CREW_DOWN, "crew_down_us", 10, "crew_down_us", 18),
            us(CrewRadio.Line.ENGINE_START, "engine_start_us", 8, "engine_start_us", 5),
            us(CrewRadio.Line.ENGINE_START, "engine_start_us", 23, "engine_start_us", 9),
            us(CrewRadio.Line.ENGINE_START, "engine_start_us", 3, "engine_start_us", 24),
            us(CrewRadio.Line.VEHICLE_IDLE, "vehicle_idle_us", 1, "vehicle_idle_us", 2),
            us(CrewRadio.Line.VEHICLE_IDLE, "vehicle_idle_us", 6, "vehicle_idle_us", 8),
            us(CrewRadio.Line.PLAN_ADVANCE, "order_dispatch_us", 11, "plan_advance_us", 3),
            us(CrewRadio.Line.PLAN_ADVANCE, "order_dispatch_us", 4, "plan_advance_us", 4),
            us(CrewRadio.Line.PLAN_ADVANCE, "order_dispatch_us", 9, "plan_advance_us", 21),
            us(CrewRadio.Line.PLAN_HOLD, "order_dispatch_us", 11, "plan_hold_us", 1),
            us(CrewRadio.Line.PLAN_HOLD, "order_dispatch_us", 4, "plan_hold_us", 3),
            us(CrewRadio.Line.PLAN_RETREAT, "order_dispatch_us", 11, "plan_retreat_us", 1),
            us(CrewRadio.Line.PLAN_RETREAT, "order_dispatch_us", 4, "plan_retreat_us", 2),
            us(CrewRadio.Line.PLAN_FLANK, "order_dispatch_us", 4, "plan_flank_us", 3),
            us(CrewRadio.Line.PLAN_FLANK, "order_dispatch_us", 11, "plan_flank_us", 5),
            us(CrewRadio.Line.DAMAGE_REPAIRED, "damage_repaired_us", 26, "engine_start_us", 9),
            us(CrewRadio.Line.DAMAGE_REPAIRED, "damage_repaired_us", 8, "gun_ready_us", 1),
            us(CrewRadio.Line.POP_SMOKE, "pop_smoke_us", 11, "vehicle_hit_us", 27),
            us(CrewRadio.Line.POP_SMOKE, "pop_smoke_us", 6, "vehicle_hit_us", 27),
            us(CrewRadio.Line.VEHICLE_LOW_HEALTH, "vehicle_low_health_us", 1, "vehicle_hit_us", 15),
            us(CrewRadio.Line.VEHICLE_CRITICAL, "vehicle_critical_us", 8, "vehicle_critical_us", 19),
            us(CrewRadio.Line.VEHICLE_CRITICAL, "vehicle_critical_us", 4, "vehicle_critical_us", 7),

            pmc(CrewRadio.Line.TARGET_TANK, "target_tank_pmc", 9, "load_ap_pmc", 12, "gun_ready_pmc", 17),
            pmc(CrewRadio.Line.TARGET_TANK, "target_tank_pmc", 14, "load_ap_pmc", 18, "gun_ready_pmc", 1),
            pmc(CrewRadio.Line.TARGET_SHIP, "target_ship_pmc", 5, "load_he_pmc", 2, "gun_ready_pmc", 17),
            pmc(CrewRadio.Line.TARGET_GENERIC, "target_generic_pmc", 14, "gun_ready_pmc", 1),
            pmc(CrewRadio.Line.TARGET_GENERIC, "target_generic_pmc", 16, "load_ap_pmc", 12, "gun_ready_pmc", 17),
            pmc(CrewRadio.Line.VEHICLE_HIT, "vehicle_hit_pmc", 3, "vehicle_hit_pmc", 10),
            pmc(CrewRadio.Line.VEHICLE_HIT, "vehicle_hit_pmc", 4, "vehicle_hit_pmc", 14),
            pmc(CrewRadio.Line.DAMAGE_TRACK, "damage_track_pmc", 11, "damage_track_pmc", 12),
            pmc(CrewRadio.Line.DAMAGE_TRACK, "damage_track_pmc", 7, "damage_track_pmc", 16),
            pmc(CrewRadio.Line.DAMAGE_ENGINE, "damage_engine_pmc", 1, "damage_engine_pmc", 4),
            pmc(CrewRadio.Line.DAMAGE_ENGINE, "damage_engine_pmc", 2, "vehicle_critical_pmc", 23),
            pmc(CrewRadio.Line.DAMAGE_TURRET, "damage_turret_pmc", 2, "damage_turret_pmc", 28),
            pmc(CrewRadio.Line.DAMAGE_TURRET, "damage_turret_pmc", 21, "damage_turret_pmc", 20),
            pmc(CrewRadio.Line.TARGET_DESTROYED, "target_hit_pmc", 9, "target_destroyed_pmc", 3),
            pmc(CrewRadio.Line.TARGET_DESTROYED, "target_hit_pmc", 5, "target_destroyed_pmc", 26),
            pmc(CrewRadio.Line.CREW_DOWN, "crew_down_pmc", 10, "crew_down_pmc", 23),
            pmc(CrewRadio.Line.CREW_DOWN, "crew_down_pmc", 17, "crew_down_pmc", 18),
            pmc(CrewRadio.Line.ENGINE_START, "engine_start_pmc", 5, "engine_start_pmc", 6),
            pmc(CrewRadio.Line.ENGINE_START, "engine_start_pmc", 18, "engine_start_pmc", 2),
            pmc(CrewRadio.Line.VEHICLE_IDLE, "vehicle_idle_pmc", 18, "vehicle_idle_pmc", 20),
            pmc(CrewRadio.Line.VEHICLE_IDLE, "vehicle_idle_pmc", 18, "vehicle_idle_pmc", 25),
            pmc(CrewRadio.Line.PLAN_ADVANCE, "order_dispatch_pmc", 1, "plan_advance_pmc", 2),
            pmc(CrewRadio.Line.PLAN_ADVANCE, "order_dispatch_pmc", 2, "plan_advance_pmc", 3),
            pmc(CrewRadio.Line.PLAN_RETREAT, "order_dispatch_pmc", 2, "plan_retreat_pmc", 1),
            pmc(CrewRadio.Line.DAMAGE_REPAIRED, "damage_repaired_pmc", 1, "engine_start_pmc", 2),
            pmc(CrewRadio.Line.DAMAGE_REPAIRED, "damage_repaired_pmc", 3, "gun_ready_pmc", 17),
            pmc(CrewRadio.Line.VEHICLE_LOW_HEALTH, "vehicle_low_health_pmc", 4, "vehicle_hit_pmc", 3),
            pmc(CrewRadio.Line.VEHICLE_CRITICAL, "vehicle_critical_pmc", 1, "vehicle_critical_pmc", 23),
            pmc(CrewRadio.Line.VEHICLE_CRITICAL, "vehicle_critical_pmc", 19, "vehicle_critical_pmc", 30),

            ru(CrewRadio.Line.TARGET_PLANE, "target_plane_ru", 1, "load_missile_ru", 11, "gun_ready_ru", 11),
            ru(CrewRadio.Line.TARGET_PLANE, "target_plane_ru", 5, "load_missile_ru", 3, "gun_ready_ru", 5),
            ru(CrewRadio.Line.TARGET_GENERIC, "target_generic_ru", 16, "load_ap_ru", 10, "gun_ready_ru", 5),
            ru(CrewRadio.Line.TARGET_GENERIC, "target_generic_ru", 19, "load_ap_ru", 17, "gun_ready_ru", 11),
            ru(CrewRadio.Line.TARGET_GENERIC, "target_generic_ru", 27, "load_he_ru", 6, "gun_ready_ru", 16),
            ru(CrewRadio.Line.VEHICLE_HIT, "vehicle_hit_ru", 23, "vehicle_hit_ru", 7),
            ru(CrewRadio.Line.DAMAGE_TRACK, "damage_track_ru", 28, "damage_track_ru", 5),
            ru(CrewRadio.Line.DAMAGE_TRACK, "damage_track_ru", 18, "damage_track_ru", 6),
            ru(CrewRadio.Line.DAMAGE_ENGINE, "damage_engine_ru", 1, "damage_engine_ru", 29),
            ru(CrewRadio.Line.DAMAGE_ENGINE, "damage_engine_ru", 19, "damage_engine_ru", 22),
            ru(CrewRadio.Line.DAMAGE_TURRET, "damage_turret_ru", 6, "damage_turret_ru", 17),
            ru(CrewRadio.Line.DAMAGE_TURRET, "damage_turret_ru", 7, "damage_turret_ru", 25),
            ru(CrewRadio.Line.TARGET_DESTROYED, "target_hit_ru", 6, "target_destroyed_ru", 15),
            ru(CrewRadio.Line.TARGET_DESTROYED, "target_hit_ru", 19, "target_destroyed_ru", 27),
            ru(CrewRadio.Line.CREW_DOWN, "crew_down_ru", 15, "crew_down_ru", 1),
            ru(CrewRadio.Line.ENGINE_START, "engine_start_ru", 6, "engine_start_ru", 13),
            ru(CrewRadio.Line.ENGINE_START, "engine_start_ru", 4, "engine_start_ru", 16),
            ru(CrewRadio.Line.PLAN_ADVANCE, "order_dispatch_ru", 2, "plan_advance_ru", 1),
            ru(CrewRadio.Line.PLAN_ADVANCE, "order_dispatch_ru", 6, "plan_advance_ru", 2),
            ru(CrewRadio.Line.DAMAGE_REPAIRED, "damage_repaired_ru", 16, "engine_start_ru", 13),
            ru(CrewRadio.Line.DAMAGE_REPAIRED, "damage_repaired_ru", 15, "gun_ready_ru", 15),
            ru(CrewRadio.Line.VEHICLE_CRITICAL, "vehicle_critical_ru", 10, "vehicle_critical_ru", 28),
            ru(CrewRadio.Line.VEHICLE_CRITICAL, "vehicle_critical_ru", 4, "vehicle_critical_ru", 27),
    };

    private CrewTalkBook() {}

    static Exchange[] of(String voice, CrewRadio.Line trigger) {
        int n = 0;
        for (Exchange e : ALL) {
            if (e.trigger == trigger && e.voice.equals(voice)) n++;
        }
        if (n == 0) return EMPTY;
        Exchange[] out = new Exchange[n];
        int i = 0;
        for (Exchange e : ALL) {
            if (e.trigger == trigger && e.voice.equals(voice)) out[i++] = e;
        }
        return out;
    }

    private static final Exchange[] EMPTY = new Exchange[0];

    private static Exchange us(CrewRadio.Line trigger, Object... beats) {
        return exchange("us", trigger, beats);
    }

    private static Exchange pmc(CrewRadio.Line trigger, Object... beats) {
        return exchange("pmc", trigger, beats);
    }

    private static Exchange ru(CrewRadio.Line trigger, Object... beats) {
        return exchange("ru", trigger, beats);
    }

    private static Exchange exchange(String voice, CrewRadio.Line trigger, Object... beats) {
        Beat[] out = new Beat[beats.length / 2];
        for (int i = 0; i < out.length; i++) {
            out[i] = new Beat((String) beats[i * 2], (Integer) beats[i * 2 + 1]);
        }
        return new Exchange(voice, trigger, out);
    }
}
