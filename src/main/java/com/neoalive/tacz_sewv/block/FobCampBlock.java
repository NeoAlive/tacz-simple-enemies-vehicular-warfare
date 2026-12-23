package com.neoalive.tacz_sewv.block;

import net.minecraft.core.BlockPos;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.SoundType;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.material.MapColor;
import net.minecraft.world.level.pathfinder.PathComputationType;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.VoxelShape;

/** A campfire or a low slab. Placeable anywhere, used by PMCs stationed at a FOB. */
public class FobCampBlock extends Block {
    private static final VoxelShape FIRE = Block.box(0, 0, 0, 16, 7, 16);
    private static final VoxelShape SLAB = Block.box(0, 0, 0, 16, 8, 16);

    private final boolean fire;

    public FobCampBlock(boolean fire) {
        super(BlockBehaviour.Properties.of()
                .mapColor(MapColor.PODZOL)
                .strength(2.0F)
                .sound(SoundType.WOOD)
                .lightLevel(state -> fire ? 15 : 0)
                .noOcclusion());
        this.fire = fire;
    }

    @Override
    @SuppressWarnings("deprecation")
    public VoxelShape getShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext ctx) {
        return this.fire ? FIRE : SLAB;
    }

    /** Paths go round the fire and stand on top of the slab, as with a vanilla slab. */
    @Override
    @SuppressWarnings("deprecation")
    public boolean isPathfindable(BlockState state, BlockGetter level, BlockPos pos, PathComputationType type) {
        return false;
    }

    @Override
    public void animateTick(BlockState state, Level level, BlockPos pos, RandomSource random) {
        if (!this.fire) return;
        double x = pos.getX() + 0.5, z = pos.getZ() + 0.5;
        if (random.nextInt(10) == 0) {
            level.playLocalSound(x, pos.getY() + 0.5, z, SoundEvents.CAMPFIRE_CRACKLE, SoundSource.BLOCKS,
                    0.5F + random.nextFloat(), random.nextFloat() * 0.7F + 0.6F, false);
        }
        level.addParticle(ParticleTypes.CAMPFIRE_COSY_SMOKE, x + (random.nextDouble() - 0.5) * 0.4, pos.getY() + 0.8,
                z + (random.nextDouble() - 0.5) * 0.4, 0.0, 0.05, 0.0);
    }
}
