package com.neoalive.tacz_sewv.block;

import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;

import com.neoalive.tacz_sewv.init.ModBlockEntities;

/** Marker block entity so quarters/parking geo models can render via BER. */
public class FobDecorBlockEntity extends BlockEntity {

    /** Quarters bench mesh spills a bit past the block; parking/stockpile stay well inside. */
    private static final AABB RENDER_EXTENT = new AABB(-0.75, 0.0, -0.75, 1.75, 1.5, 1.75);

    public FobDecorBlockEntity(BlockPos pos, BlockState state) {
        super(ModBlockEntities.FOB_DECOR.get(), pos, state);
    }

    @Override
    public AABB getRenderBoundingBox() {
        return RENDER_EXTENT.move(worldPosition);
    }
}
