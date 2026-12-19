package com.neoalive.tacz_sewv.entity.ai.utility;

import java.util.LinkedHashMap;
import java.util.Map;

import com.google.gson.JsonElement;
import com.google.gson.JsonParser;
import net.minecraft.resources.ResourceLocation;

/**
 * Self-check for the utility scorer. Run with {@code ./gradlew selfCheck}.
 *
 * <p>What it protects: the weights file is a hundred numbers keyed by name, and a key that lands in
 * the wrong slot does not crash — it silently gives every crew in the game the wrong behaviour
 * forever. So this asserts the arithmetic and the key mapping, which is where a real bug hides.
 *
 * <p>Deliberately a plain {@code main} with {@code assert}: adding a test framework to a mod with no
 * test suite is a dependency for four assertions.
 */
public final class UtilityWeightsSelfCheck {

    public static void main(String[] args) {
        boolean assertionsOn = false;
        assert assertionsOn = true;
        if (!assertionsOn) throw new IllegalStateException("run with -ea, or this checks nothing");

        signalWeightsAreSummed();
        modsScaleTheirSignal();
        doctrineAxesAreNormalised();
        unknownKeysAreIgnoredNotFatal();
        laterFilesReplaceAnActionWholesale();
        additiveRowsKeepExistingWeights();
        shippedWeightsLoad();
        pairedActionsAreSymmetric();
        healthDecidesWhetherToFight();
        pressureShakesButDoesNotRout();
        suppressBeforeSearching();
        confidenceDoesNotSaturate();
        everyActionIsDispatchable();
        idleCrewsDoNotJustSit();
        investigateBeatsIdleFormation();
        emptyCrewsDisengage();
        outnumberedRampsToOneInThree();
        doctrinesMakeDistinctCrews();
        groupDoctrineSteersPlays();

        System.out.println("utility scorer self-check: OK");
    }

    private static void additiveRowsKeepExistingWeights() {
        var base = JsonParser.parseString("{\"attack\": {\"base\": 2}}");
        var addon = JsonParser.parseString("{\"merge\": \"add\", \"attack\": {\"base\": 7}, \"advance\": {\"base\": 3}}");
        var weights = UtilityWeights.parse(Map.of(new ResourceLocation("a", "base"), base,
                new ResourceLocation("z", "addon"), addon));
        double[] signals = zeroSignals();
        signals[Signal.BASE.ordinal()] = 1.0;
        assertClose(2.0, weights.score(Action.ATTACK, signals, Doctrine.NEUTRAL), "add cannot replace attack");
        assertClose(3.0, weights.score(Action.ADVANCE, signals, Doctrine.NEUTRAL), "add admits new action");
    }

    /** The commander's doctrine reaches the play scorer: aggression favours pursuit, preservation the withdrawal. */
    private static void groupDoctrineSteersPlays() {
        UtilityWeights w = UtilityWeights.parse(
                Map.of(new ResourceLocation("tacz_sewv", "weights"), shippedWeights()));
        double[] s = zeroSignals();
        s[Signal.BASE.ordinal()] = 1.0;
        s[Signal.ENEMY_VISIBLE.ordinal()] = 1.0;
        com.neoalive.tacz_sewv.entity.ai.command.PlayId pursuit = com.neoalive.tacz_sewv.entity.ai.command.PlayId.PURSUIT;
        com.neoalive.tacz_sewv.entity.ai.command.PlayId withdraw =
                com.neoalive.tacz_sewv.entity.ai.command.PlayId.FIGHTING_WITHDRAWAL;
        Doctrine bold = doctrineWith(Doctrine.Axis.AGGRESSION, 5);
        Doctrine careful = doctrineWith(Doctrine.Axis.PRESERVATION, 5);
        assert w.scorePlay(pursuit, s, bold) > w.scorePlay(pursuit, s, Doctrine.NEUTRAL) : "aggression does not favour pursuit";
        assert w.scorePlay(withdraw, s, careful) > w.scorePlay(withdraw, s, Doctrine.NEUTRAL)
                : "preservation does not favour the withdrawal";
    }

    /** One hull with three escort riflemen is half outnumbered, not fully; saturation is at 1:3. */
    private static void outnumberedRampsToOneInThree() {
        assertClose(0.0, DoctrineScenarios.outnumbered(1.0), "even fight");
        assertClose(0.0, DoctrineScenarios.outnumbered(2.0), "we outnumber them");
        assertClose(0.5, DoctrineScenarios.outnumbered(0.5), "one hull plus three riflemen");
        assertClose(1.0, DoctrineScenarios.outnumbered(1.0 / 3.0), "1:3 saturates");
        assertClose(1.0, DoctrineScenarios.outnumbered(0.1), "worse still saturates");
    }

    /**
     * The audit's finding, pinned: at the shipped weights a neutral crew FIGHTS an escorted hull when healthy and
     * breaks off when hurt, and the ledger makes recognisably different crews out of the same sample.
     */
    private static void doctrinesMakeDistinctCrews() {
        UtilityWeights w = UtilityWeights.parse(
                Map.of(new ResourceLocation("tacz_sewv", "weights"), shippedWeights()));
        Doctrine neutral = Doctrine.NEUTRAL;
        Doctrine blitz = Doctrine.ofAxes(new int[] {5, 0, 0, 5, 0, 0, 5, 5});
        Doctrine fortress = Doctrine.ofAxes(new int[] {-5, 5, 5, -5, 0, 0, 0, 0});
        Doctrine timid = Doctrine.ofAxes(new int[] {-5, 5, 5, 0, 0, 0, 0, -5});
        DoctrineScenarios.Scenario esc = DoctrineScenarios.Scenario.ESCORTED_DUEL;

        Action n = DoctrineScenarios.decide(w, neutral, esc).action();
        assert n != Action.RETREAT && n != Action.DEPLOY_SMOKE : "healthy neutral crew breaks off an even-ish fight: " + n;
        Action nh = DoctrineScenarios.decide(w, neutral, DoctrineScenarios.Scenario.HURT).action();
        assert nh == Action.RETREAT || nh == Action.DEPLOY_SMOKE : "hurt neutral crew keeps fighting: " + nh;
        assert DoctrineScenarios.decide(w, blitz, esc).action() == Action.ADVANCE : "blitz does not advance";
        assert DoctrineScenarios.decide(w, blitz, DoctrineScenarios.Scenario.HURT).action().needsTarget()
                && DoctrineScenarios.decide(w, blitz, DoctrineScenarios.Scenario.HURT).action() != Action.RETREAT
                : "blitz retreats at 30%";
        assert DoctrineScenarios.decide(w, fortress, DoctrineScenarios.Scenario.EVEN_DUEL).action() == Action.HOLD
                : "fortress does not hold an even fight";
        assert DoctrineScenarios.decide(w, timid, esc).action() == Action.RETREAT : "risk-averse crew stays in";
    }

    /**
     * A {@code mod} scales its signal's weight by {@code clamp(1 + k * axis)}: neutral is untouched, the axis moves it
     * both ways, the clamp holds, and a signal with no mod is never scaled.
     */
    private static void modsScaleTheirSignal() {
        JsonElement json = JsonParser.parseString("{\"attack\": {\"enemyVisible\": 10, \"lowHealth\": -20,"
                + " \"mod\": {\"enemyVisible\": {\"aggression\": 0.5}, \"lowHealth\": {\"riskTolerance\": 2.0}}}}");
        UtilityWeights weights = UtilityWeights.parse(Map.of(new ResourceLocation("tacz_sewv", "mods"), json));
        double[] seen = zeroSignals();
        seen[Signal.ENEMY_VISIBLE.ordinal()] = 1.0;
        assertClose(10.0, weights.score(Action.ATTACK, seen, Doctrine.NEUTRAL), "neutral leaves the weight alone");
        assertClose(15.0, weights.score(Action.ATTACK, seen, doctrineWith(Doctrine.Axis.AGGRESSION, 5)), "+axis scales up");
        assertClose(5.0, weights.score(Action.ATTACK, seen, doctrineWith(Doctrine.Axis.AGGRESSION, -5)), "-axis scales down");
        assertClose(10.0, weights.score(Action.ATTACK, seen, doctrineWith(Doctrine.Axis.RISK_TOLERANCE, 5)),
                "an axis with no mod on this signal does nothing");

        double[] hurt = zeroSignals();
        hurt[Signal.LOW_HEALTH.ordinal()] = 1.0;
        assertClose(-20.0 * UtilityWeights.MOD_MAX, weights.score(Action.ATTACK, hurt, doctrineWith(Doctrine.Axis.RISK_TOLERANCE, 5)),
                "factor clamps at MOD_MAX");
        assertClose(-20.0 * UtilityWeights.MOD_MIN, weights.score(Action.ATTACK, hurt, doctrineWith(Doctrine.Axis.RISK_TOLERANCE, -5)),
                "factor clamps at MOD_MIN");
    }

    /** A score is the plain sum of weight x signal over every named modifier. */
    private static void signalWeightsAreSummed() {
        UtilityWeights weights = parse("""
                { "attack": { "base": 10, "enemyVisible": 30, "lowHealth": -40 } }
                """);

        double[] signals = zeroSignals();
        signals[Signal.BASE.ordinal()] = 1.0;
        signals[Signal.ENEMY_VISIBLE.ordinal()] = 1.0;
        signals[Signal.LOW_HEALTH.ordinal()] = 0.5;

        // 10*1 + 30*1 + -40*0.5 = 20
        double score = weights.score(Action.ATTACK, signals, Doctrine.NEUTRAL);
        assertClose(20.0, score, "attack score");

        // An action nobody wrote weights for scores a flat zero rather than misreading someone
        // else's row — the check that the per-action arrays are actually separate.
        assertClose(0.0, weights.score(Action.RETREAT, signals, Doctrine.NEUTRAL), "unwritten action");
    }

    /**
     * A doctrine axis is a modifier key like any other, and it arrives normalised: a weight is
     * "points at FULL doctrine", so a +5 axis contributes the whole weight and +1 contributes a
     * fifth of it. Getting this wrong scales every doctrine effect by five.
     */
    private static void doctrineAxesAreNormalised() {
        UtilityWeights weights = parse("""
                { "retreat": { "preservation": 25 } }
                """);
        double[] signals = zeroSignals();

        assertClose(0.0, weights.score(Action.RETREAT, signals, Doctrine.NEUTRAL), "neutral doctrine");

        // Doctrine has no public constructor by design, so drive it through the real config-free
        // path: NEUTRAL is all-zero, and a full-scale axis is what the weight is calibrated to.
        Doctrine maxPreservation = doctrineWith(Doctrine.Axis.PRESERVATION, Doctrine.AXIS_LIMIT);
        assertClose(25.0, weights.score(Action.RETREAT, signals, maxPreservation), "full preservation");

        Doctrine minPreservation = doctrineWith(Doctrine.Axis.PRESERVATION, -Doctrine.AXIS_LIMIT);
        assertClose(-25.0, weights.score(Action.RETREAT, signals, minPreservation), "negative preservation");
    }

    /** A datapack typo must cost one modifier, never the whole AI. */
    private static void unknownKeysAreIgnoredNotFatal() {
        UtilityWeights weights = parse("""
                { "attack": { "base": 7, "notARealSignal": 999 },
                  "notARealAction": { "base": 999 } }
                """);
        double[] signals = zeroSignals();
        signals[Signal.BASE.ordinal()] = 1.0;
        assertClose(7.0, weights.score(Action.ATTACK, signals, Doctrine.NEUTRAL), "typo tolerated");
    }

    /**
     * A pack that names an action gets exactly the action it wrote — its numbers must not be
     * layered on top of ours, or a pack "lowering" a weight would inherit whatever it omitted.
     */
    private static void laterFilesReplaceAnActionWholesale() {
        Map<ResourceLocation, JsonElement> files = new LinkedHashMap<>();
        files.put(new ResourceLocation("tacz_sewv", "weights"),
                JsonParser.parseString("{ \"attack\": { \"base\": 10, \"enemyVisible\": 30 } }"));
        files.put(new ResourceLocation("zzpack", "weights"),
                JsonParser.parseString("{ \"attack\": { \"base\": 1 } }"));

        UtilityWeights weights = UtilityWeights.parse(files);
        double[] signals = zeroSignals();
        signals[Signal.BASE.ordinal()] = 1.0;
        signals[Signal.ENEMY_VISIBLE.ordinal()] = 1.0;

        // 1, not 31: the override dropped enemyVisible with the rest of the row.
        assertClose(1.0, weights.score(Action.ATTACK, signals, Doctrine.NEUTRAL), "wholesale override");
    }

    /**
     * The shipped weights file parses, and every action in the enum has a row in it. An action with
     * no weights scores a flat zero everywhere and can only ever win by accident.
     */
    private static void shippedWeightsLoad() {
        UtilityWeights weights = UtilityWeights.parse(
                Map.of(new ResourceLocation("tacz_sewv", "weights"), shippedWeights()));

        double[] loud = zeroSignals();
        java.util.Arrays.fill(loud, 1.0);
        for (Action action : Action.VALUES) {
            double score = weights.score(action, loud, Doctrine.NEUTRAL);
            assert score != 0.0 : "shipped weights have no row for action '" + action.key + "'";
        }
    }

    /**
     * The two flanks must score identically on the shipped weights.
     *
     * <p>Which way a crew goes round is decided by entity-id parity so a platoon splits both ways.
     * If one flank's weight row drifts from the other's — a modifier added to one and forgotten on
     * the other — that split silently becomes "everyone goes right", and nothing about it looks
     * wrong in game. This caught exactly that during development.
     */
    private static void pairedActionsAreSymmetric() {
        UtilityWeights weights = UtilityWeights.parse(
                Map.of(new ResourceLocation("tacz_sewv", "weights"), shippedWeights()));

        for (Action[] pair : MIRRORED_ACTIONS) {
            assert weights.sameMods(pair[0], pair[1]) : pair[0].key + "/" + pair[1].key + " have different mod blocks";
            // Walk one signal at a time rather than testing an all-ones sample: a difference in two
            // modifiers that happens to cancel out would slip past a single combined total.
            for (Signal signal : Signal.VALUES) {
                double[] one = zeroSignals();
                one[signal.ordinal()] = 1.0;
                double a = weights.score(pair[0], one, Doctrine.NEUTRAL);
                double b = weights.score(pair[1], one, Doctrine.NEUTRAL);
                assert Math.abs(a - b) < 1.0E-9 : pair[0].key + "/" + pair[1].key
                        + " differ on '" + signal.key + "': " + a + " vs " + b;
            }
            for (Doctrine.Axis axis : Doctrine.Axis.VALUES) {
                Doctrine full = doctrineWith(axis, Doctrine.AXIS_LIMIT);
                double[] none = zeroSignals();
                double a = weights.score(pair[0], none, full);
                double b = weights.score(pair[1], none, full);
                assert Math.abs(a - b) < 1.0E-9 : pair[0].key + "/" + pair[1].key
                        + " differ on axis '" + axis.key + "'";
            }
        }
    }

    /**
     * Actions that are the same behaviour in opposite directions, and must therefore score
     * identically — the direction is chosen by entity-id parity, not by the weights.
     *
     * <p>Add any future mirrored pair here. A tiny asymmetry between two of these looks perfectly
     * valid in the file and silently biases every crew in the game one way.
     */
    private static final Action[][] MIRRORED_ACTIONS = {
            {Action.FLANK_LEFT, Action.FLANK_RIGHT},
    };

    /**
     * Confidence must stay a gradient rather than pinning at its maximum.
     *
     * <p>The first version handed an undamaged hull +30 for being undamaged and pinned live crews
     * at 100, at which point it had stopped telling the scorer anything. So: an unremarkable crew
     * sits at the neutral 50, a supported one is above it but not maxed, and a losing one is well
     * below without bottoming out either.
     */
    private static void confidenceDoesNotSaturate() {
        UtilityWeights weights = UtilityWeights.parse(
                Map.of(new ResourceLocation("tacz_sewv", "weights"), shippedWeights()));

        double quiet = Confidence.evaluate(zeroSignals(), Doctrine.NEUTRAL, weights);
        assertClose(Confidence.NEUTRAL, quiet, "an unremarkable crew is neutral");

        double[] winning = zeroSignals();
        winning[Signal.ALLIES_NEARBY.ordinal()] = 1.0;
        double high = Confidence.evaluate(winning, Doctrine.NEUTRAL, weights);
        assert high > Confidence.NEUTRAL && high < 100.0
                : "a supported crew should be confident but not maxed, was " + high;

        double[] losing = zeroSignals();
        losing[Signal.LOW_HEALTH.ordinal()] = 0.6;
        losing[Signal.OUTNUMBERED.ordinal()] = 0.5;
        losing[Signal.RECENTLY_HIT.ordinal()] = 1.0;
        double low = Confidence.evaluate(losing, Doctrine.NEUTRAL, weights);
        assert low < Confidence.NEUTRAL && low > 0.0
                : "a losing crew should be shaken but not bottomed out, was " + low;
    }

    /**
     * Every action must be reachable by exactly one of the two dispatches.
     *
     * <p>{@code needsTarget} is what splits the enum into the combat set and the out-of-contact
     * set, and the drive goal has a switch for each. An action on the wrong side of that split
     * would win a vote and then find no case to execute it — the parked-statue bug.
     */
    private static void everyActionIsDispatchable() {
        int combat = 0;
        int standDown = 0;
        for (Action action : Action.VALUES) {
            if (action.needsTarget()) combat++;
            else standDown++;
        }
        assert combat > 0 && standDown > 0
                : "both dispatches must have actions: combat=" + combat + " standDown=" + standDown;
        assert !Action.HOLD.needsTarget() : "HOLD is the always-feasible fallback and must not need a target";
    }

    /**
     * The one behaviour the shipped weights must actually produce: a healthy crew fights, and a
     * badly hurt one breaks off.
     *
     * <p>This is what the hand-written doctrine did with a hard {@code health < 0.25} threshold, and
     * the whole point of the utility layer is that the same behaviour now falls out of the numbers.
     * If a weights edit inverts it, every vehicle in the game either suicides or refuses to fight —
     * so it is worth one assertion even though tuning is otherwise nobody's business but the
     * datapack's.
     */
    private static void healthDecidesWhetherToFight() {
        UtilityWeights weights = UtilityWeights.parse(
                Map.of(new ResourceLocation("tacz_sewv", "weights"), shippedWeights()));

        double healthyAttack = weights.score(Action.ATTACK, engagement(1.0), Doctrine.NEUTRAL);
        double healthyRetreat = weights.score(Action.RETREAT, engagement(1.0), Doctrine.NEUTRAL);
        assert healthyAttack > healthyRetreat
                : "a healthy crew must fight: attack=" + healthyAttack + " retreat=" + healthyRetreat;

        double hurtAttack = weights.score(Action.ATTACK, engagement(0.15), Doctrine.NEUTRAL);
        double hurtRetreat = weights.score(Action.RETREAT, engagement(0.15), Doctrine.NEUTRAL);
        assert hurtRetreat > hurtAttack
                : "a badly hurt crew must break off: attack=" + hurtAttack + " retreat=" + hurtRetreat;
    }

    /**
     * Incoming fire ({@code underFire}) must not rout a healthy crew (a tank that runs from rifle
     * fire is useless), but must tip a damaged one under heavy fire into smoke or breaking contact.
     * It is a confidence penalty like any other, never a floor or a ceiling.
     */
    private static void pressureShakesButDoesNotRout() {
        UtilityWeights weights = UtilityWeights.parse(
                Map.of(new ResourceLocation("tacz_sewv", "weights"), shippedWeights()));

        double[] healthyUnderFire = engagement(1.0);
        healthyUnderFire[Signal.UNDER_FIRE.ordinal()] = 0.6;
        double attack = weights.score(Action.ATTACK, healthyUnderFire, Doctrine.NEUTRAL);
        double retreat = weights.score(Action.RETREAT, healthyUnderFire, Doctrine.NEUTRAL);
        assert attack > retreat
                : "a healthy crew under fire must keep fighting: attack=" + attack + " retreat=" + retreat;

        double[] hurtUnderFire = engagement(0.4);
        hurtUnderFire[Signal.UNDER_FIRE.ordinal()] = 1.0;
        hurtUnderFire[Signal.SMOKE_READY.ordinal()] = 1.0;
        double hurtAttack = weights.score(Action.ATTACK, hurtUnderFire, Doctrine.NEUTRAL);
        double breakOff = Math.max(weights.score(Action.RETREAT, hurtUnderFire, Doctrine.NEUTRAL),
                weights.score(Action.DEPLOY_SMOKE, hurtUnderFire, Doctrine.NEUTRAL));
        assert breakOff > hurtAttack
                : "a damaged crew under heavy fire must smoke or break off: attack=" + hurtAttack
                        + " breakOff=" + breakOff;

        double[] pressed = zeroSignals();
        pressed[Signal.UNDER_FIRE.ordinal()] = 1.0;
        double conf = Confidence.evaluate(pressed, Doctrine.NEUTRAL, weights);
        assert conf < Confidence.NEUTRAL && conf > 0.0
                : "fire alone should shake a crew, not bottom it out, was " + conf;
    }

    /**
     * Just after a target breaks contact, a crew with a machine gun rakes the spot before it goes
     * looking (Steve's Army's last-known suppression), but a dry gun goes home instead of firing.
     * SUPPRESS must sit in the stand-down set: by construction the target is gone.
     */
    private static void suppressBeforeSearching() {
        assert !Action.SUPPRESS.needsTarget() : "SUPPRESS runs with the target gone";
        UtilityWeights weights = UtilityWeights.parse(
                Map.of(new ResourceLocation("tacz_sewv", "weights"), shippedWeights()));

        double[] lost = zeroSignals();
        lost[Signal.BASE.ordinal()] = 1.0;
        lost[Signal.LOST_CONTACT.ordinal()] = 1.0;
        double suppress = weights.score(Action.SUPPRESS, lost, Doctrine.NEUTRAL);
        double search = weights.score(Action.SEARCH_LAST_KNOWN, lost, Doctrine.NEUTRAL);
        assert suppress > search : "rake the spot before going to look: suppress=" + suppress + " search=" + search;

        lost[Signal.LOW_AMMO.ordinal()] = 1.0;
        double drySuppress = weights.score(Action.SUPPRESS, lost, Doctrine.NEUTRAL);
        double regroup = weights.score(Action.REGROUP, lost, Doctrine.NEUTRAL);
        assert regroup > drySuppress : "a dry gun does not empty itself into a bush: suppress=" + drySuppress
                + " regroup=" + regroup;
    }

    /** A crew in contact on its preferred ring at the given health, with everything else neutral. */
    private static double[] engagement(double health) {
        double[] s = zeroSignals();
        s[Signal.BASE.ordinal()] = 1.0;
        s[Signal.ENEMY_VISIBLE.ordinal()] = 1.0;
        s[Signal.ENEMY_ARMOR.ordinal()] = 1.0;
        s[Signal.OPEN.ordinal()] = 1.0;
        // The same ramps TacticalBrain.sample derives from Facts: low health builds from half a
        // tank downwards, and confidence tracks it.
        s[Signal.LOW_HEALTH.ordinal()] = Math.max(0.0, Math.min(1.0, 1.0 - health / 0.5));
        s[Signal.CONFIDENCE.ordinal()] = Math.max(-1.0, Math.min(1.0, (health - 0.5) * 1.2));
        return s;
    }

    /**
     * Out of contact and off the leash, a crew must prefer to get on with something over parking.
     *
     * <p>The reported symptom of the first build was crews selecting {@code hold} whenever no enemy
     * was about, which reads as a battlefield full of statues. {@code patrol} is the action that
     * means "work the standing destination", so it has to out-score {@code hold} in the plain quiet
     * case or the out-of-contact set does nothing.
     */
    private static void idleCrewsDoNotJustSit() {
        UtilityWeights weights = UtilityWeights.parse(
                Map.of(new ResourceLocation("tacz_sewv", "weights"), shippedWeights()));

        double[] quiet = zeroSignals();
        quiet[Signal.BASE.ordinal()] = 1.0;
        quiet[Signal.OPEN.ordinal()] = 1.0;

        double idleHold = weights.score(Action.IDLE_HOLD, quiet, Doctrine.NEUTRAL);
        double hold = weights.score(Action.HOLD, quiet, Doctrine.NEUTRAL);
        assert idleHold > hold
                : "an idle crew should form up, not park: idleHold=" + idleHold + " hold=" + hold;

        double[] expired = zeroSignals();
        expired[Signal.BASE.ordinal()] = 1.0;
        expired[Signal.OPEN.ordinal()] = 1.0;
        expired[Signal.IDLE_HOLD_EXPIRED.ordinal()] = 1.0;
        expired[Signal.ALONE.ordinal()] = 1.0;
        double idleTravel = weights.score(Action.IDLE_TRAVEL, expired, Doctrine.NEUTRAL);
        double holdAfter = weights.score(Action.IDLE_HOLD, expired, Doctrine.NEUTRAL);
        assert idleTravel > holdAfter
                : "expired hold should prefer travel: travel=" + idleTravel + " hold=" + holdAfter;

        double[] oversize = zeroSignals();
        oversize[Signal.BASE.ordinal()] = 1.0;
        oversize[Signal.OPEN.ordinal()] = 1.0;
        oversize[Signal.IDLE_GROUP_OVERSIZE.ordinal()] = 1.0;
        double travelOver = weights.score(Action.IDLE_TRAVEL, oversize, Doctrine.NEUTRAL);
        double holdOver = weights.score(Action.IDLE_HOLD, oversize, Doctrine.NEUTRAL);
        assert travelOver > holdOver
                : "oversize group should prefer travel: travel=" + travelOver + " hold=" + holdOver;

        // A crew the coordinator put in a march: every signal the march raises, and travel must beat each
        // out-of-contact action it could otherwise drift into.
        double[] marching = zeroSignals();
        marching[Signal.BASE.ordinal()] = 1.0;
        marching[Signal.OPEN.ordinal()] = 1.0;
        marching[Signal.IDLE_TRAVEL_ACTIVE.ordinal()] = 1.0;
        marching[Signal.IDLE_HOLD_EXPIRED.ordinal()] = 1.0;
        marching[Signal.TASKED_IDLE_TRAVEL.ordinal()] = 1.0;
        marching[Signal.IDLE_GROUP_SIZE.ordinal()] = 1.0;
        double travelMarching = weights.score(Action.IDLE_TRAVEL, marching, Doctrine.NEUTRAL);
        for (Action rival : new Action[] {Action.PATROL, Action.HOLD}) {
            double r = weights.score(rival, marching, Doctrine.NEUTRAL);
            assert travelMarching > r + 30.0
                    : "a marching crew must keep marching: idleTravel=" + travelMarching + " " + rival + "=" + r;
        }
    }

    /**
     * A live investigate cue must outrank formation idle on the scoreboard (belt-and-suspenders
     * for {@code TacticalBrain} making IDLE_* infeasible while {@code outerSpotFresh} /
     * {@code hasFreshContact}).
     *
     * <p>Engine-strength distantContact (0.35) is the hard case that previously lost to IDLE_HOLD
     * hysteresis — SEARCH with lostContact must still win the weight sum once idle is gated off.
     */
    private static void investigateBeatsIdleFormation() {
        UtilityWeights weights = UtilityWeights.parse(
                Map.of(new ResourceLocation("tacz_sewv", "weights"), shippedWeights()));

        double[] cue = zeroSignals();
        cue[Signal.BASE.ordinal()] = 1.0;
        cue[Signal.OPEN.ordinal()] = 1.0;
        cue[Signal.LOST_CONTACT.ordinal()] = 1.0;
        cue[Signal.DISTANT_CONTACT.ordinal()] = 0.35; // engine strength
        cue[Signal.IDLE_GROUP_SIZE.ordinal()] = 1.0;  // worst-case group boost on idleHold

        double search = weights.score(Action.SEARCH_LAST_KNOWN, cue, Doctrine.NEUTRAL);
        double idleHold = weights.score(Action.IDLE_HOLD, cue, Doctrine.NEUTRAL);
        double idleTravel = weights.score(Action.IDLE_TRAVEL, cue, Doctrine.NEUTRAL);
        assert search > idleHold
                : "search must beat idleHold on engine cue: search=" + search + " idleHold=" + idleHold;
        assert search > idleTravel
                : "search must beat idleTravel on engine cue: search=" + search
                + " idleTravel=" + idleTravel;
        assert idleHold < 0.0 || idleHold < search - 10.0
                : "idleHold should be crushed by lost/distant negatives: idleHold=" + idleHold;
    }

    /**
     * A crew that has shot itself dry must stop behaving like a gun.
     *
     * <p>There is no rearm in the game, so the answer is to break off or fall back on friends —
     * either beats sitting in the open with an empty rack, which is what an untouched attack score
     * would have it do.
     */
    private static void emptyCrewsDisengage() {
        UtilityWeights weights = UtilityWeights.parse(
                Map.of(new ResourceLocation("tacz_sewv", "weights"), shippedWeights()));

        double[] dry = zeroSignals();
        dry[Signal.BASE.ordinal()] = 1.0;
        dry[Signal.ENEMY_VISIBLE.ordinal()] = 1.0;
        dry[Signal.ENEMY_ARMOR.ordinal()] = 1.0;
        dry[Signal.OPEN.ordinal()] = 1.0;
        dry[Signal.LOW_AMMO.ordinal()] = 1.0;

        double attack = weights.score(Action.ATTACK, dry, Doctrine.NEUTRAL);
        double retreat = weights.score(Action.RETREAT, dry, Doctrine.NEUTRAL);
        assert retreat > attack
                : "an empty crew should break off: attack=" + attack + " retreat=" + retreat;
    }

    // ---- helpers ----

    private static JsonElement shippedWeights() {
        try (var in = UtilityWeightsSelfCheck.class.getResourceAsStream(
                "/data/tacz_sewv/sewv/ai/weights.json")) {
            if (in == null) throw new AssertionError("shipped weights.json is not on the classpath");
            return JsonParser.parseReader(new java.io.InputStreamReader(in));
        } catch (java.io.IOException e) {
            throw new AssertionError("shipped weights.json unreadable", e);
        }
    }

    private static UtilityWeights parse(String json) {
        return UtilityWeights.parse(Map.of(
                new ResourceLocation("tacz_sewv", "weights"), JsonParser.parseString(json)));
    }

    private static double[] zeroSignals() {
        return new double[Signal.VALUES.length];
    }

    /**
     * A doctrine with one axis at a chosen value. Built through the config-free path so the check
     * needs no Forge config baked: the presets are null until a server starts, and this only ever
     * needs a hand-made one.
     */
    private static Doctrine doctrineWith(Doctrine.Axis axis, int value) {
        int[] axes = new int[Doctrine.Axis.VALUES.length];
        axes[axis.ordinal()] = value;
        return Doctrine.ofAxes(axes);
    }

    private static void assertClose(double expected, double actual, String what) {
        assert Math.abs(expected - actual) < 1.0E-9
                : what + ": expected " + expected + " but was " + actual;
    }

    private UtilityWeightsSelfCheck() {}
}
