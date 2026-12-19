package com.neoalive.tacz_sewv.crew;

/** Pins crew-talk cooldown and authored-exchange rules. Run with {@code ./gradlew selfCheckTalk}. */
public final class CrewTalkSelfCheck {

    public static void main(String[] args) {
        cooldownFloorAndTriple();
        authoredExchanges();
        noTalkOnCockpitOrAck();
        System.out.println("crew talk self-check: OK");
    }

    private static void cooldownFloorAndTriple() {
        check(CrewTalk.cooldownTicks(CrewRadio.Line.ORDER_DISPATCH) == 400,
                "3 s line cooldown becomes the 20 s talk floor");
        check(CrewTalk.cooldownTicks(CrewRadio.Line.VEHICLE_HIT) == 400,
                "hit talk stays on the 20 s floor");
        check(CrewTalk.cooldownTicks(CrewRadio.Line.VEHICLE_IDLE) == 1800,
                "idle talk is 3x the 30 s idle cooldown");
        check(CrewTalk.cooldownTicks(CrewRadio.Line.TARGET_TANK) == 400,
                "tank call talk uses the 20 s floor");
        for (CrewRadio.Line line : CrewRadio.Line.values()) {
            int talk = CrewTalk.cooldownTicks(line);
            check(talk >= CrewTalk.FLOOR_TICKS, line + " talk cooldown below 20 s");
            check(talk >= line.cooldown * 3, line + " talk cooldown under 3x");
        }
    }

    private static void authoredExchanges() {
        check(CrewTalkBook.ALL.length >= 40, "book should hold the authored conversations");
        for (CrewTalkBook.Exchange exchange : CrewTalkBook.ALL) {
            CrewTalkBook.Beat[] beats = exchange.beats();
            check(beats.length >= 2, exchange.trigger() + " needs at least two clips");
            check(exchange.voice().equals("us") || exchange.voice().equals("pmc") || exchange.voice().equals("ru"),
                    "unexpected talk voice " + exchange.voice());
            for (CrewTalkBook.Beat beat : beats) {
                check(beat.clip() >= 1, exchange.trigger() + " clip number starts at 1");
                check(beat.prefix().endsWith("_" + exchange.voice()) || beat.prefix().contains("_" + exchange.voice()),
                        beat.prefix() + " does not belong to " + exchange.voice());
            }
        }
        CrewTalkBook.Exchange[] tank = CrewTalkBook.of("us", CrewRadio.Line.TARGET_TANK);
        check(tank.length >= 2, "US tank trigger needs more than one authored conversation");
        check(tank[0].beats()[0].prefix().equals("target_tank_us") && tank[0].beats()[0].clip() == 22,
                "first US tank conversation opens on Tank, front");
        check(tank[0].beats()[1].prefix().equals("load_ap_us") && tank[0].beats()[1].clip() == 10,
                "first US tank conversation loads sabot");
        check(tank[0].beats()[2].prefix().equals("gun_ready_us") && tank[0].beats()[2].clip() == 1,
                "first US tank conversation ends on Gunner ready");
        check(CrewTalkBook.of("pmc_de", CrewRadio.Line.TARGET_TANK).length == 0,
                "a voice with no authored talk stays on the single line");
        check(CrewTalkBook.of("us", CrewRadio.Line.WARN_MISSILE).length == 0,
                "cockpit warnings stay single clips");
    }

    private static void noTalkOnCockpitOrAck() {
        for (CrewRadio.Line line : CrewRadio.Line.values()) {
            if (line.name().startsWith("WARN_")
                    || line == CrewRadio.Line.SUPPORT_ACK_AIR
                    || line == CrewRadio.Line.SUPPORT_ACK_MORTAR
                    || line == CrewRadio.Line.VEHICLE_BAIL) {
                check(CrewTalkBook.of("us", line).length == 0, line + " must stay a single clip");
                check(CrewTalkBook.of("pmc", line).length == 0, line + " must stay a single clip");
                check(CrewTalkBook.of("ru", line).length == 0, line + " must stay a single clip");
            }
        }
    }

    private static void check(boolean ok, String what) {
        if (!ok) throw new AssertionError(what);
    }
}
