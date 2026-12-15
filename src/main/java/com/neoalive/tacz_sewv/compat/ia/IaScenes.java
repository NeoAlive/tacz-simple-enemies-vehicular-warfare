package com.neoalive.tacz_sewv.compat.ia;

import java.util.Map;
import java.util.function.Supplier;

import com.atsuishio.superbwarfare.entity.vehicle.base.VehicleEntity;
import com.kltyton.interactiveanimation.api.Bindings;
import com.kltyton.interactiveanimation.api.InteractiveScenes;
import com.kltyton.interactiveanimation.api.PlaybackOptions;
import com.kltyton.interactiveanimation.api.SceneHandle;
import com.kltyton.interactiveanimation.api.SceneId;
import com.kltyton.interactiveanimation.api.SceneSubject;
import com.mojang.logging.LogUtils;
import net.minecraft.world.phys.Vec3;
import net.nekoyuni.SimpleEnemyMod.entity.unit.AbstractUnit;
import org.slf4j.Logger;

import com.neoalive.tacz_sewv.compat.boarding.BoardingMotion;

/** The only server-side class that names IA types. Reached through {@link IaCompat}. */
final class IaScenes {

    static final String MARK_MOUNT = "mount";
    /** Playback rate once the climber is hurt: get in, don't stop. */
    static final double HURRY = 2.0;

    private static final Logger LOGGER = LogUtils.getLogger();

    private IaScenes() {}

    /**
     * The boarding mod's clip on the unit, its body carried along the boarding mod's planned path. Our clock
     * and IA's playback run at the same rate, so the path and the clip reach the mount marker together.
     */
    static IaCompat.Result board(AbstractUnit unit, VehicleEntity hull, BoardingMotion.Plan plan, Runnable mount) {
        SceneHandle[] handle = new SceneHandle[1];
        Clock clock = new Clock(hull.level().getGameTime());
        double ticks = Math.max(1, plan.ticks());
        Supplier<SceneSubject.Frame> frame = () -> {
            double t = clock.advance(hull.level().getGameTime()) / ticks;
            if (clock.rate < HURRY && unit.hurtTime > 0) {
                clock.rate = HURRY;
                if (handle[0] != null) handle[0].setPlaybackRate(HURRY);
            }
            Vec3 at = BoardingMotion.sample(hull, plan, t);
            return new SceneSubject.Frame(at, BoardingMotion.yaw(hull, plan, t));
        };
        boolean[] mounted = new boolean[1];
        SceneSubject subject = new SceneSubject(hull.level(), frame,
                () -> !mounted[0] && hull.isAlive() && !hull.isWreck() && unit.isAlive() && !unit.isPassenger(),
                hull, 0, false, () -> {}, () -> {});
        PlaybackOptions options = PlaybackOptions.DEFAULT
                .camera(PlaybackOptions.CameraMode.VANILLA)
                .markers(m -> {
                    if (mounted[0] || !MARK_MOUNT.equals(m.instruction())) return;
                    mounted[0] = true;
                    mount.run();
                });
        try {
            handle[0] = InteractiveScenes.play(subject, new SceneId(BoardingMotion.SCENE_FILE, plan.clip()),
                    Bindings.named(Map.of(BoardingMotion.ROLE, unit)), options);
            return handle[0] != null ? IaCompat.Result.PLAYING : IaCompat.Result.REFUSED;
        } catch (IllegalStateException e) {
            // IA plays one scene per bound entity, and the hull is bound: someone else is getting in.
            return IaCompat.Result.BUSY;
        } catch (RuntimeException e) {
            LOGGER.warn("[sewv] boarding scene {} refused for unit {}", plan.clip(), unit.getId(), e);
            return IaCompat.Result.REFUSED;
        }
    }

    /** Scene time in ticks, from game time, scaled by the playback rate since it last changed. */
    private static final class Clock {
        private long last;
        private double ticks;
        double rate = 1.0;

        Clock(long start) {
            this.last = start;
        }

        double advance(long now) {
            if (now > this.last) {
                this.ticks += (now - this.last) * this.rate;
                this.last = now;
            }
            return this.ticks;
        }
    }
}
