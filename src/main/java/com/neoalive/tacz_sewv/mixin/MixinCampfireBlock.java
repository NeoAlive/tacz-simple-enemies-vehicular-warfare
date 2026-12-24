package com.neoalive.tacz_sewv.mixin;

import net.minecraft.core.BlockPos;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.block.BaseEntityBlock;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.CampfireBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.EntityCollisionContext;
import net.minecraft.world.phys.shapes.VoxelShape;
import net.nekoyuni.SimpleEnemyMod.entity.unit.AbstractUnit;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;

/**
 * Units cannot step onto a lit campfire. Paths already go round it, but a man standing beside one was
 * shoved or drifted onto the logs, which are lower than his step height of 0.6.
 */
@Mixin(CampfireBlock.class)
public abstract class MixinCampfireBlock extends BaseEntityBlock {

    /** Above the step height, below the ray FobCamp casts over the fire. */
    @Unique
    private static final VoxelShape tacz_sewv$UNIT_SHAPE = Block.box(0.0, 0.0, 0.0, 16.0, 12.0, 16.0);

    private MixinCampfireBlock(Properties properties) {
        super(properties);
    }

    @Override
    public VoxelShape getCollisionShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext context) {
        if (context instanceof EntityCollisionContext c && c.getEntity() instanceof AbstractUnit
                && CampfireBlock.isLitCampfire(state)) {
            return tacz_sewv$UNIT_SHAPE;
        }
        return super.getCollisionShape(state, level, pos, context);
    }
}
