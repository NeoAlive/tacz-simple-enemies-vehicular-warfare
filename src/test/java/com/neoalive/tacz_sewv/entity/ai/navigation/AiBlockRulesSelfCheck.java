package com.neoalive.tacz_sewv.entity.ai.navigation;

import net.minecraft.world.level.pathfinder.BlockPathTypes;

/** Self-check for how tagged mod blocks path on foot. Run via {@code ./gradlew selfCheckBlockRules}. */
public final class AiBlockRulesSelfCheck {

    public static void main(String[] args) {
        check(BlockPathTypes.OPEN, true, false, false, BlockPathTypes.BLOCKED, "a membrane blocks");
        check(BlockPathTypes.WALKABLE, true, false, true, BlockPathTypes.BLOCKED, "solid outranks hazard");
        check(BlockPathTypes.OPEN, false, true, false, BlockPathTypes.WALKABLE, "a membrane is a floor");
        check(BlockPathTypes.WALKABLE, false, false, true, BlockPathTypes.DANGER_OTHER, "a growth costs");
        check(BlockPathTypes.OPEN, false, false, true, BlockPathTypes.OPEN, "a growth over a drop stays open");
        check(BlockPathTypes.WATER, false, false, true, BlockPathTypes.WATER, "other types are left alone");
        check(BlockPathTypes.WALKABLE, false, false, false, BlockPathTypes.WALKABLE, "plain ground is unchanged");
        if (AiBlockRules.HAZARD_MALUS <= 2.0F) {
            throw new AssertionError("AiBlockRulesSelfCheck failed: a hazard must cost more than plain ground");
        }
        System.out.println("block rules self-check: OK");
    }

    private static void check(BlockPathTypes current, boolean solid, boolean below, boolean hazard,
                              BlockPathTypes want, String what) {
        BlockPathTypes got = AiBlockRules.onFoot(current, solid, below, hazard);
        if (got != want) throw new AssertionError("AiBlockRulesSelfCheck failed: " + what + ", got " + got);
    }
}
