package com.neoalive.tacz_sewv.entity.ai.navigation;

import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.tags.TagKey;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.pathfinder.BlockPathTypes;

import com.neoalive.tacz_sewv.TaczSewv;

/** Block tags for mod blocks whose own path type is wrong for our units. Data only, so no mod is needed. */
public final class AiBlockRules {

    /**
     * What a hazard costs a unit, against {@code TrenchPathTypes.OPEN_GROUND_MALUS} (2) for plain ground.
     * Vanilla's 8 ran the search out of nodes on a field 12 blocks deep, so squads stopped short of it.
     */
    public static final float HAZARD_MALUS = 6.0F;

    /** Nested so {@link #onFoot} loads without the game registries, for the self-check. */
    public static final class Tags {
        /** Reads as passable but stops units and hulls (Spore's membrane lets only infected through). */
        public static final TagKey<Block> SOLID = tag("ai_solid");
        /** Hurts or holds a unit on foot that touches or stands on it. Hulls ignore it. */
        public static final TagKey<Block> HAZARD = tag("ai_hazard");

        private Tags() {}

        private static TagKey<Block> tag(String name) {
            return TagKey.create(Registries.BLOCK, new ResourceLocation(TaczSewv.MODID, name));
        }
    }

    private AiBlockRules() {}

    /**
     * Path type of a node for a unit on foot. A hazard costs, it never blocks: DAMAGE_OTHER is
     * impassable and would trap a squad on infested ground.
     */
    public static BlockPathTypes onFoot(BlockPathTypes current, boolean solid, boolean solidBelow, boolean hazard) {
        if (solid) return BlockPathTypes.BLOCKED;
        BlockPathTypes type = current == BlockPathTypes.OPEN && solidBelow ? BlockPathTypes.WALKABLE : current;
        return type == BlockPathTypes.WALKABLE && hazard ? BlockPathTypes.DANGER_OTHER : type;
    }
}
