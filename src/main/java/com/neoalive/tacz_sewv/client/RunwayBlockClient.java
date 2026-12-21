package com.neoalive.tacz_sewv.client;

import java.lang.ref.WeakReference;
import java.util.Map;
import java.util.WeakHashMap;

import net.minecraft.client.Minecraft;
import net.minecraft.client.resources.sounds.AbstractTickableSoundInstance;
import net.minecraft.client.resources.sounds.SoundInstance;
import net.minecraft.core.BlockPos;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;

import com.neoalive.tacz_sewv.block.RunwayBlockEntity;
import com.neoalive.tacz_sewv.init.ModSounds;

/**
 * Dish yaw for the runway marker. Baked by {@link FobBlockClient} ({@code Kind.RUNWAY}); this
 * only samples the spin while a cleared airport is cached. Driven from game time so the period
 * matches {@code sewv/runway_block.animation.json} (one turn every 7 s, negative Y) at any FPS.
 */
public final class RunwayBlockClient {

    /** Degrees per game tick: -360 over 7 s × 20 t/s. */
    private static final float SPIN_DEGREES_PER_TICK = -360.0F / (7.0F * 20.0F);

    private static final Map<RunwayBlockEntity, Motor> MOTORS = new WeakHashMap<>();

    private RunwayBlockClient() {
    }

    public static float spinAngleDeg(RunwayBlockEntity be, float partialTick) {
        if (!be.hasCachedAirport() || be.getLevel() == null) {
            return 0.0F;
        }
        float angle = (be.getLevel().getGameTime() + partialTick) * SPIN_DEGREES_PER_TICK;
        angle %= 360.0F;
        if (angle > 0.0F) {
            angle -= 360.0F;
        }
        return angle;
    }

    public static void tickSound(Level level, BlockPos pos, BlockState state, RunwayBlockEntity runway) {
        Minecraft mc = Minecraft.getInstance();
        if (!runway.hasCachedAirport() || mc.getCameraEntity() == null
                || pos.distToCenterSqr(mc.getCameraEntity().position()) > 256) return;
        Motor sound = MOTORS.get(runway);
        if (sound == null || sound.isStopped()
                || level.getGameTime() - sound.started >= 20 && !mc.getSoundManager().isActive(sound)) {
            sound = new Motor(runway, level.getGameTime());
            mc.getSoundManager().play(sound);
            MOTORS.put(runway, sound);
        }
    }

    private static final class Motor extends AbstractTickableSoundInstance {
        private final WeakReference<RunwayBlockEntity> runway;

        private final long started;

        Motor(RunwayBlockEntity runway, long started) {
            super(ModSounds.animation("runway_spin"), SoundSource.BLOCKS, SoundInstance.createUnseededRandom());
            this.runway = new WeakReference<>(runway);
            this.started = started;
            this.looping = true;
            this.volume = .65F;
            this.x = runway.getBlockPos().getX() + .5;
            this.y = runway.getBlockPos().getY() + 1.0;
            this.z = runway.getBlockPos().getZ() + .5;
        }

        @Override
        public void tick() {
            Minecraft mc = Minecraft.getInstance();
            RunwayBlockEntity source = this.runway.get();
            if (source == null || source.isRemoved() || source.getLevel() != mc.level || !source.hasCachedAirport()
                    || mc.getCameraEntity() == null
                    || source.getBlockPos().distToCenterSqr(mc.getCameraEntity().position()) > 400) stop();
        }
    }
}
